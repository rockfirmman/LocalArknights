package javax.servlet;

/** 占位（共享代码未直接使用 ServletRequestWrapper，保留给 HttpServletRequestWrapper 的 import）。 */
public abstract class ServletRequestWrapper implements ServletRequest {
    private final ServletRequest request;

    protected ServletRequestWrapper(ServletRequest request) {
        this.request = request;
    }

    public ServletRequest getRequest() {
        return request;
    }
}
