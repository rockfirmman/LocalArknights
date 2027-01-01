package org.springframework.jdbc.core;

import com.hypergryph.arknights.compat.sql.QueryResult;
import com.hypergryph.arknights.compat.sql.SqliteBackend;
import com.hypergryph.arknights.compat.sql.SqliteDialectRewriter;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * SQLite 版 JdbcTemplate 兼容实现：方法签名对齐共享 DAO 里用到的 Spring JdbcTemplate 子集，
 * SQL 先经 {@link SqliteDialectRewriter} 把 MySQL 方言翻成 SQLite，再交给平台 {@link SqliteBackend} 执行。
 */
public class JdbcTemplate {

    private final SqliteBackend backend;
    private final SqliteDialectRewriter rewriter = new SqliteDialectRewriter();

    /** 桌面端构造路径（MySQL）：Android 上不可用，仅保证共享源码编译通过。 */
    public JdbcTemplate(DriverManagerDataSource unused) {
        throw new UnsupportedOperationException(
                "MySQL DriverManagerDataSource 仅桌面端可用；Android 端请使用 JdbcTemplate(SqliteBackend)");
    }

    /** Android / JVM 验证端构造：基于 SQLite 后端。 */
    public JdbcTemplate(SqliteBackend backend) {
        this.backend = backend;
    }

    public SqliteBackend getBackend() {
        return backend;
    }

    // ------------------------------------------------------------------ execute / update

    public void execute(final String sql) {
        runUpdate(sql, null);
    }

    public int update(String sql, Object... args) {
        return (int) runUpdate(sql, args);
    }

    private synchronized long runUpdate(String sql, Object[] args) {
        List<String> stmts = rewriter.rewriteScript(sql);
        long total = 0;
        boolean hasArgs = args != null && args.length > 0;
        for (int i = 0; i < stmts.size(); i++) {
            String stmt = stmts.get(i);
            if (stmt == null || stmt.trim().isEmpty()) {
                continue;
            }
            // 多语句脚本只可能是无参 DDL dump；单语句才绑定参数
            Object[] useArgs = (hasArgs && stmts.size() == 1) ? args : null;
            try {
                total += backend.update(stmt, useArgs);
            } catch (Exception e) {
                throw new DataAccessException("SQL 执行失败: [" + stmt + "] 原因: " + e, e);
            }
        }
        return total;
    }

    // ------------------------------------------------------------------ query*

    public List<Map<String, Object>> queryForList(String sql) {
        return queryForList(sql, new Object[0]);
    }

    public List<Map<String, Object>> queryForList(String sql, Object... args) {
        QueryResult qr = runQuery(sql, args);
        List<Map<String, Object>> out = new ArrayList<>(qr.rows.size());
        for (Object[] row : qr.rows) {
            out.add(qr.toMap(row));
        }
        return out;
    }

