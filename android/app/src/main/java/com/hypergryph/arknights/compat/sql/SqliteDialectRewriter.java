package com.hypergryph.arknights.compat.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MySQL → SQLite 方言改写器（共享 DAO 里的 SQL 保持 MySQL 写法不变，Android 端执行前在此翻译）。
 *
 * <p>覆盖范围（全部 DAO 语句逐条核对过）：
 * <ul>
 *   <li>DDL：CREATE TABLE 去 COMMENT/ENGINE/CHARSET/COLLATE、AUTO_INCREMENT → INTEGER PRIMARY KEY AUTOINCREMENT、
 *       PRIMARY KEY USING BTREE、内联 UNIQUE KEY → UNIQUE(...)、普通 KEY → 独立 CREATE INDEX、json → TEXT、
 *       多语句脚本拆分、SET NAMES / SET FOREIGN_KEY_CHECKS 跳过、ALTER TABLE AUTO_INCREMENT = N → sqlite_sequence；</li>
 *   <li>DML：JSON 路径 {@code col -> '$.a'}/{@code ->> '$.a'} → json_extract(col,'$.a')；
 *       {@code col -> ?}（省略路径参数）按是否处于 WHERE 条件位改写为 json_extract(col, ?) [IS NOT NULL]；
 *       {@code ON DUPLICATE KEY UPDATE a=VALUES(a)} → ON CONFLICT(主键) DO UPDATE SET a=excluded.a；
 *       INSERT IGNORE → INSERT OR IGNORE；</li>
 *   <li>MySQL 多表删除 {@code DELETE alias FROM tbl alias JOIN ...} → DELETE FROM tbl WHERE rowid IN (SELECT alias.rowid FROM ...)；</li>
 *   <li>JSON_UNQUOTE(JSON_EXTRACT(...)) → json_extract(...)；DATE(FROM_UNIXTIME(x)) → date(x,'unixepoch','+8 hours')；</li>
 *   <li>SHOW TABLES LIKE ? → sqlite_master 查询；NOW() → CURRENT_TIMESTAMP；SELECT VERSION() → sqlite_version()。</li>
 * </ul>
 */
public final class SqliteDialectRewriter {

    /** 表名(小写) → 主键列列表（SQLite 文本，如 "`uid`,`run_id`"），执行 CREATE TABLE 时记录。 */
    private final Map<String, String> primaryKeys = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ 对外入口

    /** 改写一个脚本（可能是多条语句串联的 DDL dump），返回按顺序要执行的 SQLite 语句列表。 */
    public synchronized List<String> rewriteScript(String script) {
        List<String> out = new ArrayList<>();
        if (script == null) {
            return out;
        }
        for (String raw : splitStatements(script)) {
            String s = raw.trim();
            if (s.isEmpty()) {
                continue;
            }
            String up = s.toUpperCase(Locale.ROOT);
            // mySQL dump 头尾的会话设置，SQLite 无对应物，直接跳过
            if (up.startsWith("SET ") || up.startsWith("SET\t") || up.startsWith("SET\n")) {
                continue;
            }
            out.addAll(rewriteOne(s));
        }
        return out;
    }

    /** 改写单条语句。 */
    public synchronized String rewriteStatement(String sql) {
        String s = stripTrailingSemicolon(sql.trim());
        List<String> pieces = rewriteOne(s);
        if (pieces.isEmpty()) {
            return s;
        }
        if (pieces.size() == 1) {
            return pieces.get(0);
        }
        StringBuilder sb = new StringBuilder();
        for (String p : pieces) {
            if (sb.length() > 0) sb.append(";\n");
            sb.append(p);
        }
        return sb.toString();
    }

    private List<String> rewriteOne(String s) {
        String up = s.toUpperCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (up.startsWith("CREATE TABLE") || up.startsWith("CREATE TEMPORARY TABLE")) {
            out.addAll(rewriteCreateTable(s));
        } else if (up.startsWith("ALTER TABLE")) {
            if (Pattern.compile("(?is)ALTER\\s+TABLE\\s+[^\\s]+\\s+AUTO_INCREMENT\\s*=\\s*\\d+").matcher(s).find()) {
                out.addAll(rewriteAlterAutoIncrement(s));
            } else {
                out.add(rewriteAlter(s));
            }
        } else {
            out.add(rewriteDml(s));
        }
        return out;
    }

    // ------------------------------------------------------------------ DDL

