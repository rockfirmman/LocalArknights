package org.apache.logging.log4j;

import com.hypergryph.arknights.compat.PlatformLog;

/** log4j2 LogManager 的 Android 兼容实现：统一落到 {@link PlatformLog}（logcat + 内存缓冲 / stdout）。 */
public class LogManager {

    public static Logger getLogger() {
        return new ShimLogger("arknights");
    }

    public static Logger getLogger(Class<?> clazz) {
        return new ShimLogger(clazz == null ? "arknights" : clazz.getSimpleName());
    }

    public static Logger getLogger(String name) {
        return new ShimLogger(name == null ? "arknights" : name);
    }

    public static Logger getLogger(String name, Class<?> messageFactory) {
        return getLogger(name);
    }

    private static final class ShimLogger implements Logger {
        private final String name;

        ShimLogger(String name) {
            this.name = name;
        }

        private static String str(Object message) {
            if (message instanceof CharSequence) {
                return message.toString();
            }
            try {
                return String.valueOf(message);
            } catch (Throwable t) {
                return "<unprintable " + message.getClass().getName() + ">";
            }
        }

        @Override public String getName() { return name; }

        @Override public void trace(String message) { PlatformLog.log("TRACE", name, message, null); }
        @Override public void trace(String message, Object... params) { PlatformLog.logVarargs("TRACE", name, message, params); }
        @Override public void trace(String message, Throwable t) { PlatformLog.log("TRACE", name, message, t); }
        @Override public void trace(Object message) { PlatformLog.log("TRACE", name, str(message), null); }
        @Override public void trace(Object message, Throwable t) { PlatformLog.log("TRACE", name, str(message), t); }

        @Override public void debug(String message) { PlatformLog.log("DEBUG", name, message, null); }
        @Override public void debug(String message, Object... params) { PlatformLog.logVarargs("DEBUG", name, message, params); }
        @Override public void debug(String message, Throwable t) { PlatformLog.log("DEBUG", name, message, t); }
        @Override public void debug(Object message) { PlatformLog.log("DEBUG", name, str(message), null); }
        @Override public void debug(Object message, Throwable t) { PlatformLog.log("DEBUG", name, str(message), t); }

        @Override public void info(String message) { PlatformLog.log("INFO", name, message, null); }
        @Override public void info(String message, Object... params) { PlatformLog.logVarargs("INFO", name, message, params); }
        @Override public void info(String message, Throwable t) { PlatformLog.log("INFO", name, message, t); }
        @Override public void info(Object message) { PlatformLog.log("INFO", name, str(message), null); }
        @Override public void info(Object message, Throwable t) { PlatformLog.log("INFO", name, str(message), t); }

        @Override public void warn(String message) { PlatformLog.log("WARN", name, message, null); }
        @Override public void warn(String message, Object... params) { PlatformLog.logVarargs("WARN", name, message, params); }
        @Override public void warn(String message, Throwable t) { PlatformLog.log("WARN", name, message, t); }
        @Override public void warn(Object message) { PlatformLog.log("WARN", name, str(message), null); }
        @Override public void warn(Object message, Throwable t) { PlatformLog.log("WARN", name, str(message), t); }

        @Override public void error(String message) { PlatformLog.log("ERROR", name, message, null); }
        @Override public void error(String message, Object... params) { PlatformLog.logVarargs("ERROR", name, message, params); }
        @Override public void error(String message, Throwable t) { PlatformLog.log("ERROR", name, message, t); }
        @Override public void error(Object message) { PlatformLog.log("ERROR", name, str(message), null); }
        @Override public void error(Object message, Throwable t) { PlatformLog.log("ERROR", name, str(message), t); }
    }
}
