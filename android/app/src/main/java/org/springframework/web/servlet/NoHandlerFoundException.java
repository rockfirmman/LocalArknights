package org.springframework.web.servlet;

public class NoHandlerFoundException extends Exception {
    private final String httpMethod;
    private final String requestURL;

    public NoHandlerFoundException(String httpMethod, String requestURL, org.springframework.http.HttpHeaders headers) {
        super("Request method '" + httpMethod + "' not supported for path " + requestURL);
        this.httpMethod = httpMethod;
        this.requestURL = requestURL;
    }

    public NoHandlerFoundException(String httpMethod, String requestURL) {
        this(httpMethod, requestURL, null);
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public String getRequestURL() {
        return requestURL;
    }
}
