package com.hypergryph.arknights.minispring;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.Controller;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Android 端最小 Spring Web 运行时：注解扫描 → 控制器路由 / Filter / HandlerInterceptor /
 * @RestControllerAdvice / @Scheduled / InitializingBean·DisposableBean 生命周期，全部对齐共享源码在
 * Spring Boot 2.7 + Tomcat 下的可观察行为（JSON 序列化含 null 字段、未匹配路由抛 NoHandlerFoundException 等）。
 */
public final class MiniSpring {

    private static final Logger LOGGER = LogManager.getLogger(MiniSpring.class);

    private final List<Object> instances = new ArrayList<>();
    private final List<Filter> filters = new ArrayList<>();
    private final List<HandlerInterceptor> interceptors = new ArrayList<>();
    private final List<AdviceHandler> adviceHandlers = new ArrayList<>();
    private final RouteIndex routes = new RouteIndex();
    private final List<ScheduledEntry> scheduledEntries = new ArrayList<>();
    private ScheduledExecutorService scheduler;
    private volatile boolean started;

    private static final class AdviceHandler {
        final Object instance;
        final Method method;
        final Class<? extends Throwable> exceptionType;
        final int depth;

        AdviceHandler(Object instance, Method method, Class<? extends Throwable> exceptionType) {
            this.instance = instance;
            this.method = method;
            this.exceptionType = exceptionType;
            this.depth = inheritanceDepth(exceptionType);
        }
    }

    private static final class ScheduledEntry {
        final Object instance;
        final Method method;
        final Scheduled scheduled;

        ScheduledEntry(Object instance, Method method, Scheduled scheduled) {
            this.instance = instance;
            this.method = method;
            this.scheduled = scheduled;
        }
    }

    // ------------------------------------------------------------------ 启动 / 停止

    public synchronized void start(List<String> componentClassNames) throws Exception {
        if (started) {
            return;
        }
        long t0 = System.currentTimeMillis();
        for (String name : componentClassNames) {
            String n = name == null ? "" : name.trim();
            if (n.isEmpty() || n.startsWith("#")) {
                continue;
            }
            Class<?> cls;
            try {
                cls = Class.forName(n);
            } catch (ClassNotFoundException e) {
                LOGGER.warn("[minispring] 组件类不存在，跳过: {}", n);
                continue;
            }
            Object inst = instantiate(cls);
            instances.add(inst);

            boolean isAdvice = cls.isAnnotationPresent(RestControllerAdvice.class)
                    || cls.isAnnotationPresent(ControllerAdvice.class);
            boolean isController = cls.isAnnotationPresent(RestController.class)
                    || cls.isAnnotationPresent(Controller.class);
            if (isAdvice) {
                registerAdvice(inst, cls);
            }
            if (isController) {
                registerRoutes(inst, cls);
            }
            if (inst instanceof Filter) {
                filters.add((Filter) inst);
            }
            if (inst instanceof HandlerInterceptor) {
                interceptors.add((HandlerInterceptor) inst);
            }
            registerScheduled(inst, cls);
        }
        // Filter 排序（@Order / Ordered 优先，未声明则最后）
        filters.sort(Comparator.comparingInt(MiniSpring::orderOf));
        // 生命周期：所有实例化完成后统一 afterPropertiesSet（与 Spring 单例初始化一致）
        for (Object inst : instances) {
            if (inst instanceof InitializingBean) {
                ((InitializingBean) inst).afterPropertiesSet();
            }
        }
        startScheduler();
        started = true;
        LOGGER.info("[minispring] 容器就绪: 组件 {} 个, 路由 {} 条, Filter {} 个, 拦截器 {} 个, 定时任务 {} 个, 耗时 {}ms",
                instances.size(), routes.size(), filters.size(), interceptors.size(), scheduledEntries.size(),
                System.currentTimeMillis() - t0);
    }

