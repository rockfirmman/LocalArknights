package com.hypergryph.arknights.minispring;

import java.util.BitSet;

/**
 * 极简 Cron 解析（6 段：秒 分 时 日 月 周，支持 * ? 数字 列表 , 区间 - 步长 /）。
 * 覆盖共享代码里的 "0 0 4 * * ?" 等 Spring @Scheduled(cron) 用法。
 */
public final class CronExpression {
    private final BitSet seconds = new BitSet(60);
    private final BitSet minutes = new BitSet(60);
    private final BitSet hours = new BitSet(24);
    private final BitSet daysOfMonth = new BitSet(32);
    private final BitSet months = new BitSet(13);
    private final BitSet daysOfWeek = new BitSet(8);
    private final boolean domWildcard;
    private final boolean dowWildcard;

    public CronExpression(String expr) {
        String[] f = expr.trim().split("\\s+");
        if (f.length != 6) {
            throw new IllegalArgumentException("cron 需要 6 段: " + expr);
        }
        parseField(f[0], seconds, 0, 59, 1);
        parseField(f[1], minutes, 0, 59, 1);
        parseField(f[2], hours, 0, 23, 1);
        parseField(f[3], daysOfMonth, 1, 31, 1);
        parseField(f[4], months, 1, 12, 1);
        parseField(f[5], daysOfWeek, 1, 7, 1);
        domWildcard = isWildcard(f[3]);
        dowWildcard = isWildcard(f[5]);
    }

    private static boolean isWildcard(String f) {
        return "*".equals(f) || "?".equals(f);
    }

    private static void parseField(String field, BitSet set, int min, int max, int offset) {
        for (String part : field.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int step = 1;
            String range = p;
            int slash = p.indexOf('/');
            if (slash >= 0) {
                range = p.substring(0, slash);
                step = Integer.parseInt(p.substring(slash + 1));
            }
            int from;
            int to;
            if ("*".equals(range) || "?".equals(range)) {
                from = min;
                to = max;
            } else if (range.contains("-")) {
                String[] ab = range.split("-");
                from = Integer.parseInt(ab[0]);
                to = Integer.parseInt(ab[1]);
            } else {
                from = Integer.parseInt(range);
                to = slash >= 0 ? max : from;
            }
            for (int v = from; v <= to; v += Math.max(1, step)) {
                set.set(v);
            }
        }
        // 周日 7 视为 0（统一按 1=周日, 7=周六 的 Quartz 编号由调用方转换）
    }

    /** 下一个触发时间（毫秒）。 */
    public long next(long fromMillis) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(fromMillis);
        c.set(java.util.Calendar.MILLISECOND, 0);
        c.add(java.util.Calendar.SECOND, 1);
        long limit = fromMillis + 366L * 24 * 3600 * 1000;
        while (c.getTimeInMillis() < limit) {
            int month = c.get(java.util.Calendar.MONTH) + 1;
            if (!months.get(month) || !dayMatches(c)) {
                c.add(java.util.Calendar.DAY_OF_MONTH, 1);
                c.set(java.util.Calendar.HOUR_OF_DAY, 0);
                c.set(java.util.Calendar.MINUTE, 0);
                c.set(java.util.Calendar.SECOND, 0);
                continue;
            }
            int hour = c.get(java.util.Calendar.HOUR_OF_DAY);
            if (!hours.get(hour)) {
                c.add(java.util.Calendar.HOUR_OF_DAY, 1);
                c.set(java.util.Calendar.MINUTE, 0);
                c.set(java.util.Calendar.SECOND, 0);
                continue;
            }
            int minute = c.get(java.util.Calendar.MINUTE);
            if (!minutes.get(minute)) {
                c.add(java.util.Calendar.MINUTE, 1);
                c.set(java.util.Calendar.SECOND, 0);
                continue;
            }
            int second = c.get(java.util.Calendar.SECOND);
            if (!seconds.get(second)) {
                c.add(java.util.Calendar.SECOND, 1);
                continue;
            }
            return c.getTimeInMillis();
        }
        throw new IllegalStateException("cron 在一年内无匹配时间");
    }

    private boolean dayMatches(java.util.Calendar c) {
        boolean dom = daysOfMonth.get(c.get(java.util.Calendar.DAY_OF_MONTH));
        // Quartz: 1=周日 ... 7=周六；Calendar.DAY_OF_WEEK: 1=周日 ... 7=周六，一致
        boolean dow = daysOfWeek.get(c.get(java.util.Calendar.DAY_OF_WEEK));
        if (domWildcard && dowWildcard) {
            return true;
        }
        if (domWildcard) {
            return dow;
        }
        if (dowWildcard) {
            return dom;
        }
        return dom || dow;
    }
}
