package com.hypergryph.arknights.server;

import com.hypergryph.arknights.compat.sql.SqliteBackend;

import java.io.File;
import java.util.List;

/**
 * 平台适配层：Android 端（Service/Application）与 JVM 验证端各自实现，
 * ServerBootstrap 只依赖该接口，不感知 Android API。
 */
public interface ServerPlatform {

    /** 运行时工作目录（config.json、data/ 所在目录）；启动时会设置为 user.dir（共享代码全部基于它定位文件）。 */
    File workDir();

    /** 启动前准备：Android 端首次运行解压 data.zip、复制默认 config.json；JVM 验证端无需操作。 */
    void prepare() throws Exception;

    /** 打开 SQLite 后端。 */
    SqliteBackend openSqlite(String dbPath) throws Exception;

    /** 组件类名列表（@RestController / @Component / @Configuration 等）。 */
    List<String> componentClassNames() throws Exception;

    /** 检测到的局域网 IPv4（用于同步 config.json 的 server.ip / server.url）；返回 null 表示不改。 */
    default String detectedLanIp() {
        return null;
    }

    /** 启动阶段状态回调（供 UI 展示）。 */
    default void onStatus(String message) {
    }
}
