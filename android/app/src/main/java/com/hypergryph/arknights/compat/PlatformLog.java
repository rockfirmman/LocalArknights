package com.hypergryph.arknights.compat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;

/**
 * 平台日志落点：桌面/验证环境默认打到 stdout，Android 端由 Application 注入 logcat + 内存环形缓冲。
 */
public final class PlatformLog {

    public interface Sink {
        void log(String level, String tag, String message, Throwable t);
    }

    private static volatile Sink sink = defaultSink();

    private PlatformLog() {
    }

    private static Sink defaultSink() {
        return (level, tag, msg, t) -> {
            String line = "[" + level + "][" + tag + "] " + msg;
            synchronized (System.out) {
                System.out.println(line);
                if (t != null) {
                    t.printStackTrace(System.out);
                }
            }
        };
    }

    public static void setSink(Sink s) {
        if (s != null) {
            sink = s;
        }
    }

    public static void log(String level, String tag, String message, Throwable t) {
        Sink s = sink;
        try {
            s.log(level, tag, message, t);
        } catch (Throwable ignore) {
            // 日志自身失败不影响业务
        }
    }

    /** 极简 {} 占位符格式化（对齐 log4j/slf4j 的 {} 语义；无占位符或参数不足时原样追加）。 */
    public static String format(String pattern, Object... args) {
        if (pattern == null) {
            return "null";
        }
        if (args == null || args.length == 0) {
            return pattern;
        }
        StringBuilder sb = new StringBuilder(pattern.length() + 64);
        int argIdx = 0;
        int i = 0;
        while (i < pattern.length() && argIdx < args.length) {
            int p = pattern.indexOf("{}", i);
            if (p < 0) {
                break;
            }
            sb.append(pattern, i, p);
            sb.append(stringify(args[argIdx++]));
            i = p + 2;
        }
        sb.append(pattern, i, pattern.length());
        return sb.toString();
    }

    private static String stringify(Object o) {
        if (o == null) {
            return "null";
        }
        try {
            if (o instanceof Object[]) {
                return Arrays.deepToString((Object[]) o);
            }
            if (o instanceof int[]) return Arrays.toString((int[]) o);
            if (o instanceof long[]) return Arrays.toString((long[]) o);
            if (o instanceof byte[]) return Arrays.toString((byte[]) o);
            if (o instanceof char[]) return Arrays.toString((char[]) o);
            if (o instanceof boolean[]) return Arrays.toString((boolean[]) o);
            if (o instanceof double[]) return Arrays.toString((double[]) o);
            if (o instanceof float[]) return Arrays.toString((float[]) o);
            if (o instanceof short[]) return Arrays.toString((short[]) o);
            return String.valueOf(o);
        } catch (Throwable t) {
            return "<toString failed: " + t + ">";
        }
    }

    /** 取 Throwable 的堆栈文本（用于 UI/日志缓冲展示）。 */
    public static String stackTrace(Throwable t) {
        if (t == null) {
            return "";
        }
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    static int countPlaceholders(String pattern) {
        if (pattern == null) {
            return 0;
        }
        int count = 0;
        int i = 0;
        while (true) {
            int p = pattern.indexOf("{}", i);
            if (p < 0) break;
            count++;
            i = p + 2;
        }
        return count;
    }

    /** log4j/slf4j 风格的 varargs 处理：占位符不足且末尾是 Throwable 时把末尾当异常。 */
    public static void logVarargs(String level, String tag, String pattern, Object[] args) {
        if (args == null || args.length == 0) {
            log(level, tag, pattern == null ? "null" : pattern, null);
            return;
        }
        Throwable t = null;
        Object[] use = args;
        if (args[args.length - 1] instanceof Throwable && countPlaceholders(pattern) < args.length) {
            t = (Throwable) args[args.length - 1];
            use = Arrays.copyOf(args, args.length - 1);
        }
        log(level, tag, format(pattern, use), t);
    }
}
