package net.minecrell.terminalconsole;

/**
 * JLine 终端控制台在 Android 上不可用（没有 stdin 终端），共享源码的 console 类继续编译，
 * start() 为空实现；控制台指令可通过 GM Web（/gm）或 ServerBootstrap 的日志查看。
 */
public abstract class SimpleTerminalConsole {
    protected abstract boolean isRunning();

    protected abstract void runCommand(String command);

    protected abstract void shutdown();

    public final void start() {
        // no-op on Android：不启动交互式终端线程
    }
}
