package org.springframework.http;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 精简版 ResponseEntity：支持控制器里用到的
 * ok() / status(int) / notFound() 构建器及 contentType / header / contentLength / body / build。
 */
public class ResponseEntity<T> {

    private final int status;
    private final T body;
    private final Map<String, List<String>> headers;

    private ResponseEntity(int status, T body, Map<String, List<String>> headers) {
        this.status = status;
        this.body = body;
        this.headers = headers == null ? new LinkedHashMap<>() : headers;
    }

    public int getStatusCodeValue() {
        return status;
    }

    public HttpStatus getStatusCode() {
        try {
            return HttpStatus.valueOf(status);
        } catch (Exception e) {
            return null;
        }
    }

    public T getBody() {
        return body;
    }

    public Map<String, List<String>> getHeaders() {
        return Collections.unmodifiableMap(headers);
    }

    public static BodyBuilder ok() {
        return new DefaultBuilder(200);
    }

    public static <T> ResponseEntity<T> ok(T body) {
        return new DefaultBuilder(200).body(body);
    }

    public static <T> ResponseEntity<T> ok(T body, org.springframework.http.HttpHeaders headers) {
        return new DefaultBuilder(200).body(body);
    }

    public static BodyBuilder status(int status) {
        return new DefaultBuilder(status);
    }

    public static BodyBuilder status(HttpStatus status) {
        return new DefaultBuilder(status.value());
    }

    public static <T> ResponseEntity<T> status(HttpStatus status, T body) {
        return new DefaultBuilder(status.value()).body(body);
    }

    public static HeadersBuilder<?> notFound() {
        return new DefaultBuilder(404);
    }

    public static BodyBuilder badRequest() {
        return new DefaultBuilder(400);
    }

    public static BodyBuilder internalServerError() {
        return new DefaultBuilder(500);
    }

    public static BodyBuilder accepted() {
        return new DefaultBuilder(202);
    }

    public static BodyBuilder created(java.net.URI location) {
        return new DefaultBuilder(201).header("Location", location.toString());
    }

    public static BodyBuilder noContent() {
        return new DefaultBuilder(204);
    }

    public interface HeadersBuilder<B extends HeadersBuilder<B>> {
        B header(String headerName, String... headerValues);

        B headers(org.springframework.http.HttpHeaders headers);

        B allow(org.springframework.web.bind.annotation.RequestMethod... allowedMethods);

        <T> ResponseEntity<T> build();
    }

    public interface BodyBuilder extends HeadersBuilder<BodyBuilder> {
        BodyBuilder contentType(MediaType contentType);

        BodyBuilder contentType(String contentType);

        BodyBuilder contentLength(long contentLength);

        <T> ResponseEntity<T> body(T body);
    }

    private static class DefaultBuilder implements BodyBuilder {
        private final int status;
        private final Map<String, List<String>> headers = new LinkedHashMap<>();

        DefaultBuilder(int status) {
            this.status = status;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder header(String headerName, String... headerValues) {
            List<String> list = headers.computeIfAbsent(headerName, k -> new ArrayList<>());
            if (headerValues != null) {
                for (String v : headerValues) {
                    list.add(v);
                }
            }
            return this;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder headers(org.springframework.http.HttpHeaders h) {
            return this;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder allow(org.springframework.web.bind.annotation.RequestMethod... allowedMethods) {
            return this;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder contentType(MediaType contentType) {
            if (contentType != null) {
                header("Content-Type", contentType.toString());
            }
            return this;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder contentType(String contentType) {
            if (contentType != null) {
                header("Content-Type", contentType);
            }
            return this;
        }

        @Override
        public org.springframework.http.ResponseEntity.BodyBuilder contentLength(long contentLength) {
            header("Content-Length", Long.toString(contentLength));
            return this;
        }

        @Override
        public <T> org.springframework.http.ResponseEntity<T> body(T body) {
            return new org.springframework.http.ResponseEntity<>(status, body, headers);
        }

        @Override
        public <T> org.springframework.http.ResponseEntity<T> build() {
            return new org.springframework.http.ResponseEntity<>(status, null, headers);
        }
    }
}
