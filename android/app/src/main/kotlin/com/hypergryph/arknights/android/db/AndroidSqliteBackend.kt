package com.hypergryph.arknights.android.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hypergryph.arknights.compat.sql.QueryResult
import com.hypergryph.arknights.compat.sql.SqliteBackend
import java.math.BigDecimal
import java.math.BigInteger

/**
 * Android 端 SQLite 后端：使用随 APK 分发的 bundled SQLite（不依赖系统 SQLite 版本），
 * 直接通过 SQLiteStatement 读取整块文本（不经 CursorWindow，规避 2MB 单行限制），
 * 数 MB 的账号存档 JSON 可整列读写。
 *
 * 线程模型：调用方（SQLite 版 JdbcTemplate）已加锁串行调用，这里不再加锁。
 */
class AndroidSqliteBackend(dbPath: String) : SqliteBackend {

    private val conn: SQLiteConnection = BundledSQLiteDriver().open(dbPath)

    init {
        exec("PRAGMA journal_mode=WAL")
        exec("PRAGMA synchronous=NORMAL")
        exec("PRAGMA busy_timeout=5000")
        exec("PRAGMA temp_store=MEMORY")
    }

    private fun exec(sql: String) {
        val st = conn.prepare(sql)
        try {
            st.step()
        } finally {
            st.close()
        }
    }

    override fun update(sql: String, args: Array<Any?>?): Long {
        val st = conn.prepare(sql)
        try {
            if (args != null && args.isNotEmpty()) {
                bindAll(st, args)
            }
            st.step()
        } finally {
            st.close()
        }
        val cs = conn.prepare("SELECT changes()")
        try {
            return if (cs.step()) cs.getLong(0) else 0L
        } finally {
            cs.close()
        }
    }

    override fun query(sql: String, args: Array<Any?>?): QueryResult {
        val st = conn.prepare(sql)
        try {
            if (args != null && args.isNotEmpty()) {
                bindAll(st, args)
            }
            val n = st.getColumnCount()
            val cols = Array(n) { st.getColumnName(it) }
            val rows = ArrayList<Array<Any?>>()
            while (st.step()) {
                val row = arrayOfNulls<Any?>(n)
                for (i in 0 until n) {
                    row[i] = readValue(st, i)
                }
                @Suppress("UNCHECKED_CAST")
                rows.add(row as Array<Any?>)
            }
            @Suppress("UNCHECKED_CAST")
            return QueryResult(cols as Array<String>, rows as List<Array<Any?>>)
        } finally {
            st.close()
        }
    }

    override fun close() {
        try {
            conn.close()
        } catch (_: Throwable) {
        }
    }

    private fun bindAll(st: SQLiteStatement, args: Array<Any?>) {
        for (i in args.indices) {
            val idx = i + 1
            when (val v = args[i]) {
                null -> st.bindNull(idx)
                is String -> st.bindText(idx, v)
                is Boolean -> st.bindLong(idx, if (v) 1L else 0L)
                is Int -> st.bindLong(idx, v.toLong())
                is Long -> st.bindLong(idx, v)
                is Short -> st.bindLong(idx, v.toLong())
                is Byte -> st.bindLong(idx, v.toLong())
                is Float -> st.bindDouble(idx, v.toDouble())
                is Double -> st.bindDouble(idx, v)
                is BigDecimal -> st.bindDouble(idx, v.toDouble())
                is BigInteger -> st.bindLong(idx, v.toLong())
                is ByteArray -> st.bindBlob(idx, v)
                is Number -> st.bindLong(idx, v.toLong())
                else -> st.bindText(idx, v.toString())
            }
        }
    }

    private fun readValue(st: SQLiteStatement, i: Int): Any? {
        if (st.isNull(i)) {
            return null
        }
        // SQLite 列类型：1=INTEGER 2=FLOAT 3=TEXT 4=BLOB 5=NULL
        return when (st.getColumnType(i)) {
            1 -> st.getLong(i)
            2 -> st.getDouble(i)
            3 -> st.getText(i)
            4 -> st.getBlob(i)
            else -> null
        }
    }
}
