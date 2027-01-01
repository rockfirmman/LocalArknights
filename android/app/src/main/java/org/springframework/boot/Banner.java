package org.springframework.boot;

public interface Banner {
    enum Mode {
        OFF, CONSOLE, LOG
    }

    void printBanner(org.springframework.core.env.Environment environment, Class<?> sourceClass, java.io.PrintStream out);
}