    private List<String> rewriteCreateTable(String sql) {
        List<String> pieces = new ArrayList<>();
        String s = sql;

        // 表名
        String table = null;
        Matcher tm = Pattern.compile("(?is)^CREATE\\s+(?:TEMPORARY\\s+)?TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?[`\"\\[]?(\\w+)[`\"\\]]?").matcher(s);
        if (tm.find()) {
            table = tm.group(1);
        }

        // 1) 列注释
        s = s.replaceAll("(?is)COMMENT\\s+'[^']*'", " ");
        // 2) 表尾选项（ENGINE=... / DEFAULT CHARSET=... / AUTO_INCREMENT=... / ROW_FORMAT=... 等）
        s = s.replaceAll("(?is)\\)\\s*(?:ENGINE|DEFAULT\\s+CHARSET|CHARSET|COLLATE)\\b.*$", ")");
        // 3) 列级字符集/排序规则（含换行断行的 CHARACTER \nSET ...）
        s = s.replaceAll("(?is)CHARACTER\\s+SET\\s+\\w+", " ");
        s = s.replaceAll("(?is)COLLATE\\s*=?\\s*\\w+", " ");
        // 4) AUTO_INCREMENT 列 → INTEGER PRIMARY KEY AUTOINCREMENT（SQLite 里必须是 INTEGER）
        String autoCol = null;
        Matcher am = Pattern.compile("(?is)(`?\\w+`?)\\s+(?:BIG)?INT(?:EGER)?\\s*(?:\\(\\s*\\d+\\s*\\))?\\s*(?:NOT\\s+NULL\\s+|NULL\\s+)?AUTO_INCREMENT(?:\\s+PRIMARY\\s+KEY)?").matcher(s);
        if (am.find()) {
            autoCol = stripQuotes(am.group(1));
            s = am.replaceAll("$1 INTEGER PRIMARY KEY AUTOINCREMENT");
            if (table != null) {
                // 去掉与之重复的表级主键约束（PK (id) / PK USING BTREE (id)）
                s = s.replaceAll("(?is),?\\s*PRIMARY\\s+KEY\\s*(?:USING\\s+BTREE\\s*)?\\(\\s*`?" + Pattern.quote(autoCol) + "`?\\s*\\)", "");
            }
        }
        // 5) PRIMARY KEY USING BTREE (...)
        s = s.replaceAll("(?is)PRIMARY\\s+KEY\\s+USING\\s+BTREE\\s*\\(", "PRIMARY KEY (");

        // 6) UNIQUE KEY name (cols) → UNIQUE (cols)
        Matcher um = Pattern.compile("(?is)(,?)\\s*UNIQUE\\s+KEY\\s+`?\\w+`?\\s*(\\([^)]*\\))").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (um.find()) {
            um.appendReplacement(sb, ", UNIQUE " + Matcher.quoteReplacement(um.group(2)));
        }
        um.appendTail(sb);
        s = sb.toString();

        // 7) KEY name (cols) → 独立 CREATE INDEX
        List<String> indexes = new ArrayList<>();
        Matcher km = Pattern.compile("(?is),\\s*KEY\\s+`?(\\w+)`?\\s*(\\([^)]*\\))").matcher(s);
        sb = new StringBuffer();
        while (km.find()) {
            if (table != null) {
                indexes.add("CREATE INDEX IF NOT EXISTS `" + km.group(1) + "` ON `" + table + "` " + km.group(2));
            }
            km.appendReplacement(sb, "");
        }
        km.appendTail(sb);
        s = sb.toString();

        // 8) json 类型 → TEXT（避免 NUMERIC 亲和性把 JSON 字符串字面量转成数字）
        s = s.replaceAll("(?i)(`?\\w+`?\\s+)json(\\s+(?:NULL|NOT\\s+NULL|DEFAULT))", "$1TEXT$2");

        // 9) 清理被删元素留下的逗号
        s = s.replaceAll(",\\s*,", ",");
        s = s.replaceAll(",\\s*\\)", "\n)");
        s = s.replaceAll("\\(\\s*,", "(");

        // 10) 记录主键，供 ON DUPLICATE KEY → ON CONFLICT(主键) 推断
        if (table != null) {
            recordPrimaryKey(table, s);
        }

        pieces.add(s);
        pieces.addAll(indexes);
        return pieces;
    }

    private void recordPrimaryKey(String table, String sqliteDdl) {
        Matcher pk = Pattern.compile("(?is)PRIMARY\\s+KEY\\s*\\(([^)]+)\\)").matcher(sqliteDdl);
        if (pk.find()) {
            StringBuilder sb = new StringBuilder();
            for (String c : pk.group(1).split(",")) {
                String name = stripQuotes(c.trim());
                if (name.isEmpty()) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append('`').append(name).append('`');
            }
            if (sb.length() > 0) {
                primaryKeys.put(table.toLowerCase(Locale.ROOT), sb.toString());
                return;
            }
        }
        Matcher inline = Pattern.compile("(?is)(`?\\w+`?)\\s+INTEGER\\s+PRIMARY\\s+KEY\\s+AUTOINCREMENT").matcher(sqliteDdl);
        if (inline.find()) {
            primaryKeys.put(table.toLowerCase(Locale.ROOT), "`" + stripQuotes(inline.group(1)) + "`");
        }
    }

