package org.springframework.web.client;

import org.springframework.http.ResponseEntity;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 精简 RestTemplate：仅实现共享代码里用到的 getForEntity(url, type)。 */
public class RestTemplate {
    private int connectTimeout = 5000;
    private int readTimeout = 8000;

    public void setConnectTimeout(int millis) {
        this.connectTimeout = millis;
    }

    public void setReadTimeout(int millis) {
        this.readTimeout = millis;
    }

    @SuppressWarnings("unchecked")
    public <T> ResponseEntity<T> getForEntity(String url, Class<T> responseType, Object... uriVariables) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(connectTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] data = new byte[0];
            if (in != null) {
                try (InputStream is = in) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                    data = bos.toByteArray();
                }
            }
            String ct = conn.getContentType();
            if (responseType == String.class) {
                return (ResponseEntity<T>) ResponseEntity.status(code)
                        .contentType(ct)
                        .body(new String(data, StandardCharsets.UTF_8));
            }
            if (responseType == byte[].class) {
                return (ResponseEntity<T>) ResponseEntity.status(code).contentType(ct).body(data);
            }
            return (ResponseEntity<T>) ResponseEntity.status(code).body(null);
        } catch (Exception e) {
            throw new RestClientException("GET " + url + " failed: " + e, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public <T> T getForObject(String url, Class<T> responseType, Object... uriVariables) {
        ResponseEntity<T> entity = getForEntity(url, responseType, uriVariables);
        return entity.getBody();
    }

    public static class RestClientException extends RuntimeException {
        public RestClientException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
