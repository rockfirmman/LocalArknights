package com.hypergryph.arknights.minispring;

import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 基于 Netty 已聚合的请求数据构建的 HttpServletRequest 实现（语义对齐 Tomcat + Spring Boot 常用行为）：
 * getRequestURI 返回未解码的原始路径（communityCDN 等依赖该语义），路由用解码后的路径。
 */
public final class RawHttpServletRequest implements HttpServletRequest {

    private final String method;
    private final String rawPath;
    private final String decodedPath;
    private final String rawQuery;
    private final Map<String, List<String>> headers;   // 小写名 → 值
    private final Map<String, String> headerNames;     // 小写名 → 原始大小写名（按出现顺序）
    private final byte[] body;
    private final String remoteAddr;
    private final int remotePort;
    private final String localAddr;
    private final int localPort;
    private final String serverName;
    private final int serverPort;
    private final Map<String, Object> attributes = new LinkedHashMap<>();
    private final String characterEncoding;
    private volatile Map<String, String[]> parameters;

    public RawHttpServletRequest(String method, String rawUri, Map<String, List<String>> headersWithOriginalCase,
                                 byte[] body, String remoteAddr, int remotePort, String localAddr, int localPort) {
        this.method = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        String path = rawUri == null ? "/" : rawUri;
        String query = null;
        int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q + 1);
            path = path.substring(0, q);
        }
        if (path.isEmpty()) {
            path = "/";
        }
        this.rawPath = path;
        this.decodedPath = percentDecode(path);
        this.rawQuery = query;
        this.body = body == null ? new byte[0] : body;
        this.remoteAddr = remoteAddr == null ? "127.0.0.1" : remoteAddr;
        this.remotePort = remotePort;
        this.localAddr = localAddr == null ? "127.0.0.1" : localAddr;
        this.localPort = localPort;
        this.headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        this.headerNames = new LinkedHashMap<>();
        if (headersWithOriginalCase != null) {
            for (Map.Entry<String, List<String>> e : headersWithOriginalCase.entrySet()) {
                String name = e.getKey();
                List<String> values = e.getValue() == null ? new ArrayList<>() : new ArrayList<>(e.getValue());
                this.headers.computeIfAbsent(name, k -> new ArrayList<>()).addAll(values);
                this.headerNames.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            }
        }
        String host = getHeader("Host");
        if (host != null && !host.isEmpty()) {
            String h = host.trim();
            String portText = null;
            if (h.startsWith("[")) {
                int close = h.indexOf(']');
                if (close > 0) {
                    String p = h.substring(close + 1);
                    if (p.startsWith(":")) portText = p.substring(1);
                    h = h.substring(0, close + 1);
                }
            } else {
                int colon = h.lastIndexOf(':');
                if (colon > 0) {
                    portText = h.substring(colon + 1);
                    h = h.substring(0, colon);
                }
            }
            this.serverName = h;
            int sp = this.localPort;
            if (portText != null) {
                try {
                    sp = Integer.parseInt(portText.trim());
                } catch (NumberFormatException ignore) {
                }
            }
            this.serverPort = sp;
        } else {
            this.serverName = this.localAddr;
            this.serverPort = this.localPort;
        }
        String enc = "UTF-8";
        String ct = getHeader("Content-Type");
        if (ct != null) {
            String lower = ct.toLowerCase(Locale.ROOT);
            int idx = lower.indexOf("charset=");
            if (idx >= 0) {
                String cs = ct.substring(idx + 8).trim();
                int semi = cs.indexOf(';');
                if (semi >= 0) cs = cs.substring(0, semi);
                cs = cs.replace("\"", "").trim();
                if (!cs.isEmpty()) {
                    try {
                        java.nio.charset.Charset.forName(cs);
                        enc = cs;
                    } catch (Exception ignore) {
                    }
                }
            }
        }
        this.characterEncoding = enc;
    }

    public String getDecodedPath() {
        return decodedPath;
    }

    public byte[] getBodyBytes() {
        return body;
    }

    // ---------------------------------------------------------------- ServletRequest

    @Override
    public Object getAttribute(String name) {
        return attributes.get(name);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        return Collections.enumeration(new ArrayList<>(attributes.keySet()));
    }

    @Override
    public String getCharacterEncoding() {
        return characterEncoding;
    }

    @Override
    public void setCharacterEncoding(String env) throws UnsupportedEncodingException {
        // 已缓存的参数与 body 都以解析时编码为准，忽略
    }

    @Override
    public int getContentLength() {
        return body.length;
    }

    @Override
    public long getContentLengthLong() {
        return body.length;
    }

    @Override
    public String getContentType() {
        return getHeader("Content-Type");
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        final ByteArrayInputStream in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return in.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public int read() {
                return in.read();
            }

            @Override
            public int read(byte[] b, int off, int len) {
                return in.read(b, off, len);
            }

            @Override
            public int available() {
                return in.available();
            }
        };
    }

    @Override
    public String getParameter(String name) {
        String[] v = getParameterMap().get(name);
        return v == null || v.length == 0 ? null : v[0];
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        Map<String, String[]> p = parameters;
        if (p == null) {
            synchronized (this) {
                p = parameters;
                if (p == null) {
                    Map<String, List<String>> tmp = new LinkedHashMap<>();
                    parseForm(rawQuery, tmp);
                    String ct = getContentType();
                    if (ct != null && ct.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded") && body.length > 0) {
                        parseForm(new String(body, StandardCharsets.UTF_8), tmp);
                    }
                    p = new LinkedHashMap<>();
                    for (Map.Entry<String, List<String>> e : tmp.entrySet()) {
                        p.put(e.getKey(), e.getValue().toArray(new String[0]));
                    }
                    parameters = p;
                }
            }
        }
        return p;
    }

    private static void parseForm(String text, Map<String, List<String>> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        for (String pair : text.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k;
            String v;
            if (eq < 0) {
                k = pair;
                v = "";
            } else {
                k = pair.substring(0, eq);
                v = pair.substring(eq + 1);
            }
            k = formDecode(k);
            v = formDecode(v);
            out.computeIfAbsent(k, x -> new ArrayList<>()).add(v);
        }
    }

    private static String formDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(getParameterMap().keySet());
    }

    @Override
    public String[] getParameterValues(String name) {
        return getParameterMap().get(name);
    }

    @Override
    public String getProtocol() {
        return "HTTP/1.1";
    }

    @Override
    public String getScheme() {
        return "http";
    }

    @Override
    public String getServerName() {
        return serverName;
    }

    @Override
    public int getServerPort() {
        return serverPort;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8));
    }

    @Override
    public String getRemoteAddr() {
        return remoteAddr;
    }

    @Override
    public String getRemoteHost() {
        return remoteAddr;
    }

    @Override
    public void setAttribute(String name, Object o) {
        if (o == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, o);
        }
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }

    @Override
    public Locale getLocale() {
        return Locale.getDefault();
    }

    @Override
    public Enumeration<Locale> getLocales() {
        return Collections.enumeration(Collections.singletonList(Locale.getDefault()));
    }

    @Override
    public boolean isSecure() {
        return false;
    }

    @Override
    public int getRemotePort() {
        return remotePort;
    }

    @Override
    public String getLocalName() {
        return localAddr;
    }

    @Override
    public String getLocalAddr() {
        return localAddr;
    }

    @Override
    public int getLocalPort() {
        return localPort;
    }

    // ---------------------------------------------------------------- HttpServletRequest

    @Override
    public String getHeader(String name) {
        List<String> v = headers.get(name);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        List<String> v = headers.get(name);
        return Collections.enumeration(v == null ? Collections.emptyList() : v);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        return Collections.enumeration(headerNames.values());
    }

    @Override
    public int getIntHeader(String name) {
        String v = getHeader(name);
        if (v == null) {
            return -1;
        }
        return Integer.parseInt(v.trim());
    }

    @Override
    public long getDateHeader(String name) {
        return -1L;
    }

    @Override
    public String getMethod() {
        return method;
    }

    @Override
    public String getPathInfo() {
        return null;
    }

    @Override
    public String getPathTranslated() {
        return null;
    }

    @Override
    public String getContextPath() {
        return "";
    }

    @Override
    public String getQueryString() {
        return rawQuery;
    }

    /** 未解码的原始路径（Tomcat 语义）。 */
    @Override
    public String getRequestURI() {
        return rawPath;
    }

    @Override
    public StringBuffer getRequestURL() {
        StringBuffer sb = new StringBuffer();
        sb.append("http://").append(serverName);
        if (serverPort != 80) {
            sb.append(':').append(serverPort);
        }
        sb.append(rawPath);
        return sb;
    }

    @Override
    public String getServletPath() {
        return "";
    }

    @Override
    public String getRequestedSessionId() {
        return null;
    }

    // ---------------------------------------------------------------- 工具

    /** 百分号解码（路径段用；'+' 保持字面量）。 */
    public static String percentDecode(String s) {
        if (s == null || s.indexOf('%') < 0) {
            return s;
        }
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[raw.length];
        int n = 0;
        for (int i = 0; i < raw.length; i++) {
            byte b = raw[i];
            if (b == '%' && i + 2 < raw.length) {
                int hi = Character.digit(raw[i + 1], 16);
                int lo = Character.digit(raw[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out[n++] = (byte) ((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out[n++] = b;
        }
        return new String(out, 0, n, StandardCharsets.UTF_8);
    }
}
