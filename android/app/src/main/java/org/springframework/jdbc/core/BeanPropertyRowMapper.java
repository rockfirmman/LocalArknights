package org.springframework.jdbc.core;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Map;

/**
 * BeanPropertyRowMapper 兼容实现：列名 snake_case / camelCase（大小写不敏感）映射到 POJO 字段。
 * 值类型按字段类型做 JDBC 风格转换（SQLite 整数是 Long，结算类型字段可自动收窄）。
 */
public class BeanPropertyRowMapper<T> implements RowMapper<T> {

    private final Class<T> mappedClass;

    public BeanPropertyRowMapper(Class<T> mappedClass) {
        this.mappedClass = mappedClass;
    }

    public static <T> BeanPropertyRowMapper<T> newInstance(Class<T> mappedClass) {
        return new BeanPropertyRowMapper<>(mappedClass);
    }

    @Override
    public T mapRow(Map<String, Object> row, int rowNum) {
        try {
            T bean = mappedClass.getDeclaredConstructor().newInstance();
            for (Map.Entry<String, Object> e : row.entrySet()) {
                String prop = toPropertyName(e.getKey());
                if (prop == null) {
                    continue;
                }
                Field field = findField(mappedClass, prop);
                if (field == null) {
                    continue;
                }
                field.setAccessible(true);
                field.set(bean, JdbcTemplate.convert(e.getValue(), field.getType()));
            }
            return bean;
        } catch (Exception ex) {
            throw new DataAccessException("BeanPropertyRowMapper 映射 " + mappedClass.getName() + " 失败: " + ex, ex);
        }
    }

    /** "social_assist_char_list" → "socialassistcharlist"（后续按忽略大小写匹配字段名）。 */
    private static String toPropertyName(String column) {
        if (column == null) {
            return null;
        }
        String c = column.trim();
        if (c.length() >= 2 && c.startsWith("`") && c.endsWith("`")) {
            c = c.substring(1, c.length() - 1);
        }
        StringBuilder sb = new StringBuilder(c.length());
        boolean upperNext = false;
        for (int i = 0; i < c.length(); i++) {
            char ch = c.charAt(i);
            if (ch == '_') {
                upperNext = true;
                continue;
            }
            sb.append(upperNext ? Character.toUpperCase(ch) : Character.toLowerCase(ch));
            upperNext = false;
        }
        return sb.toString();
    }

    private static Field findField(Class<?> clazz, String name) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equalsIgnoreCase(name)) {
                    return f;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unused")
    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }
}
