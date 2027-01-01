package javax.servlet.http;

import javax.servlet.ServletInputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletRequestWrapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Enumeration;

/** HttpServletRequest 的默认委托包装器。 */
public class HttpServletRequestWrapper implements HttpServletRequest {
    private final HttpServletRequest request;

    public HttpServletRequestWrapper(HttpServletRequest request) {
        this.request = request;
    }

    public HttpServletRequest getRequest() {
        return request;
    }

    @Override public Object getAttribute(String name) { return request.getAttribute(name); }
    @Override public Enumeration<String> getAttributeNames() { return request.getAttributeNames(); }
    @Override public String getCharacterEncoding() { return request.getCharacterEncoding(); }
    @Override public void setCharacterEncoding(String env) throws java.io.UnsupportedEncodingException { request.setCharacterEncoding(env); }
    @Override public int getContentLength() { return request.getContentLength(); }
    @Override public long getContentLengthLong() { return request.getContentLengthLong(); }
    @Override public String getContentType() { return request.getContentType(); }
    @Override public ServletInputStream getInputStream() throws IOException { return request.getInputStream(); }
    @Override public String getParameter(String name) { return request.getParameter(name); }
    @Override public java.util.Map<String, String[]> getParameterMap() { return request.getParameterMap(); }
    @Override public Enumeration<String> getParameterNames() { return request.getParameterNames(); }
    @Override public String[] getParameterValues(String name) { return request.getParameterValues(name); }
    @Override public String getProtocol() { return request.getProtocol(); }
    @Override public String getScheme() { return request.getScheme(); }
    @Override public String getServerName() { return request.getServerName(); }
    @Override public int getServerPort() { return request.getServerPort(); }
    @Override public BufferedReader getReader() throws IOException { return request.getReader(); }
    @Override public String getRemoteAddr() { return request.getRemoteAddr(); }
    @Override public String getRemoteHost() { return request.getRemoteHost(); }
    @Override public void setAttribute(String name, Object o) { request.setAttribute(name, o); }
    @Override public void removeAttribute(String name) { request.removeAttribute(name); }
    @Override public java.util.Locale getLocale() { return request.getLocale(); }
    @Override public Enumeration<java.util.Locale> getLocales() { return request.getLocales(); }
    @Override public boolean isSecure() { return request.isSecure(); }
    @Override public int getRemotePort() { return request.getRemotePort(); }
    @Override public String getLocalName() { return request.getLocalName(); }
    @Override public String getLocalAddr() { return request.getLocalAddr(); }
    @Override public int getLocalPort() { return request.getLocalPort(); }
    @Override public String getHeader(String name) { return request.getHeader(name); }
    @Override public Enumeration<String> getHeaders(String name) { return request.getHeaders(name); }
    @Override public Enumeration<String> getHeaderNames() { return request.getHeaderNames(); }
    @Override public int getIntHeader(String name) { return request.getIntHeader(name); }
    @Override public long getDateHeader(String name) { return request.getDateHeader(name); }
    @Override public String getMethod() { return request.getMethod(); }
    @Override public String getPathInfo() { return request.getPathInfo(); }
    @Override public String getPathTranslated() { return request.getPathTranslated(); }
    @Override public String getContextPath() { return request.getContextPath(); }
    @Override public String getQueryString() { return request.getQueryString(); }
    @Override public String getRequestURI() { return request.getRequestURI(); }
    @Override public StringBuffer getRequestURL() { return request.getRequestURL(); }
    @Override public String getServletPath() { return request.getServletPath(); }
    @Override public String getRequestedSessionId() { return request.getRequestedSessionId(); }
}
