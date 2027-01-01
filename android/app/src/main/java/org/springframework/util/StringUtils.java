package org.springframework.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public abstract class StringUtils {

    public static boolean isEmpty(Object str) {
        return str == null || "".equals(str);
    }

    public static boolean hasLength(CharSequence str) {
        return str != null && str.length() > 0;
    }

    public static boolean hasText(String str) {
        if (str == null) {
            return false;
        }
        for (int i = 0; i < str.length(); i++) {
            if (!Character.isWhitespace(str.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static String[] concatenateStringArrays(String[] array1, String[] array2) {
        if (array1 == null || array1.length == 0) {
            return array2;
        }
        if (array2 == null || array2.length == 0) {
            return array1;
        }
        List<String> out = new ArrayList<>(array1.length + array2.length);
        for (String s : array1) out.add(s);
        for (String s : array2) out.add(s);
        return out.toArray(new String[0]);
    }

    public static boolean hasText(CharSequence str) {
        if (str == null) {
            return false;
        }
        for (int i = 0; i < str.length(); i++) {
            if (!Character.isWhitespace(str.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public static String collectionToCommaDelimitedString(Collection<?> coll) {
        if (coll == null || coll.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object o : coll) {
            if (sb.length() > 0) sb.append(',');
            sb.append(o);
        }
        return sb.toString();
    }
}
