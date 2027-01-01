package com.hypergryph.arknights.minispring;

import org.springframework.web.bind.annotation.RequestMethod;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 路由索引：把 Spring MVC 的 {var} / {var:regex} / * / ** 路径模式编译为匹配器。
 * 优先级：字面量精确匹配 > 含变量的具体模式（字面段多的优先） > 前缀通配 > 根级 /** 兜底。
 */
public final class RouteIndex {

    public static final class Route {
        public final Set<RequestMethod> methods;   // 空集合 = 任意方法
        public final String pattern;
        public final String produces;
        public final Object controller;
        public final Method method;
        public final boolean isStatic;
        final Pattern regex;          // null = 字面量路由
        final List<String> varNames;
        final boolean catchAll;
        final int literalSegments;
        final int varCount;

        Route(Set<RequestMethod> methods, String pattern, String produces, Object controller, Method method) {
            this.methods = methods;
            this.pattern = pattern;
            this.produces = produces;
            this.controller = controller;
            this.method = method;
            this.isStatic = java.lang.reflect.Modifier.isStatic(method.getModifiers());
            this.varNames = new ArrayList<>();
            StringBuilder re = new StringBuilder("^");
            boolean hasPattern = false;
            boolean all = false;
            int literal = 0;
            int vars = 0;
            String[] segs = splitSegments(pattern);
            for (String seg : segs) {
                if ("**".equals(seg)) {
                    re.append("(?:/.*)?");
                    hasPattern = true;
                    all = true;
                } else if ("*".equals(seg)) {
                    re.append("/[^/]*");
                    hasPattern = true;
                } else if (seg.indexOf('{') >= 0 || seg.indexOf('*') >= 0) {
                    hasPattern = true;
                    re.append('/');
                    int i = 0;
                    while (i < seg.length()) {
                        char c = seg.charAt(i);
                        if (c == '{') {
                            int end = seg.indexOf('}', i);
                            if (end < 0) {
                                re.append(Pattern.quote(seg.substring(i)));
                                break;
                            }
                            String token = seg.substring(i + 1, end);
                            String name = token;
                            String sub = "[^/]+";
                            int colon = token.indexOf(':');
                            if (colon >= 0) {
                                name = token.substring(0, colon);
                                sub = token.substring(colon + 1);
                            }
                            // 允许正则内含捕获组：转成非捕获 (?:...)
                            re.append('(').append(sub).append(')');
                            varNames.add(name);
                            vars++;
                            i = end + 1;
                        } else if (c == '*') {
                            re.append("[^/]*");
                            i++;
                        } else {
                            int next = i;
                            while (next < seg.length() && seg.charAt(next) != '{' && seg.charAt(next) != '*') {
                                next++;
                            }
                            re.append(Pattern.quote(seg.substring(i, next)));
                            i = next;
                        }
                    }
                } else {
                    re.append('/').append(Pattern.quote(seg));
                    literal++;
                }
            }
            if (segs.length == 0) {
                re.append('/');
            }
            re.append('$');
            this.regex = hasPattern ? Pattern.compile(re.toString()) : null;
            this.catchAll = all;
            this.literalSegments = literal;
            this.varCount = vars;
        }
    }

    public static final class RouteMatch {
        public final Route route;
        public final Map<String, String> vars;

        RouteMatch(Route route, Map<String, String> vars) {
            this.route = route;
            this.vars = vars;
        }
    }

    private final Map<String, List<Route>> exactRoutes = new HashMap<>();
    private final List<Route> patternRoutes = new ArrayList<>();

    public synchronized void add(Route route) {
        if (route.regex == null) {
            exactRoutes.computeIfAbsent(route.pattern, k -> new ArrayList<>()).add(route);
        } else {
            patternRoutes.add(route);
            patternRoutes.sort(Comparator
                    .comparingInt((Route r) -> r.catchAll ? 0 : 1).reversed()
                    .thenComparing(Comparator.comparingInt((Route r) -> r.literalSegments).reversed())
                    .thenComparing(Comparator.comparingInt((Route r) -> r.varCount))
                    .thenComparing(Comparator.comparingInt((Route r) -> r.pattern.length()).reversed()));
        }
    }

    public synchronized RouteMatch match(String method, String path) {
        String norm = normalize(path);
        RequestMethod rm = parseMethod(method);
        // 1) 字面量精确匹配
        List<Route> exact = exactRoutes.get(norm);
        if (exact != null) {
            Route fallback = null;
            for (Route r : exact) {
                if (r.methods.isEmpty()) {
                    if (fallback == null) fallback = r;
                } else if (rm != null && r.methods.contains(rm)) {
                    return new RouteMatch(r, Collections.emptyMap());
                }
            }
            if (fallback != null) {
                return new RouteMatch(fallback, Collections.emptyMap());
            }
        }
        // 2) 模式路由（按具体度排序）
        for (Route r : patternRoutes) {
            if (!r.methods.isEmpty() && (rm == null || !r.methods.contains(rm))) {
                continue;
            }
            Matcher m = r.regex.matcher(norm);
            if (m.matches()) {
                Map<String, String> vars = new LinkedHashMap<>();
                for (int i = 0; i < r.varNames.size(); i++) {
                    String v = m.group(i + 1);
                    vars.put(r.varNames.get(i), v);
                }
                return new RouteMatch(r, vars);
            }
        }
        return null;
    }

    public synchronized int size() {
        int n = patternRoutes.size();
        for (List<Route> l : exactRoutes.values()) {
            n += l.size();
        }
        return n;
    }

    public static RequestMethod parseMethod(String method) {
        if (method == null) {
            return null;
        }
        try {
            return RequestMethod.valueOf(method.toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            return null;
        }
    }

    public static String normalize(String path) {
        String p = path == null ? "/" : path.trim();
        if (p.isEmpty()) {
            return "/";
        }
        if (!p.startsWith("/")) {
            p = "/" + p;
        }
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    static String[] splitSegments(String pattern) {
        List<String> out = new ArrayList<>();
        String p = pattern;
        if (p.startsWith("/")) {
            p = p.substring(1);
        }
        if (p.isEmpty()) {
            return new String[0];
        }
        for (String s : p.split("/")) {
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out.toArray(new String[0]);
    }

    /** 拼接类级前缀与方法级路径，规整为 "/a/b" 形式。 */
    public static String joinPath(String prefix, String sub) {
        String p = prefix == null ? "" : prefix.trim();
        String s = sub == null ? "" : sub.trim();
        String full;
        if (s.isEmpty()) {
            full = p;
        } else if (p.isEmpty()) {
            full = s;
        } else {
            String left = p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
            String right = s.startsWith("/") ? s : "/" + s;
            full = left + right;
        }
        return normalize(full);
    }
}