    private String rewriteAlter(String sql) {
        String s = sql.replaceAll("(?is)COMMENT\\s+'[^']*'", " ");
        s = s.replaceAll("(?is)COLLATE\\s*=?\\s*\\w+", " ");
        return s.trim();
    }

    /** MySQL 5.7 时代的 ALTER TABLE x AUTO_INCREMENT = N（userDao 建表后设置起始 UID 10000000）→ sqlite_sequence。 */
    private List<String> rewriteAlterAutoIncrement(String sql) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("(?is)ALTER\\s+TABLE\\s+[`\"]?(\\w+)[`\"]?\\s+AUTO_INCREMENT\\s*=\\s*(\\d+)").matcher(sql);
        if (!m.find()) {
            return out;
        }
        String table = m.group(1);
        long next = Long.parseLong(m.group(2));
        long seq = Math.max(0, next - 1);   // SQLite AUTOINCREMENT 下一个值 = seq + 1
        out.add("INSERT INTO sqlite_sequence (name, seq) SELECT '" + table + "', " + seq
                + " WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = '" + table + "')");
        out.add("UPDATE sqlite_sequence SET seq = " + seq + " WHERE name = '" + table + "'");
        return out;
    }

    // ------------------------------------------------------------------ DML

    private String rewriteDml(String sql) {
        String out = sql.trim();

        // SHOW TABLES LIKE ? → sqlite_master
        if (out.toUpperCase(Locale.ROOT).startsWith("SHOW TABLES")) {
            out = "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE ?";
            return out;
        }
        // SELECT VERSION()
        out = out.replaceAll("(?is)SELECT\\s+VERSION\\s*\\(\\s*\\)", "SELECT sqlite_version()");
        out = out.replaceAll("(?is)\\bNOW\\s*\\(\\s*\\)", "CURRENT_TIMESTAMP");

        // MySQL 多表删除：DELETE alias FROM tbl alias rest → DELETE FROM tbl WHERE rowid IN (SELECT alias.rowid FROM tbl alias rest)
        Matcher dm = Pattern.compile("(?is)^\\s*DELETE\\s+(\\w+)\\s+FROM\\s+(`?[\\w]+`?)\\s+(\\w+)\\s+(.*)$").matcher(out);
        if (dm.matches() && dm.group(1).equals(dm.group(3))) {
            String alias = dm.group(1);
            String table = dm.group(2);
            String rest = dm.group(4);
            out = "DELETE FROM " + table + " WHERE rowid IN (SELECT " + alias + ".rowid FROM " + table + " "
                    + alias + " " + rest + ")";
        }

        // ON DUPLICATE KEY UPDATE ... → ON CONFLICT (主键) DO UPDATE SET ...（VALUES(col) → excluded.col）
        Matcher om = Pattern.compile("(?is)\\s+ON\\s+DUPLICATE\\s+KEY\\s+UPDATE\\s+(.*)$").matcher(out);
        if (om.find()) {
            String head = out.substring(0, om.start());
            String updates = om.group(1);
            updates = updates.replaceAll("(?is)VALUES\\s*\\(\\s*(`?\\w+`?)\\s*\\)", "excluded.$1");
            String table = null;
            Matcher im = Pattern.compile("(?is)^\\s*(?:INSERT|REPLACE)\\s+(?:OR\\s+\\w+\\s+)?(?:IGNORE\\s+)?INTO\\s+(`?[\\w]+`?)").matcher(head);
            if (im.find()) {
                table = stripQuotes(im.group(1));
            }
            String pk = table == null ? null : primaryKeys.get(table.toLowerCase(Locale.ROOT));
            if (pk == null) {
                throw new IllegalStateException("无法为 ON DUPLICATE KEY UPDATE 推断表主键: table=" + table + " sql=" + sql);
            }
            out = head + " ON CONFLICT (" + pk + ") DO UPDATE SET " + updates;
        }

        // INSERT IGNORE INTO → INSERT OR IGNORE INTO
        out = out.replaceAll("(?is)^\\s*INSERT\\s+IGNORE\\s+INTO", "INSERT OR IGNORE INTO");

        // INSERT ... VALUE (...) → VALUES (...)（MySQL 同义词，SQLite 只认 VALUES）
        if (out.toUpperCase(Locale.ROOT).startsWith("INSERT")) {
            out = out.replaceAll("(?i)\\bVALUE\\s*\\(", "VALUES (");
        }

        // JSON 路径操作
        out = rewriteJsonOps(out);

        // JSON_UNQUOTE(JSON_EXTRACT(a, b)) → json_extract(a, b)
        out = out.replaceAll("(?is)JSON_UNQUOTE\\s*\\(\\s*JSON_EXTRACT\\s*\\(([^()]*)\\)\\s*\\)", "json_extract($1)");
        out = out.replaceAll("(?is)\\bJSON_EXTRACT\\s*\\(", "json_extract(");

        // 时间函数
        out = out.replaceAll("(?is)DATE\\s*\\(\\s*FROM_UNIXTIME\\s*\\(([^()]+)\\)\\s*\\)",
                "date($1, 'unixepoch', '+8 hours')");
        out = out.replaceAll("(?is)FROM_UNIXTIME\\s*\\(([^()]+)\\)",
                "datetime($1, 'unixepoch', '+8 hours')");

        return out;
    }

    /**
     * {@code col -> '$.a.b'} / {@code col ->> '$.a.b'} → json_extract(col, '$.a.b')。
     * {@code col -> ?}（路径为绑定参数）：在 SELECT 列表中 → json_extract(col, ?)；
     * 在 WHERE 中作为独立条件项（MySQL 里 JSON 非 NULL 即为真）→ json_extract(col, ?) IS NOT NULL。
     */
    private String rewriteJsonOps(String sql) {
        Matcher m = Pattern.compile("(`?\\w+`?)\\s*->>?\\s*('(?:[^']*)'|\\?)").matcher(sql);
        int whereIdx = topLevelWhereIndex(sql);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (m.find()) {
            sb.append(sql, last, m.start());
            String col = m.group(1);
            String arg = m.group(2);
            boolean isParam = "?".equals(arg);
            if (isParam && whereIdx >= 0 && m.start() > whereIdx) {
                String tail = sql.substring(m.end()).trim().toUpperCase(Locale.ROOT);
                if (isConditionTerm(tail)) {
                    sb.append("json_extract(").append(col).append(", ?) IS NOT NULL");
                } else {
                    sb.append("json_extract(").append(col).append(", ?)");
                }
            } else {
                sb.append("json_extract(").append(col).append(", ").append(arg).append(")");
            }
            last = m.end();
        }
        sb.append(sql.substring(last));
        return sb.toString();
    }

    private static boolean isConditionTerm(String upperTail) {
        if (upperTail.isEmpty()) {
            return true;
        }
        return upperTail.startsWith("LIMIT") || upperTail.startsWith("ORDER ") || upperTail.startsWith("GROUP ")
                || upperTail.startsWith("HAVING") || upperTail.startsWith(")");
    }

    private static int topLevelWhereIndex(String sql) {
        String up = sql.toUpperCase(Locale.ROOT);
        int idx = 0;
        while (true) {
            int i = up.indexOf("WHERE", idx);
            if (i < 0) {
                return -1;
            }
            boolean beforeOk = i == 0 || !Character.isLetterOrDigit(up.charAt(i - 1)) && up.charAt(i - 1) != '_';
            boolean afterOk = i + 5 >= up.length() || !Character.isLetterOrDigit(up.charAt(i + 5)) && up.charAt(i + 5) != '_';
            if (beforeOk && afterOk) {
                return i;
            }
            idx = i + 5;
        }
    }

    // ------------------------------------------------------------------ 工具

    /** 按分号拆分脚本；正确处理单引号/双引号/反引号字符串（含反斜杠转义与双写引号）。 */
    static List<String> splitStatements(String script) {
        List<String> out = new ArrayList<>();
        if (script == null) {
            return out;
        }
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            if (quote != 0) {
                cur.append(c);
                if (c == '\\' && quote != '`' && i + 1 < script.length()) {
                    // 反斜杠转义（MySQL 默认行为）
                    cur.append(script.charAt(++i));
                } else if (c == quote) {
                    // 双写引号 = 字面量引号
                    if (i + 1 < script.length() && script.charAt(i + 1) == quote) {
                        cur.append(script.charAt(++i));
                    } else {
                        quote = 0;
                    }
                }
            } else if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                cur.append(c);
            } else if (c == ';') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (cur.toString().trim().length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private static String stripTrailingSemicolon(String s) {
        String out = s;
        while (out.endsWith(";")) {
            out = out.substring(0, out.length() - 1).trim();
        }
        return out;
    }

    private static String stripQuotes(String s) {
        if (s == null) {
            return "";
        }
        String r = s.trim();
        if (r.length() >= 2 && ((r.startsWith("`") && r.endsWith("`"))
                || (r.startsWith("\"") && r.endsWith("\""))
                || (r.startsWith("[") && r.endsWith("]")))) {
            r = r.substring(1, r.length() - 1);
        }
        return r;
    }
}