    public synchronized void stop() {
        started = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        for (int i = instances.size() - 1; i >= 0; i--) {
            Object inst = instances.get(i);
            if (inst instanceof DisposableBean) {
                try {
                    ((DisposableBean) inst).destroy();
                } catch (Throwable t) {
                    LOGGER.warn("[minispring] destroy {} 失败: {}", inst.getClass().getName(), t.toString());
                }
            }
        }
    }

    /**
     * 实例化组件：优先无参构造；没有无参构造时（共享代码仅 gacha(ArknightsApplication) 一例）
     * 走参数最少的构造器，按参数类型各自实例化（ArknightsApplication 自身有无参构造）。
     */
    private static Object instantiate(Class<?> cls) throws Exception {
        try {
            java.lang.reflect.Constructor<?> c = cls.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (NoSuchMethodException e) {
            java.lang.reflect.Constructor<?> chosen = null;
            for (java.lang.reflect.Constructor<?> c : cls.getDeclaredConstructors()) {
                if (chosen == null || c.getParameterCount() < chosen.getParameterCount()) {
                    chosen = c;
                }
            }
            chosen.setAccessible(true);
            Class<?>[] pt = chosen.getParameterTypes();
            Object[] args = new Object[pt.length];
            for (int i = 0; i < pt.length; i++) {
                args[i] = instantiate(pt[i]);
            }
            return chosen.newInstance(args);
        }
    }

    private static int orderOf(Filter f) {
        Order o = f.getClass().getAnnotation(Order.class);
        if (o != null) {
            return o.value();
        }
        if (f instanceof Ordered) {
            return ((Ordered) f).getOrder();
        }
        return Ordered.LOWEST_PRECEDENCE;
    }

    public List<String> describeRoutes() {
        List<String> out = new ArrayList<>();
        // 仅用于调试：不暴露内部结构
        out.add("routes=" + routes.size());
        return out;
    }

    // ------------------------------------------------------------------ 注解扫描

    private void registerRoutes(Object controller, Class<?> cls) {
        String[] classPrefixes = {""};
        RequestMapping cm = cls.getAnnotation(RequestMapping.class);
        if (cm != null) {
            String[] v = concatArrays(cm.value(), cm.path());
            if (v.length > 0) {
                classPrefixes = v;
            }
        }
        for (Method m : cls.getMethods()) {
            MappingSpec spec = mappingOf(m);
            if (spec == null) {
                continue;
            }
            m.setAccessible(true);
            String[] methodPaths = spec.paths.length == 0 ? new String[]{""} : spec.paths;
            for (String cp : classPrefixes) {
                for (String mp : methodPaths) {
                    String full = RouteIndex.joinPath(cp, mp);
                    java.util.Set<RequestMethod> methodSet = spec.methods.length == 0
                            ? java.util.Collections.<RequestMethod>emptySet()
                            : new java.util.LinkedHashSet<>(java.util.Arrays.asList(spec.methods));
                    routes.add(new RouteIndex.Route(methodSet, full, spec.produces, controller, m));
                }
            }
        }
    }

    private static final class MappingSpec {
        String[] paths = new String[0];
        RequestMethod[] methods = new RequestMethod[0];
        String produces;
    }

    private static MappingSpec mappingOf(Method m) {
        GetMapping g = m.getAnnotation(GetMapping.class);
        if (g != null) {
            return spec(concatArrays(g.value(), g.path()), new RequestMethod[]{RequestMethod.GET}, g.produces());
        }
        PostMapping p = m.getAnnotation(PostMapping.class);
        if (p != null) {
            return spec(concatArrays(p.value(), p.path()), new RequestMethod[]{RequestMethod.POST}, p.produces());
        }
        PutMapping u = m.getAnnotation(PutMapping.class);
        if (u != null) {
            return spec(concatArrays(u.value(), u.path()), new RequestMethod[]{RequestMethod.PUT}, u.produces());
        }
        DeleteMapping d = m.getAnnotation(DeleteMapping.class);
        if (d != null) {
            return spec(concatArrays(d.value(), d.path()), new RequestMethod[]{RequestMethod.DELETE}, d.produces());
        }
        PatchMapping pa = m.getAnnotation(PatchMapping.class);
        if (pa != null) {
            return spec(concatArrays(pa.value(), pa.path()), new RequestMethod[]{RequestMethod.PATCH}, pa.produces());
        }
        RequestMapping rm = m.getAnnotation(RequestMapping.class);
        if (rm != null) {
            return spec(concatArrays(rm.value(), rm.path()), rm.method(), rm.produces());
        }
        return null;
    }

    private static MappingSpec spec(String[] paths, RequestMethod[] methods, String[] produces) {
        MappingSpec s = new MappingSpec();
        s.paths = paths == null ? new String[0] : paths;
        s.methods = methods == null ? new RequestMethod[0] : methods;
        if (produces != null) {
            for (String p : produces) {
                if (p != null && !p.trim().isEmpty()) {
                    s.produces = p.trim();
                    break;
                }
            }
        }
        return s;
    }

    private static String[] concatArrays(String[] a, String[] b) {
        List<String> out = new ArrayList<>();
        if (a != null) for (String s : a) if (s != null && !s.isEmpty()) out.add(s);
        if (b != null) for (String s : b) if (s != null && !s.isEmpty()) out.add(s);
        return out.toArray(new String[0]);
    }

    private void registerAdvice(Object instance, Class<?> cls) {
        for (Method m : cls.getMethods()) {
            ExceptionHandler eh = m.getAnnotation(ExceptionHandler.class);
            if (eh == null) {
                continue;
            }
            m.setAccessible(true);
            Class<? extends Throwable>[] types = eh.value();
            if (types.length == 0) {
                // 未指定类型：按方法参数里的 Throwable 子类推断
                for (Class<?> pt : m.getParameterTypes()) {
                    if (Throwable.class.isAssignableFrom(pt)) {
                        adviceHandlers.add(new AdviceHandler(instance, m, (Class<? extends Throwable>) pt));
                    }
                }
            } else {
                for (Class<? extends Throwable> t : types) {
                    adviceHandlers.add(new AdviceHandler(instance, m, t));
                }
            }
        }
    }

    private void registerScheduled(Object instance, Class<?> cls) {
        for (Method m : cls.getDeclaredMethods()) {
            Scheduled s = m.getAnnotation(Scheduled.class);
            if (s == null) {
                continue;
            }
            m.setAccessible(true);
            scheduledEntries.add(new ScheduledEntry(instance, m, s));
        }
    }

    private void startScheduler() {
        if (scheduledEntries.isEmpty()) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "la-scheduler");
            t.setDaemon(true);
            return t;
        });
        for (ScheduledEntry e : scheduledEntries) {
            scheduleEntry(e);
        }
    }

    private void scheduleEntry(ScheduledEntry e) {
        Scheduled s = e.scheduled;
        try {
            if (s.cron() != null && !s.cron().trim().isEmpty()) {
                CronExpression cron = new CronExpression(s.cron());
                scheduleCron(e, cron);
            } else if (s.fixedRate() > 0) {
                scheduler.scheduleAtFixedRate(() -> runScheduled(e), Math.max(0, s.initialDelay() > 0 ? s.initialDelay() : 0),
                        s.fixedRate(), TimeUnit.MILLISECONDS);
            } else if (s.fixedDelay() > 0) {
                scheduler.scheduleWithFixedDelay(() -> {
                    runScheduled(e);
                }, Math.max(0, s.initialDelay() > 0 ? s.initialDelay() : 0), s.fixedDelay(), TimeUnit.MILLISECONDS);
            }
        } catch (Exception ex) {
            LOGGER.warn("[minispring] 定时任务注册失败 {}: {}", e.method.getName(), ex.toString());
        }
    }

    private void scheduleCron(ScheduledEntry e, CronExpression cron) {
        long next = cron.next(System.currentTimeMillis());
        long delay = Math.max(1000L, next - System.currentTimeMillis());
        scheduler.schedule(() -> {
            runScheduled(e);
            if (scheduler != null && !scheduler.isShutdown()) {
                scheduleCron(e, cron);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private void runScheduled(ScheduledEntry e) {
        try {
            e.method.invoke(e.instance);
        } catch (Throwable t) {
            LOGGER.warn("[minispring] 定时任务 {} 执行异常: {}", e.method.getName(), t.toString());
        }
    }

    // ------------------------------------------------------------------ 请求分发

    /** 入口：处理一个已解析完成的请求，结果写入 resp（内存缓冲）。 */
    public void handle(RawHttpServletRequest rawReq, RawHttpServletResponse resp) {
        resp.setRequestPath(rawReq.getRequestURI());
        HttpServletRequest wrapped = wrapRequest(rawReq);
        FilterChain terminal = (rq, rs) -> coreDispatch((HttpServletRequest) rq, (HttpServletResponse) rs);
        try {
            invokeFilter(0, wrapped, resp, terminal);
        } catch (Throwable t) {
            writeUnhandled(t, wrapped, resp);
        }
    }

    private void invokeFilter(int index, ServletRequest req, ServletResponse resp, FilterChain chain)
            throws IOException, ServletException {
        if (index >= filters.size()) {
            chain.doFilter(req, resp);
            return;
        }
        filters.get(index).doFilter(req, resp, (rq, rs) -> invokeFilter(index + 1, rq, rs, chain));
    }

    private void coreDispatch(HttpServletRequest req, HttpServletResponse resp) {
        Throwable failure = null;
        try {
            for (HandlerInterceptor h : interceptors) {
                if (!h.preHandle(req, resp, "handler")) {
                    return;
                }
            }
            String path = decodedPathOf(req);
            RouteIndex.RouteMatch match = routes.match(req.getMethod(), RouteIndex.normalize(path));
            if (match == null) {
                throw new NoHandlerFoundException(req.getMethod(), req.getRequestURI());
            }
            Object[] args = resolveArgs(match, req, resp);
            Object result;
            try {
                Method m = match.route.method;
                result = m.invoke(match.route.isStatic ? null : match.route.controller, args);
            } catch (InvocationTargetException ite) {
                throw ite.getTargetException();
            }
            writeResult(match.route, result, req, resp);
        } catch (Throwable t) {
            failure = t;
            handleException(t, req, resp);
        } finally {
            for (HandlerInterceptor h : interceptors) {
                try {
                    Exception ex = failure == null ? null
                            : (failure instanceof Exception ? (Exception) failure : new RuntimeException(failure));
                    h.afterCompletion(req, resp, "handler", ex);
                } catch (Throwable ignore) {
                }
            }
        }
    }

    // ------------------------------------------------------------------ 参数解析

    private static final class RequestBindingException extends RuntimeException {
        RequestBindingException(String message) {
            super(message);
        }
    }

    private Object[] resolveArgs(RouteIndex.RouteMatch match, HttpServletRequest req, HttpServletResponse resp)
            throws Exception {
        Parameter[] params = match.route.method.getParameters();
        Object[] args = new Object[params.length];
        byte[] bodyBytes = null;
        for (int i = 0; i < params.length; i++) {
            Parameter p = params[i];
            Class<?> t = p.getType();
            if (HttpServletRequest.class.isAssignableFrom(t)) {
                args[i] = req;
                continue;
            }
            if (HttpServletResponse.class.isAssignableFrom(t)) {
                args[i] = resp;
                continue;
            }
            RequestHeader rh = p.getAnnotation(RequestHeader.class);
            if (rh != null) {
                String name = pickName(rh.value(), rh.name(), p.getName());
                String v = req.getHeader(name);
                if (v == null) {
                    if (!ValueConstants.DEFAULT_NONE.equals(rh.defaultValue())) {
                        v = rh.defaultValue();
                    } else if (rh.required()) {
                        throw new RequestBindingException("Missing request header '" + name + "'");
                    }
                }
                args[i] = JdbcTemplate.convert(v, t);
                continue;
            }
            RequestBody rb = p.getAnnotation(RequestBody.class);
            if (rb != null) {
                if (bodyBytes == null) {
                    bodyBytes = readBody(req);
                }
                String text = new String(bodyBytes, StandardCharsets.UTF_8).trim();
                if (text.isEmpty()) {
                    if (rb.required()) {
                        throw new RequestBindingException("Required request body is missing");
                    }
                    args[i] = null;
                    continue;
                }
                if (t == String.class) {
                    args[i] = new String(bodyBytes, StandardCharsets.UTF_8);
                } else if (t == byte[].class) {
                    args[i] = bodyBytes;
                } else if (t == JSONObject.class || Map.class.isAssignableFrom(t)) {
                    args[i] = JSON.parseObject(text);
                } else if (t == com.alibaba.fastjson.JSONArray.class || List.class.isAssignableFrom(t)) {
                    args[i] = JSON.parseArray(text);
                } else {
                    args[i] = JSON.parseObject(text, t);
                }
                continue;
            }
            RequestParam rp = p.getAnnotation(RequestParam.class);
            if (rp != null) {
                if (Map.class.isAssignableFrom(t)) {
                    Map<String, String> all = new LinkedHashMap<>();
                    for (Map.Entry<String, String[]> e : req.getParameterMap().entrySet()) {
                        String[] v = e.getValue();
                        if (v != null && v.length > 0) {
                            all.put(e.getKey(), v[0]);
                        }
                    }
                    args[i] = all;
                    continue;
                }
                String name = pickName(rp.value(), rp.name(), p.getName());
                String v = req.getParameter(name);
                if (v == null) {
                    if (!ValueConstants.DEFAULT_NONE.equals(rp.defaultValue())) {
                        v = rp.defaultValue();
                    } else if (rp.required()) {
                        throw new RequestBindingException("Required request parameter '" + name + "' is not present");
                    }
                }
                args[i] = JdbcTemplate.convert(v, t);
                continue;
            }
            PathVariable pv = p.getAnnotation(PathVariable.class);
            if (pv != null) {
                String name = pickName(pv.value(), pv.name(), p.getName());
                String v = match.vars.get(name);
                if (v == null && pv.required()) {
                    throw new RequestBindingException("Missing URI template variable '" + name + "'");
                }
                args[i] = JdbcTemplate.convert(v, t);
                continue;
            }
            throw new IllegalStateException("不支持的控制器参数: " + match.route.method + " 参数 " + p.getName()
                    + " (" + t.getName() + ")");
        }
        return args;
    }

    private static String pickName(String value, String name, String paramName) {
        if (value != null && !value.isEmpty()) return value;
        if (name != null && !name.isEmpty()) return name;
        return paramName;
    }

    private static byte[] readBody(HttpServletRequest req) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (InputStream in = req.getInputStream()) {
            if (in != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                }
            }
        }
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------ 返回值写出

    private void writeResult(RouteIndex.Route route, Object result, HttpServletRequest req,
                             HttpServletResponse resp) throws Exception {
        if (result == null) {
            return; // void / null：响应由控制器自行写出或保持空体 200
        }
        if (result instanceof ResponseEntity) {
            ResponseEntity<?> re = (ResponseEntity<?>) result;
            resp.setStatus(re.getStatusCodeValue());
            for (Map.Entry<String, java.util.List<String>> e : re.getHeaders().entrySet()) {
                String name = e.getKey();
                java.util.List<String> values = e.getValue();
                if (values == null || values.isEmpty()) continue;
                resp.setHeader(name, values.get(0));
                for (int i = 1; i < values.size(); i++) {
                    resp.addHeader(name, values.get(i));
                }
            }
            Object body = re.getBody();
            if (body == null) {
                return;
            }
            if (body instanceof Resource) {
                byte[] data = readAll(((Resource) body).getInputStream());
                ensureContentType(resp, route, "application/octet-stream");
                try (java.io.OutputStream out = resp.getOutputStream()) {
                    out.write(data);
                }
                return;
            }
            if (body instanceof byte[]) {
                ensureContentType(resp, route, "application/octet-stream");
                try (java.io.OutputStream out = resp.getOutputStream()) {
                    out.write((byte[]) body);
                }
                return;
            }
            if (body instanceof CharSequence) {
                ensureContentType(resp, route, "text/plain;charset=UTF-8");
                writeString(resp, body.toString());
                return;
            }
            ensureContentType(resp, route, "application/json;charset=UTF-8");
            writeJson(resp, body);
            return;
        }
        if (result instanceof CharSequence) {
            String s = result.toString();
            String produces = route.produces;
            if (produces != null && produces.toLowerCase(Locale.ROOT).contains("json")) {
                // Spring 下 String 走 StringHttpMessageConverter 原样输出；仅当明确 json 且非 JSON 文本时按 JSON 字符串输出
                String trimmed = s.trim();
                if (!trimmed.startsWith("{") && !trimmed.startsWith("[") && !trimmed.startsWith("\"")) {
                    ensureContentType(resp, route, produces);
                    writeString(resp, JSON.toJSONString(s));
                    return;
                }
                ensureContentType(resp, route, produces);
                writeString(resp, s);
                return;
            }
            ensureContentType(resp, route, defaultTextContentType(req));
            writeString(resp, s);
            return;
        }
        if (result instanceof byte[]) {
            ensureContentType(resp, route, "application/octet-stream");
            try (java.io.OutputStream out = resp.getOutputStream()) {
                out.write((byte[]) result);
            }
            return;
        }
        // JSONObject / JSONArray / Map / List / 其他 POJO：fastjson 序列化（含 null 字段，对齐 Jackson 默认行为）
        ensureContentType(resp, route, "application/json;charset=UTF-8");
        writeJson(resp, result);
    }

    private static String defaultTextContentType(HttpServletRequest req) {
        String accept = req.getHeader("Accept");
        if (accept != null && accept.toLowerCase(Locale.ROOT).contains("text/html")) {
            return "text/html;charset=UTF-8";
        }
        return "text/plain;charset=UTF-8";
    }

    private static void ensureContentType(HttpServletResponse resp, RouteIndex.Route route, String fallback) {
        if (resp.getHeader("Content-Type") != null) {
            return;
        }
        if (route.produces != null && !route.produces.isEmpty()) {
            resp.setContentType(route.produces);
        } else {
            resp.setContentType(fallback);
        }
    }

    private static void writeJson(HttpServletResponse resp, Object value) throws IOException {
        byte[] data = JSON.toJSONString(value, SerializerFeature.WriteMapNullValue,
                SerializerFeature.DisableCircularReferenceDetect).getBytes(StandardCharsets.UTF_8);
        try (java.io.OutputStream out = resp.getOutputStream()) {
            out.write(data);
        }
    }

    private static void writeString(HttpServletResponse resp, String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        try (java.io.OutputStream out = resp.getOutputStream()) {
            out.write(data);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (InputStream is = in) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        }
        return bos.toByteArray();
    }

    // ------------------------------------------------------------------ 异常处理

    private void handleException(Throwable t, HttpServletRequest req, HttpServletResponse resp) {
        if (t instanceof Exception && isClientAbort(t)) {
            LOGGER.debug("[minispring] 客户端已断开，忽略: {}", t.toString());
            return;
        }
        AdviceHandler handler = findAdvice(t);
        if (handler != null) {
            try {
                Object[] args = resolveAdviceArgs(handler.method, req, resp, t);
                Object result;
                try {
                    result = handler.method.invoke(handler.instance, args);
                } catch (InvocationTargetException ite) {
                    throw ite.getTargetException();
                }
                if (result != null) {
                    if (resp.getHeader("Content-Type") == null) {
                        resp.setContentType("application/json;charset=UTF-8");
                    }
                    writeJson(resp, result);
                }
                return;
            } catch (Throwable t2) {
                LOGGER.error("[minispring] @ExceptionHandler 执行失败: {}", t2.toString(), t2);
            }
        }
        writeUnhandled(t, req, resp);
    }

    private AdviceHandler findAdvice(Throwable t) {
        AdviceHandler best = null;
        for (AdviceHandler h : adviceHandlers) {
            if (h.exceptionType.isInstance(t)) {
                if (best == null || h.depth > best.depth) {
                    best = h;
                }
            }
        }
        return best;
    }

    private static int inheritanceDepth(Class<?> c) {
        int d = 0;
        for (Class<?> cur = c; cur != null; cur = cur.getSuperclass()) {
            d++;
        }
        return d;
    }

    private Object[] resolveAdviceArgs(Method m, HttpServletRequest req, HttpServletResponse resp, Throwable t) {
        Parameter[] params = m.getParameters();
        Object[] args = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            Class<?> pt = params[i].getType();
            if (HttpServletRequest.class.isAssignableFrom(pt)) {
                args[i] = req;
            } else if (HttpServletResponse.class.isAssignableFrom(pt)) {
                args[i] = resp;
            } else if (Throwable.class.isAssignableFrom(pt)) {
                args[i] = pt.isInstance(t) ? t : (pt.isInstance(t.getCause()) ? t.getCause() : t);
            } else {
                args[i] = null;
            }
        }
        return args;
    }

    private void writeUnhandled(Throwable t, HttpServletRequest req, HttpServletResponse resp) {
        LOGGER.error("[minispring] 未处理异常 {} {}: {}", req.getMethod(), req.getRequestURI(), t.toString(), t);
        if (resp instanceof RawHttpServletResponse && ((RawHttpServletResponse) resp).hasBodyOrCommitted()) {
            return; // 响应已写出，不再二次包装
        }
        try {
            resp.setStatus(500);
            resp.setContentType("application/json;charset=UTF-8");
            JSONObject err = new JSONObject(true);
            err.put("statusCode", 500);
            err.put("error", "Internal Server Error");
            err.put("message", t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            writeJson(resp, err);
        } catch (Throwable ignore) {
        }
    }

    private static boolean isClientAbort(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            String msg = cur.getMessage();
            if (msg != null) {
                String low = msg.toLowerCase(Locale.ROOT);
                if (low.contains("broken pipe") || low.contains("connection reset")
                        || low.contains("connection was aborted")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 让分发层能拿到包装后的解码路径。 */
    static HttpServletRequest wrapRequest(RawHttpServletRequest raw) {
        return new DecodedPathAwareRequest(raw);
    }

    /** ContentCachingRequestWrapper 子类：附带解码路径访问，供路由匹配。 */
    static final class DecodedPathAwareRequest extends org.springframework.web.util.ContentCachingRequestWrapper {
        private final RawHttpServletRequest raw;

        DecodedPathAwareRequest(RawHttpServletRequest raw) {
            super(raw);
            this.raw = raw;
        }

        String decodedPath() {
            return raw.getDecodedPath();
        }
    }

    // 供 coreDispatch 读取解码路径（ContentCachingRequestWrapper 内的原始请求）
    private static String decodedPathOf(HttpServletRequest req) {
        if (req instanceof DecodedPathAwareRequest) {
            return ((DecodedPathAwareRequest) req).decodedPath();
        }
        if (req instanceof RawHttpServletRequest) {
            return ((RawHttpServletRequest) req).getDecodedPath();
        }
        return req.getRequestURI();
    }
}
