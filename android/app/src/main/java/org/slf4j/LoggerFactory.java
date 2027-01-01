package org.slf4j;

import com.hypergryph.arknights.compat.PlatformLog;

public class LoggerFactory {

    public static Logger getLogger(Class<?> clazz) {
        return new ShimLogger(clazz == null ? "arknights" : clazz.getSimpleName());
    }

    public static Logger getLogger(String name) {
        return new ShimLogger(name == null ? "arknights" : name);
    }

    private static final class ShimLogger implements Logger {
        private final String name;

        ShimLogger(String name) {
            this.name = name;
        }

        @Override public String getName() { return name; }

        // 与共享代码的日志级别策略一致：trace/debug 仅作占位，避免 sqlite-jdbc 等库逐条 SQL 刷屏
        @Override public boolean isTraceEnabled() { return false; }
        @Override public boolean isDebugEnabled() { return false; }
        @Override public boolean isInfoEnabled() { return true; }
        @Override public boolean isWarnEnabled() { return true; }
        @Override public boolean isErrorEnabled() { return true; }

        @Override public void trace(String message) { PlatformLog.log("TRACE", name, message, null); }
        @Override public void trace(String message, Object... params) { PlatformLog.logVarargs("TRACE", name, message, params); }
        @Override public void trace(String message, Throwable t) { PlatformLog.log("TRACE", name, message, t); }

        @Override public void debug(String message) { PlatformLog.log("DEBUG", name, message, null); }
        @Override public void debug(String message, Object... params) { PlatformLog.logVarargs("DEBUG", name, message, params); }
        @Override public void debug(String message, Throwable t) { PlatformLog.log("DEBUG", name, message, t); }

        @Override public void info(String message) { PlatformLog.log("INFO", name, message, null); }
        @Override public void info(String message, Object... params) { PlatformLog.logVarargs("INFO", name, message, params); }
        @Override public void info(String message, Throwable t) { PlatformLog.log("INFO", name, message, t); }

        @Override public void warn(String message) { PlatformLog.log("WARN", name, message, null); }
        @Override public void warn(String message, Object... params) { PlatformLog.logVarargs("WARN", name, message, params); }
        @Override public void warn(String message, Throwable t) { PlatformLog.log("WARN", name, message, t); }

        @Override public void error(String message) { PlatformLog.log("ERROR", name, message, null); }
        @Override public void error(String message, Object... params) { PlatformLog.logVarargs("ERROR", name, message, params); }
        @Override public void error(String message, Throwable t) { PlatformLog.log("ERROR", name, message, t); }
    }
}
