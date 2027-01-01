package org.springframework.boot.web.servlet;

import javax.servlet.Filter;

public class FilterRegistrationBean<T extends Filter> {
    private final T filter;
    private String[] urlPatterns = new String[0];
    private int order = Integer.MAX_VALUE;

    public FilterRegistrationBean(T filter) {
        this.filter = filter;
    }

    public T getFilter() {
        return filter;
    }

    public FilterRegistrationBean<T> addUrlPatterns(String... urlPatterns) {
        this.urlPatterns = urlPatterns;
        return this;
    }

    public void setOrder(int order) {
        this.order = order;
    }

    public int getOrder() {
        return order;
    }

    public String[] getUrlPatterns() {
        return urlPatterns;
    }
}
