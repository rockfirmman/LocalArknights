package org.springframework.jdbc.core;

import java.util.Map;

/**
 * 行映射器。Android 端不依赖 java.sql.ResultSet：
 * 行以「列名 → 值」的有序 Map 传入（值为 null / String / Long / Double / byte[]）。
 */
public interface RowMapper<T> {
    T mapRow(Map<String, Object> row, int rowNum);
}
