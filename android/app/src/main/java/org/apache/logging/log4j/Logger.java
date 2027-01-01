package org.apache.logging.log4j;

/**
 * log4j2 Logger 的 Android 兼容子集：共享源码用到 info/warn/error/debug/trace 的
 * (String) / (String, Object...) / (String, Throwable) 以及 log4j2 特有的 (Object) / (Object, Throwable) 重载。
 */
public interface Logger {
    void trace(String message);

    void trace(String message, Object... params);

    void trace(String message, Throwable t);

    void trace(Object message);

    void trace(Object message, Throwable t);

    void debug(String message);

    void debug(String message, Object... params);

    void debug(String message, Throwable t);

    void debug(Object message);

    void debug(Object message, Throwable t);

    void info(String message);

    void info(String message, Object... params);

    void info(String message, Throwable t);

    void info(Object message);

    void info(Object message, Throwable t);

    void warn(String message);

    void warn(String message, Object... params);

    void warn(String message, Throwable t);

    void warn(Object message);

    void warn(Object message, Throwable t);

    void error(String message);

    void error(String message, Object... params);

    void error(String message, Throwable t);

    void error(Object message);

    void error(Object message, Throwable t);

    String getName();
}
