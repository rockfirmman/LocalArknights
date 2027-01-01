package com.hypergryph.arknights.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.alibaba.fastjson.JSONObject
import com.hypergryph.arknights.compat.PlatformLog
import com.hypergryph.arknights.server.ServerBootstrap
import java.io.File

/**
 * 前台服务：承载整个服务端进程（HTTP/卫戍端口 + SQLite + 数据表常驻内存）。
 * 通过常驻通知保活，用户点“停止”或系统回收时优雅关闭 Netty / 数据库。
 */
class ServerService : Service() {

    companion object {
        const val ACTION_START = "com.hypergryph.arknights.android.action.START"
        const val ACTION_STOP = "com.hypergryph.arknights.android.action.STOP"
        private const val CHANNEL_ID = "arknights_server"
        private const val NOTIFICATION_ID = 1001
    }

    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "服务端运行状态", NotificationManager.IMPORTANCE_LOW)
        channel.description = "常驻通知：保持本地服务端在后台运行并提供状态入口"
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServerAndSelf()
                return START_NOT_STICKY
            }
            else -> {
                if (worker?.isAlive == true) {
                    updateNotification(ServerController.statusMessage)
                    return START_STICKY
                }
                stopping = false
                startForegroundCompat(buildNotification("正在启动服务端..."))
                worker = Thread({ runServer() }, "arknights-boot").also { it.start() }
            }
        }
        return START_STICKY
    }

    private fun runServer() {
        try {
            val platform = AndroidServerPlatform(this) { msg ->
                ServerController.statusMessage = msg
                updateNotification(msg)
            }
            ServerBootstrap.start(platform)
            if (stopping) {
                ServerBootstrap.stopRunning()
                return
            }
            val work = platform.workDir()
            try {
                val cfg = JSONObject.parseObject(File(work, "config.json").readText(Charsets.UTF_8))
                val srv = cfg.getJSONObject("server")
                if (srv != null) {
                    ServerController.httpPort = srv.getIntValue("http")
                    ServerController.httpsPort = srv.getIntValue("https")
                }
            } catch (_: Throwable) {
            }
            ServerController.startedAt = System.currentTimeMillis()
            ServerController.statusMessage = "运行中"
            ServerController.state = ServerController.State.RUNNING
            acquireLocks()
            val ip = platform.detectedLanIp() ?: "127.0.0.1"
            updateNotification("运行中 · http://$ip:${ServerController.httpPort}")
        } catch (t: Throwable) {
            ServerController.state = ServerController.State.ERROR
            ServerController.lastError = t.message ?: t.javaClass.simpleName
            ServerController.statusMessage = "启动失败：${ServerController.lastError}"
            PlatformLog.log("ERROR", "ServerService", "服务端启动失败", t)
            updateNotification("服务端启动失败，点击查看日志")
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun stopServerAndSelf() {
        stopping = true
        if (ServerController.state != ServerController.State.ERROR) {
            ServerController.statusMessage = "正在停止..."
            updateNotification("正在停止...")
        }
        Thread({
            try {
                worker?.join(15000)
            } catch (_: InterruptedException) {
            }
            ServerBootstrap.stopRunning()
            releaseLocks()
            if (ServerController.state != ServerController.State.ERROR) {
                ServerController.state = ServerController.State.IDLE
                ServerController.statusMessage = "已停止"
                ServerController.startedAt = 0L
            }
            stopForegroundCompat()
            stopSelf()
        }, "arknights-stop").start()
    }

    override fun onDestroy() {
        stopping = true
        val w = worker
        if (w == null || !w.isAlive) {
            ServerBootstrap.stopRunning()
        }
        releaseLocks()
        if (ServerController.state != ServerController.State.ERROR) {
            ServerController.state = ServerController.State.IDLE
            if (ServerController.statusMessage != "已停止") {
                ServerController.statusMessage = "已停止"
            }
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------ 锁

    private fun acquireLocks() {
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                @Suppress("DEPRECATION")
                wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "arknights-server:wifi")
            }
            wifiLock?.let { if (!it.isHeld) it.acquire() }
            if (wakeLock == null) {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "arknights-server:cpu")
                wakeLock?.setReferenceCounted(false)
            }
            wakeLock?.let { if (!it.isHeld) it.acquire() }
        } catch (t: Throwable) {
            PlatformLog.log("WARN", "ServerService", "获取 WakeLock/WifiLock 失败: ${t.message}", null)
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ 通知

    private fun buildNotification(text: String): Notification {
        val contentPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause), "停止", stopPi
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("明日方舟本地服务端")
            .setContentText(text)
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(stopAction)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (_: Throwable) {
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
    }
}
