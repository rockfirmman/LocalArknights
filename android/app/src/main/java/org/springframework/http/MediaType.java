package org.springframework.http;

import java.io.Serializable;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 精简版 MediaType：覆盖控制器里用到的常量、valueOf / parseMediaType 与常用 getter。 */
public final class MediaType implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String ALL_VALUE = "*/*";
    public static final String APPLICATION_JSON_VALUE = "application/json";
    public static final String APPLICATION_OCTET_STREAM_VALUE = "application/octet-stream";
    public static final String APPLICATION_PDF_VALUE = "application/pdf";
    public static final String APPLICATION_XML_VALUE = "application/xml";
    public static final String TEXT_HTML_VALUE = "text/html";
    public static final String TEXT_PLAIN_VALUE = "text/plain";
    public static final String TEXT_XML_VALUE = "text/xml";
    public static final String IMAGE_PNG_VALUE = "image/png";
    public static final String IMAGE_JPEG_VALUE = "image/jpeg";
    public static final String IMAGE_GIF_VALUE = "image/gif";
    public static final String APPLICATION_FORM_URLENCODED_VALUE = "application/x-www-form-urlencoded";

    public static final MediaType ALL = new MediaType("*", "*");
    public static final MediaType APPLICATION_JSON = new MediaType("application", "json");
    public static final MediaType APPLICATION_JSON_UTF8 = new MediaType("application", "json", StandardCharsets.UTF_8);
    public static final MediaType APPLICATION_OCTET_STREAM = new MediaType("application", "octet-stream");
    public static final MediaType TEXT_HTML = new MediaType("text", "html");
    public static final MediaType TEXT_PLAIN = new MediaType("text", "plain");
    public static final MediaType TEXT_XML = new MediaType("text", "xml");
    public static final MediaType APPLICATION_XML = new MediaType("application", "xml");
    public static final MediaType IMAGE_PNG = new MediaType("image", "png");
    public static final MediaType IMAGE_JPEG = new MediaType("image", "jpeg");
    public static final MediaType IMAGE_GIF = new MediaType("image", "gif");
    public static final MediaType APPLICATION_FORM_URLENCODED = new MediaType("application", "x-www-form-urlencoded");

    private final String type;
    private final String subtype;
    private final Map<String, String> parameters;
    private final String value;
    private final Charset charset;

    private MediaType(String type, String subtype) {
        this(type, subtype, null, null);
    }

    private MediaType(String type, String subtype, Charset charset) {
        this(type, subtype, charset, null);
    }

    private MediaType(String type, String subtype, Charset charset, Map<String, String> parameters) {
        this.type = type;
        this.subtype = subtype;
        Map<String, String> p = new LinkedHashMap<>();
        if (parameters != null) {
            p.putAll(parameters);
        }
        if (charset != null) {
            p.put("charset", charset.name());
        }
        this.parameters = p;
        this.charset = charset != null ? charset : (p.containsKey("charset") ? parseCharset(p.get("charset")) : null);
        StringBuilder sb = new StringBuilder();
        sb.append(type).append('/').append(subtype);
        for (Map.Entry<String, String> e : p.entrySet()) {
            sb.append(';').append(e.getKey()).append('=').append(e.getValue());
        }
        this.value = sb.toString();
    }

    private static Charset parseCharset(String name) {
        try {
            return Charset.forName(name.trim().replace("\"", ""));
        } catch (Exception e) {
            return null;
        }
    }

    public static MediaType valueOf(String value) {
        return parseMediaType(value);
    }

    public static MediaType parseMediaType(String value) {
        if (value == null) {
            throw new IllegalArgumentException("media type must not be null");
        }
        String[] parts = value.split(";");
        String full = parts[0].trim();
        int slash = full.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException("invalid media type: " + value);
        }
        String type = full.substring(0, slash).trim().toLowerCase(Locale.ROOT);
        String subtype = full.substring(slash + 1).trim().toLowerCase(Locale.ROOT);
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 1; i < parts.length; i++) {
            String seg = parts[i].trim();
            if (seg.isEmpty()) continue;
            int eq = seg.indexOf('=');
            if (eq < 0) continue;
            params.put(seg.substring(0, eq).trim().toLowerCase(Locale.ROOT), seg.substring(eq + 1).trim().replace("\"", ""));
        }
        return new MediaType(type, subtype, null, params);
    }

    public String getType() {
        return type;
    }

    public String getSubtype() {
        return subtype;
    }

    public Charset getCharset() {
        return charset;
    }

    public Map<String, String> getParameters() {
        return parameters;
    }

    public String getTypeSubtype() {
        return type + "/" + subtype;
    }

    public String getValue() {
        return value;
    }

    public String toString() {
        return value;
    }

    public boolean equals(Object o) {
        return (o instanceof MediaType) && value.equals(((MediaType) o).value);
    }

    public int hashCode() {
        return value.hashCode();
    }
}
