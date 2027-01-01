package com.hypergryph.arknights.minispring;

import javax.servlet.ServletOutputStream;
import javax.servlet.http.HttpServletResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 内存缓冲的 HttpServletResponse 实现：分发完成后由 Netty 一次性写出。 */
public final class RawHttpServletResponse implements HttpServletResponse {

    private int status = 200;
    private final Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final ByteArrayOutputStream body = new ByteArrayOutputStream(1024);
    private PrintWriter writer;
    private boolean writerUsed;
    private boolean bodyTouched;
    private boolean committed;
    private Locale locale = Locale.getDefault();
    private String requestPath = "";
    private boolean keepAlive = true;

    public void setRequestPath(String path) {
        this.requestPath = path == null ? "" : path;
    }

    public void setKeepAlive(boolean keepAlive) {
        this.keepAlive = keepAlive;
    }

    public boolean isKeepAlive() {
        return keepAlive;
    }

    public int getBufferSize() {
        return 0;
    }

    /** 是否已有响应体/已提交（用于异常兜底时避免二次写 body）。 */
    public boolean hasBodyOrCommitted() {
        flushWriterIfNeeded();
        return committed || bodyTouched || body.size() > 0;
    }

    public byte[] getBodyBytes() {
        flushWriterIfNeeded();
        return body.toByteArray();
    }

    /** 响应头（保持原始大小写名 → 值列表）。 */
    public Map<String, List<String>> getHeadersMap() {
        return headers;
    }

    private void flushWriterIfNeeded() {
        if (writer != null && writerUsed) {
            try {
                writer.flush();
            } catch (Exception ignore) {
            }
        }
    }

    // ---------------------------------------------------------------- ServletResponse

    @Override
    public String getCharacterEncoding() {
        String ct = getHeader("Content-Type");
        if (ct != null) {
            int idx = ct.toLowerCase(Locale.ROOT).indexOf("charset=");
            if (idx >= 0) {
                return ct.substring(idx + 8).trim();
            }
        }
        return "UTF-8";
    }

    @Override
    public String getContentType() {
        return getHeader("Content-Type");
    }

    @Override
    public ServletOutputStream getOutputStream() {
        bodyTouched = true;
        return new ServletOutputStream() {
            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void write(int b) {
                body.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) {
                body.write(b, off, len);
            }

            @Override
            public void flush() {
            }
        };
    }

    @Override
    public PrintWriter getWriter() {
        if (writer == null) {
            writer = new PrintWriter(new OutputStreamWriter(body, StandardCharsets.UTF_8), true);
        }
        writerUsed = true;
        bodyTouched = true;
        return writer;
    }

    @Override
    public void setCharacterEncoding(String charset) {
        String ct = getHeader("Content-Type");
        if (ct == null) {
            headers.put("Content-Type", single("text/plain;charset=" + charset));
        } else if (ct.toLowerCase(Locale.ROOT).indexOf("charset=") < 0) {
            headers.put("Content-Type", single(ct + ";charset=" + charset));
        }
    }

    @Override
    public void setContentLength(int len) {
        headers.put("Content-Length", single(String.valueOf(len)));
    }

    @Override
    public void setContentLengthLong(long len) {
        headers.put("Content-Length", single(String.valueOf(len)));
    }

    @Override
    public void setContentType(String type) {
        if (type == null) {
            headers.remove("Content-Type");
        } else {
            headers.put("Content-Type", single(type));
        }
    }

    @Override
    public void setBufferSize(int size) {
    }

    @Override
    public void flushBuffer() {
        committed = true;
    }

    @Override
    public void resetBuffer() {
        body.reset();
    }

    @Override
    public boolean isCommitted() {
        return committed;
    }

    @Override
    public void reset() {
        body.reset();
        headers.clear();
        status = 200;
        committed = false;
    }

    @Override
    public void setLocale(Locale loc) {
        this.locale = loc == null ? Locale.getDefault() : loc;
    }

    @Override
    public Locale getLocale() {
        return locale;
    }

    // ---------------------------------------------------------------- HttpServletResponse

    @Override
    public boolean containsHeader(String name) {
        return headers.containsKey(name);
    }

    @Override
    public String encodeURL(String url) {
        return url;
    }

    @Override
    public String encodeRedirectURL(String url) {
        return url;
    }

    @Override
    public void sendError(int sc) throws IOException {
        sendError(sc, null);
    }

    @Override
    public void sendError(int sc, String msg) throws IOException {
        status = sc;
        body.reset();
        if (writer != null) {
            writerUsed = false;
        }
        bodyTouched = true;
        String reason = reasonPhrase(sc);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"timestamp\":\"").append(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
                .withZone(ZoneOffset.UTC).format(Instant.now())).append("\",\"status\":").append(sc)
                .append(",\"error\":\"").append(escapeJson(reason)).append('"');
        if (msg != null) {
            sb.append(",\"message\":\"").append(escapeJson(msg)).append('"');
        }
        sb.append(",\"path\":\"").append(escapeJson(requestPath)).append("\"}");
        setContentType("application/json");
        byte[] data = sb.toString().getBytes(StandardCharsets.UTF_8);
        body.write(data, 0, data.length);
        committed = true;
    }

    @Override
    public void sendRedirect(String location) throws IOException {
        status = 302;
        setHeader("Location", location);
        committed = true;
    }

    @Override
    public void setDateHeader(String name, long date) {
        setHeader(name, String.valueOf(date));
    }

    @Override
    public void addDateHeader(String name, long date) {
        addHeader(name, String.valueOf(date));
    }

    @Override
    public void setHeader(String name, String value) {
        if (name == null) {
            return;
        }
        // 保留首次出现的名字大小写
        String key = findKey(name);
        headers.put(key == null ? name : key, single(value));
    }

    @Override
    public void addHeader(String name, String value) {
        if (name == null) {
            return;
        }
        String key = findKey(name);
        headers.computeIfAbsent(key == null ? name : key, k -> new ArrayList<>()).add(value);
    }

    private String findKey(String name) {
        for (String k : headers.keySet()) {
            if (k.equalsIgnoreCase(name)) {
                return k;
            }
        }
        return null;
    }

    @Override
    public void setIntHeader(String name, int value) {
        setHeader(name, String.valueOf(value));
    }

    @Override
    public void addIntHeader(String name, int value) {
        addHeader(name, String.valueOf(value));
    }

    @Override
    public void setStatus(int sc) {
        this.status = sc;
    }

    @Override
    public void setStatus(int sc, String sm) {
        this.status = sc;
    }

    @Override
    public int getStatus() {
        return status;
    }

    @Override
    public String getHeader(String name) {
        List<String> v = headers.get(name);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    @Override
    public Collection<String> getHeaders(String name) {
        List<String> v = headers.get(name);
        return v == null ? Collections.emptyList() : v;
    }

    @Override
    public Collection<String> getHeaderNames() {
        return headers.keySet();
    }

    // ---------------------------------------------------------------- 工具

    private static List<String> single(String v) {
        List<String> l = new ArrayList<>(1);
        l.add(v);
        return l;
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    public static String reasonPhrase(int sc) {
        return switch (sc) {
            case 200 -> "OK";
            case 201 -> "Created";
            case 204 -> "No Content";
            case 206 -> "Partial Content";
            case 302 -> "Found";
            case 304 -> "Not Modified";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 416 -> "Requested Range Not Satisfiable";
            case 500 -> "Internal Server Error";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            default -> "";
        };
    }
}
