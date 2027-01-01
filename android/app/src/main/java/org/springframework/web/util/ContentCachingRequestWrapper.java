package org.springframework.web.util;

import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * 请求体缓存包装器：拦截器在 afterCompletion 阶段通过 getContentAsByteArray 读取完整请求体。
 * 语义与 Spring 的 ContentCachingRequestWrapper 对齐（首次读取后缓存，可重复读取）。
 */
public class ContentCachingRequestWrapper extends HttpServletRequestWrapper {
    private final ByteArrayOutputStream cachedContent = new ByteArrayOutputStream();
    private boolean cacheFilled;

    public ContentCachingRequestWrapper(HttpServletRequest request) {
        super(request);
    }

    public ContentCachingRequestWrapper(HttpServletRequest request, int contentCacheLimit) {
        super(request);
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        fillCache();
        return new CachedBodyInputStream(getContentAsByteArray());
    }

    @Override
    public BufferedReader getReader() throws IOException {
        fillCache();
        String enc = getCharacterEncoding();
        Charset cs = enc != null ? Charset.forName(enc) : StandardCharsets.UTF_8;
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(cachedContent.toByteArray()), cs));
    }

    /** 把底层请求体一次性读完并缓存（后续 getInputStream 返回缓存内容的流）。 */
    private void fillCache() throws IOException {
        if (cacheFilled) {
            return;
        }
        synchronized (this) {
            if (cacheFilled) {
                return;
            }
            ServletInputStream in = super.getInputStream();
            if (in != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    cachedContent.write(buf, 0, n);
                }
            }
            cacheFilled = true;
        }
    }

    public byte[] getContentAsByteArray() {
        try {
            fillCache();
        } catch (IOException ignored) {
        }
        synchronized (this) {
            return cachedContent.toByteArray();
        }
    }

    private static final class CachedBodyInputStream extends ServletInputStream {
        private final ByteArrayInputStream in;

        CachedBodyInputStream(byte[] data) {
            this.in = new ByteArrayInputStream(data);
        }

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
    }
}
