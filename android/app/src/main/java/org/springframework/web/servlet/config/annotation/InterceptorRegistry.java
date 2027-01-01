package org.springframework.web.servlet.config.annotation;

import org.springframework.web.servlet.HandlerInterceptor;

import java.util.ArrayList;
import java.util.List;

public class InterceptorRegistry {
    private final List<HandlerInterceptor> interceptors = new ArrayList<>();

    public InterceptorRegistration addInterceptor(HandlerInterceptor interceptor) {
        interceptors.add(interceptor);
        return new InterceptorRegistration(interceptor);
    }

    public List<HandlerInterceptor> getInterceptors() {
        return interceptors;
    }

    public static class InterceptorRegistration {
        private final HandlerInterceptor interceptor;

        InterceptorRegistration(HandlerInterceptor interceptor) {
            this.interceptor = interceptor;
        }

        public InterceptorRegistration addPathPatterns(String... patterns) {
            return this;
        }

        public InterceptorRegistration excludePathPatterns(String... patterns) {
            return this;
        }

        public InterceptorRegistration order(int order) {
            return this;
        }
    }
}
