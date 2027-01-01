package com.hypergryph.arknights.server;

import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.compat.sql.SqliteBackend;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.minispring.MiniSpring;
import com.hypergryph.arknights.minispring.NettyHttpServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.File;
import java.io.IOException;

/**
 * Android 端服务端启动器（替代桌面的 Spring Boot 引导）：
 * prepare → 打开 SQLite → ArknightsApplication.jdbcTemplate 接入 SQLite JdbcTemplate →
 * MiniSpring 容器（控制器/Netty 卫戍服/定时任务）→ bootCommon()（复用桌面 main 的全部公共逻辑）→ Netty HTTP 双端口。
 */
public final class ServerBootstrap {

    private static final Logger LOGGER = LogManager.getLogger(ServerBootstrap.class);

    private static ServerBootstrap current;

    private final ServerPlatform platform;
    private final MiniSpring container = new MiniSpring();
    private NettyHttpServer httpServer;
    private SqliteBackend backend;
    private volatile boolean running;
    private volatile String lastError;

    private ServerBootstrap(ServerPlatform platform) {
        this.platform = platform;
    }

    public static synchronized ServerBootstrap start(ServerPlatform platform) throws Exception {
        if (current != null && current.running) {
            return current;
        }
        ServerBootstrap sb = new ServerBootstrap(platform);
        try {
            sb.doStart();
            current = sb;
            return sb;
        } catch (Throwable t) {
            sb.stop();
            throw (t instanceof Exception) ? (Exception) t : new IllegalStateException(t);
        }
    }

    public static synchronized ServerBootstrap getCurrent() {
        return current;
    }

    public static synchronized void stopRunning() {
        ServerBootstrap sb = current;
        current = null;
        if (sb != null) {
            sb.stop();
        }
    }

    public boolean isRunning() {
        return running;
    }

    public String getLastError() {
        return lastError;
    }

    private void doStart() throws Exception {
        // 1) 工作目录与临时目录（共享代码到处用 System.getProperty("user.dir") 定位 data/ 与 config.json）
        File work = platform.workDir();
        if (!work.isDirectory() && !work.mkdirs()) {
            throw new IOException("无法创建工作目录: " + work);
        }
        System.setProperty("user.dir", work.getAbsolutePath());
        File tmp = new File(work, "tmp");
        if (!tmp.isDirectory()) {
            tmp.mkdirs();
        }
        System.setProperty("java.io.tmpdir", tmp.getAbsolutePath());

        platform.onStatus("准备数据文件...");
        platform.prepare();

        // 2) 局域网 IP 同步（config.json 的 server.ip / server.url；server.autoDetectIp=false 可关闭）
        syncLanIp(work);

        // 3) SQLite（bundled，WAL），替换 MySQL
        platform.onStatus("打开本地数据库...");
        String dbPath = new File(work, "arknights.db").getAbsolutePath();
        backend = platform.openSqlite(dbPath);
        ArknightsApplication.jdbcTemplate = new JdbcTemplate(backend);

        // 4) 容器：控制器路由 + @Component（RoomServer/AutoChessBattleServer 会在此绑定 6000/6001/6100/6101）
        platform.onStatus("启动组件与路由...");
        container.start(platform.componentClassNames());

        // 5) 公共启动流程（等价桌面 main 里 SpringApplication.run 之后的全部逻辑）
        platform.onStatus("加载游戏数据表（约 110MB JSON，需要几十秒）...");
        ArknightsApplication.bootCommon();

        // 6) HTTP 双端口（http / https 在桌面端均为明文，Boot 未配置 SSL）
        JSONObject server = ArknightsApplication.serverConfig.getJSONObject("server");
        int httpPort = server.getIntValue("http");
        int httpsPort = server.getIntValue("https");
        platform.onStatus("监听 HTTP 端口...");
        httpServer = new NettyHttpServer(container);
        httpServer.start(httpPort);
        if (httpsPort > 0 && httpsPort != httpPort) {
            httpServer.start(httpsPort);
        }

        running = true;
        LOGGER.info("[boot] 服务端已启动: http={} https={} 数据目录={}", httpPort, httpsPort, work.getAbsolutePath());
    }

    private void syncLanIp(File work) {
        try {
            String ip = platform.detectedLanIp();
            if (ip == null || ip.isEmpty()) {
                return;
            }
            File cfgFile = new File(work, "config.json");
            JSONObject cfg = IOTools.ReadJsonFile(cfgFile.getAbsolutePath());
            JSONObject srv = cfg == null ? null : cfg.getJSONObject("server");
            if (srv == null) {
                return;
            }
            if (srv.containsKey("autoDetectIp") && !srv.getBooleanValue("autoDetectIp")) {
                return;
            }
            String oldIp = srv.getString("ip");
            String oldUrl = srv.getString("url");
            boolean changed = false;
            if (!ip.equals(oldIp)) {
                srv.put("ip", ip);
                changed = true;
            }
            if (oldUrl != null && (oldUrl.startsWith("http://") || oldUrl.startsWith("https://"))) {
                String scheme = oldUrl.startsWith("https://") ? "https://" : "http://";
                String newUrl = scheme + ip;
                if (!newUrl.equals(oldUrl)) {
                    srv.put("url", newUrl);
                    changed = true;
                }
            }
            if (changed) {
                cfg.put("server", srv);
                IOTools.SaveJsonFile(cfgFile.getAbsolutePath(), cfg);
                LOGGER.info("[boot] 已按本机局域网 IP 更新 config.json: server.ip={} server.url={}", ip, srv.getString("url"));
            }
        } catch (Exception e) {
            LOGGER.warn("[boot] 同步局域网 IP 失败（忽略，沿用 config.json）: {}", e.toString());
        }
    }

    public synchronized void stop() {
        running = false;
        try {
            if (httpServer != null) {
                httpServer.close();
                httpServer = null;
            }
        } catch (Throwable ignore) {
        }
        try {
            container.stop();
        } catch (Throwable ignore) {
        }
        try {
            if (backend != null) {
                backend.close();
                backend = null;
            }
        } catch (Throwable ignore) {
        }
    }
}
