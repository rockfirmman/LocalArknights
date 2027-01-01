package com.hypergryph.arknights.compat.sql;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SQLite 查询结果：列名 + 行（每行 Object[]，值类型为 null / Long / Double / String / byte[]）。 */
public final class QueryResult {
    public final String[] columns;
    public final List<Object[]> rows;

    public QueryResult(String[] columns, List<Object[]> rows) {
        this.columns = columns == null ? new String[0] : columns;
        this.rows = rows == null ? new ArrayList<>() : rows;
    }

    /** 按列名（不区分大小写）找下标，找不到返回 -1。 */
    public int columnIndex(String name) {
        if (name == null) {
            return -1;
        }
        for (int i = 0; i < columns.length; i++) {
            if (columns[i] != null && columns[i].equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    public Map<String, Object> toMap(Object[] row) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < columns.length; i++) {
            String col = columns[i] == null ? ("column" + i) : columns[i];
            map.put(col, i < row.length ? row[i] : null);
        }
        return map;
    }
}
