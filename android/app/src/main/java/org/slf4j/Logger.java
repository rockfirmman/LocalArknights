package org.slf4j;

/** slf4j Logger 的 Android 兼容子集（共享源码 4 个文件使用；xerial sqlite-jdbc 等三方库在 JVM 验证时也会用到）。 */
public interface Logger {
    boolean isTraceEnabled();

    boolean isDebugEnabled();

    boolean isInfoEnabled();

    boolean isWarnEnabled();

    boolean isErrorEnabled();

    void trace(String message);

    void trace(String message, Object... params);

    void trace(String message, Throwable t);

    void debug(String message);

    void debug(String message, Object... params);

    void debug(String message, Throwable t);

    void info(String message);

    void info(String message, Object... params);

    void info(String message, Throwable t);

    void warn(String message);

    void warn(String message, Object... params);

    void warn(String message, Throwable t);

    void error(String message);

    void error(String message, Object... params);

    void error(String message, Throwable t);

    String getName();
}