    public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
        QueryResult qr = runQuery(sql, args);
        if (qr.columns.length != 1) {
            throw new IncorrectResultSizeDataAccessException(
                    "queryForList 期望单列结果，实际列数=" + qr.columns.length + " sql=" + sql);
        }
        List<T> out = new ArrayList<>(qr.rows.size());
        for (Object[] row : qr.rows) {
            out.add(convert(row[0], elementType));
        }
        return out;
    }

    public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
        QueryResult qr = runQuery(sql, args);
        if (qr.rows.isEmpty()) {
            return null;
        }
        if (qr.rows.size() > 1) {
            throw new IncorrectResultSizeDataAccessException(
                    "queryForObject 期望 1 行结果，实际 " + qr.rows.size() + " 行 sql=" + sql);
        }
        return convert(qr.rows.get(0)[0], requiredType);
    }

    public <T> List<T> query(String sql, RowMapper<T> rowMapper) {
        return query(sql, new Object[0], rowMapper);
    }

    public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
        return query(sql, args, rowMapper);
    }

    public <T> List<T> query(String sql, Object[] args, RowMapper<T> rowMapper) {
        QueryResult qr = runQuery(sql, args);
        List<T> out = new ArrayList<>(qr.rows.size());
        int i = 0;
        for (Object[] row : qr.rows) {
            out.add(rowMapper.mapRow(qr.toMap(row), i++));
        }
        return out;
    }

    private QueryResult runQuery(String sql, Object[] args) {
        String rewritten = rewriter.rewriteStatement(sql);
        try {
            synchronized (this) {
                return backend.query(rewritten, args);
            }
        } catch (Exception e) {
            throw new DataAccessException("SQL 查询失败: [" + rewritten + "] 原因: " + e, e);
        }
    }

    // ------------------------------------------------------------------ 类型转换

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <T> T convert(Object v, Class<T> type) {
        if (type == null) {
            return (T) v;
        }
        if (v == null) {
            if (type.isPrimitive()) {
                if (type == boolean.class) return (T) Boolean.FALSE;
                if (type == long.class) return (T) Long.valueOf(0L);
                if (type == int.class) return (T) Integer.valueOf(0);
                if (type == short.class) return (T) Short.valueOf((short) 0);
                if (type == byte.class) return (T) Byte.valueOf((byte) 0);
                if (type == double.class) return (T) Double.valueOf(0d);
                if (type == float.class) return (T) Float.valueOf(0f);
                if (type == char.class) return (T) Character.valueOf('\0');
            }
            return null;
        }
        if (type.isInstance(v)) {
            return (T) v;
        }
        try {
            if (type == String.class) {
                return (T) String.valueOf(v);
            }
            if (type == Integer.class || type == int.class) {
                if (v instanceof Number) return (T) Integer.valueOf(((Number) v).intValue());
                return (T) Integer.valueOf(new BigDecimal(String.valueOf(v).trim()).intValueExact());
            }
            if (type == Long.class || type == long.class) {
                if (v instanceof Number) return (T) Long.valueOf(((Number) v).longValue());
                return (T) Long.valueOf(new BigDecimal(String.valueOf(v).trim()).longValueExact());
            }
            if (type == Short.class || type == short.class) {
                if (v instanceof Number) return (T) Short.valueOf(((Number) v).shortValue());
                return (T) Short.valueOf(Short.parseShort(String.valueOf(v).trim()));
            }
            if (type == Byte.class || type == byte.class) {
                if (v instanceof Number) return (T) Byte.valueOf(((Number) v).byteValue());
                return (T) Byte.valueOf(Byte.parseByte(String.valueOf(v).trim()));
            }
            if (type == Double.class || type == double.class) {
                if (v instanceof Number) return (T) Double.valueOf(((Number) v).doubleValue());
                return (T) Double.valueOf(String.valueOf(v).trim());
            }
            if (type == Float.class || type == float.class) {
                if (v instanceof Number) return (T) Float.valueOf(((Number) v).floatValue());
                return (T) Float.valueOf(String.valueOf(v).trim());
            }
            if (type == Boolean.class || type == boolean.class) {
                if (v instanceof Number) return (T) Boolean.valueOf(((Number) v).intValue() != 0);
                String s = String.valueOf(v).trim();
                return (T) Boolean.valueOf("true".equalsIgnoreCase(s) || "1".equals(s) || "y".equalsIgnoreCase(s));
            }
            if (type == BigDecimal.class) {
                if (v instanceof BigDecimal) return (T) v;
                return (T) new BigDecimal(String.valueOf(v).trim());
            }
            if (type == BigInteger.class) {
                if (v instanceof BigInteger) return (T) v;
                if (v instanceof Number) return (T) BigInteger.valueOf(((Number) v).longValue());
                return (T) new BigInteger(String.valueOf(v).trim());
            }
            if (type.isEnum()) {
                return (T) Enum.valueOf((Class<Enum>) type, String.valueOf(v));
            }
        } catch (Exception e) {
            throw new DataAccessException("无法把值 [" + v + "](" + v.getClass().getSimpleName()
                    + ") 转换为 " + type.getName() + ": " + e, e);
        }
        throw new DataAccessException("无法把值 [" + v + "](" + v.getClass().getSimpleName()
                + ") 转换为 " + type.getName());
    }
}
