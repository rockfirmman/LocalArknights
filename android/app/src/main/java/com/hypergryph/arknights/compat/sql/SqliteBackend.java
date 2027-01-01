package com.hypergryph.arknights.compat.sql;

/**
 * 极简 SQLite 后端抽象。Android 实现见 {@code AndroidSqliteBackend}（androidx.sqlite bundled 驱动，
 * 不经过 CursorWindow，可整块读写数 MB 的账号 JSON）；JVM 端验证实现见 jvmverify 里的 JdbcSqliteBackend。
 *
 * 约定：所有方法调用方已加锁，实现可假定串行调用；SQL 已经过 {@link SqliteDialectRewriter} 改写。
 */
public interface SqliteBackend {

    /**
     * 执行一条 SQL（带参数走预处理绑定；不带参数直接 exec），返回受影响行数。
     * 用于 INSERT / UPDATE / DELETE / DDL。
     */
    long update(String sql, Object[] args) throws Exception;

    /** 执行查询并取回全部结果。 */
    QueryResult query(String sql, Object[] args) throws Exception;

    /** 关闭连接。 */
    void close();
}
