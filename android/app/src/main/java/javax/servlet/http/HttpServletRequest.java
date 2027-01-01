package javax.servlet.http;

import javax.servlet.ServletRequest;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Enumeration;

public interface HttpServletRequest extends ServletRequest {
    String BASIC_AUTH = "BASIC";
    String FORM_AUTH = "FORM";
    String CLIENT_CERT_AUTH = "CLIENT_CERT";
    String DIGEST_AUTH = "DIGEST";

    String getHeader(String name);

    Enumeration<String> getHeaders(String name);

    Enumeration<String> getHeaderNames();

    int getIntHeader(String name) throws NumberFormatException;

    long getDateHeader(String name);

    String getMethod();

    String getPathInfo();

    String getPathTranslated();

    String getContextPath();

    String getQueryString();

    String getRequestURI();

    StringBuffer getRequestURL();

    String getServletPath();

    String getRequestedSessionId();
}
