package com.hypergryph.arknights.verify;

import com.hypergryph.arknights.compat.sql.QueryResult;
import com.hypergryph.arknights.compat.sql.SqliteBackend;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * JVM 验证用 SQLite 后端（xerial sqlite-jdbc）：与 Android 端 AndroidSqliteBackend 接口/语义一致，
 * 用于在桌面 JVM 上跑通共享业务代码 + MiniSpring HTTP 路由 + SQL 方言改写。
 */
public final class DesktopSqliteBackend implements SqliteBackend {

    private final Connection conn;

    public DesktopSqliteBackend(String dbPath) throws Exception {
        this.conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath);
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.execute("PRAGMA synchronous=NORMAL");
            st.execute("PRAGMA busy_timeout=5000");
            st.execute("PRAGMA temp_store=MEMORY");
        }
    }

    @Override
    public long update(String sql, Object[] args) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            ps.execute();
        }
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT changes()")) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    @Override
    public QueryResult query(String sql, Object[] args) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                int n = md.getColumnCount();
                String[] cols = new String[n];
                for (int i = 0; i < n; i++) {
                    cols[i] = md.getColumnLabel(i + 1);
                }
                List<Object[]> rows = new ArrayList<>();
                while (rs.next()) {
                    Object[] row = new Object[n];
                    for (int i = 0; i < n; i++) {
                        row[i] = normalize(rs.getObject(i + 1));
                    }
                    rows.add(row);
                }
                return new QueryResult(cols, rows);
            }
        }
    }

    /** 与 Android 后端对齐：整数一律 Long。 */
    private static Object normalize(Object o) {
        if (o instanceof Integer) {
            return ((Integer) o).longValue();
        }
        if (o instanceof Short) {
            return ((Short) o).longValue();
        }
        if (o instanceof Byte) {
            return ((Byte) o).longValue();
        }
        return o;
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        if (args == null) {
            return;
        }
        for (int i = 0; i < args.length; i++) {
            Object v = args[i];
            int idx = i + 1;
            if (v == null) {
                ps.setObject(idx, null);
            } else if (v instanceof String) {
                ps.setString(idx, (String) v);
            } else if (v instanceof Boolean) {
                ps.setInt(idx, ((Boolean) v) ? 1 : 0);
            } else if (v instanceof Double || v instanceof Float || v instanceof java.math.BigDecimal) {
                ps.setDouble(idx, ((Number) v).doubleValue());
            } else if (v instanceof Number) {
                ps.setLong(idx, ((Number) v).longValue());
            } else if (v instanceof byte[]) {
                ps.setBytes(idx, (byte[]) v);
            } else {
                ps.setString(idx, String.valueOf(v));
            }
        }
    }

    @Override
    public void close() {
        try {
            conn.close();
        } catch (Exception ignore) {
        }
    }
}
