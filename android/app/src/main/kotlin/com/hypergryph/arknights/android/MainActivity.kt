package com.hypergryph.arknights.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 主界面（纯代码构建 UI，不依赖 AndroidX/Material）：
 * 状态卡片 + 启停按钮 + 连接地址 + 运行日志尾部。
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var detailView: TextView
    private lateinit var hintView: TextView
    private lateinit var logView: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var gmBtn: Button
    private lateinit var scrollView: ScrollView

    private val handler = Handler(Looper.getMainLooper())
    private var lastLogCount = -1
    private var logTextCache = ""

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        refresh()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun buildUi(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        scrollView = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }

        root.addView(TextView(this).apply {
            text = "明日方舟本地服务端"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#1B1F24"))
        })
        root.addView(TextView(this).apply {
            text = "Android 服务端版 · 复用桌面端全部业务逻辑 · SQLite 本地存档"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#6B7280"))
            setPadding(0, dp(2), 0, dp(12))
        })

        statusView = TextView(this).apply {
            text = "未启动"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        }
        root.addView(statusView)

        detailView = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#374151"))
            setLineSpacing(0f, 1.25f)
        }
        root.addView(detailView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(4))
            weightSum = 3f
        }
        startBtn = makeButton("启动") { onStartClicked() }
        stopBtn = makeButton("停止") { ServerController.stop(this) }
        gmBtn = makeButton("GM 后台") { openGm() }
        btnRow.addView(startBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        btnRow.addView(stopBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        btnRow.addView(gmBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(btnRow)

        hintView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#6B7280"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.parseColor("#F3F4F6"))
            setLineSpacing(0f, 1.3f)
            text = "说明：\n" +
                    "1. 首次启动需解压约 317MB 游戏数据并加载数据表（常驻内存约 310MB），耗时数十秒，请勿锁屏或切走。\n" +
                    "2. 客户端（另一台设备或模拟器）需把官方域名重定向到本机地址 http://<本机IP>:10029（参见桌面端 mumu-redirect 方案；同一台手机需要可信任本地 CA 的改包客户端）。\n" +
                    "3. GM 后台：http://<本机IP>:10029/gm ，管理员密钥显示在运行状态里（首次启动自动生成，保存在 config.json 的 server.GMKey）。\n" +
                    "4. 账号存档位于应用私有目录 arknights/arknights.db（SQLite），不依赖 MySQL。"
        }
        root.addView(hintView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        root.addView(TextView(this).apply {
            text = "运行日志（最近）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
            setTextColor(Color.parseColor("#1B1F24"))
        })
        logView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#111827"))
            setBackgroundColor(Color.parseColor("#F9FAFB"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.1f)
            minHeight = dp(240)
            gravity = Gravity.TOP
        }
        root.addView(logView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)))

        return scrollView
    }

    private fun makeButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun readGmKey(): String {
        return try {
            val f = java.io.File(filesDir, "arknights/config.json")
            if (!f.isFile) {
                ""
            } else {
                com.alibaba.fastjson.JSON.parseObject(f.readText(Charsets.UTF_8))
                    ?.getJSONObject("server")?.getString("GMKey") ?: ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun onStartClicked() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        ServerController.start(this)
        refresh()
    }

    private fun openGm() {
        val ip = NetUtils.lanIpv4() ?: "127.0.0.1"
        val url = "http://$ip:${ServerController.httpPort}/gm"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:${ServerController.httpPort}/gm")))
            } catch (_: Throwable) {
            }
        }
    }

    private fun refresh() {
        val state = ServerController.state
        val ip = NetUtils.lanIpv4() ?: "未检测到局域网 IP"
        val rt = Runtime.getRuntime()
        val maxMb = rt.maxMemory() / 1024 / 1024
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024
        when (state) {
            ServerController.State.IDLE -> {
                statusView.text = "未启动"
                statusView.setTextColor(Color.parseColor("#374151"))
            }
            ServerController.State.STARTING -> {
                statusView.text = "启动中… ${ServerController.statusMessage}"
                statusView.setTextColor(Color.parseColor("#B45309"))
            }
            ServerController.State.RUNNING -> {
                statusView.text = "运行中"
                statusView.setTextColor(Color.parseColor("#047857"))
            }
            ServerController.State.ERROR -> {
                statusView.text = "启动失败"
                statusView.setTextColor(Color.parseColor("#B91C1C"))
            }
        }
        val sb = StringBuilder()
        sb.append("本机地址：").append(ip).append("\n")
        sb.append("HTTP 端口：").append(ServerController.httpPort)
            .append("　HTTPS 端口：").append(ServerController.httpsPort)
            .append("　卫戍端口：6001 / 6101\n")
        if (state == ServerController.State.RUNNING) {
            sb.append("游戏 API：http://").append(ip).append(":").append(ServerController.httpPort)
                .append("　GM：http://").append(ip).append(":").append(ServerController.httpPort).append("/gm\n")
            val gmKey = readGmKey()
            if (gmKey.isNotEmpty()) {
                sb.append("GM 密钥（config.json 的 server.GMKey）：").append(gmKey).append("\n")
            }
        }
        sb.append("内存：已用 ").append(usedMb).append("MB / 堆上限 ").append(maxMb).append("MB")
        if (state == ServerController.State.ERROR && ServerController.lastError.isNotEmpty()) {
            sb.append("\n错误：").append(ServerController.lastError)
        }
        detailView.text = sb.toString()

        startBtn.isEnabled = state == ServerController.State.IDLE || state == ServerController.State.ERROR
        stopBtn.isEnabled = state == ServerController.State.RUNNING || state == ServerController.State.STARTING
        gmBtn.isEnabled = state == ServerController.State.RUNNING

        val lines = LogBuffer.snapshot()
        if (lines.size != lastLogCount || lines.isEmpty()) {
            lastLogCount = lines.size
            val tail = if (lines.size > 400) lines.subList(lines.size - 400, lines.size) else lines
            val newText = tail.joinToString("\n") { LogBuffer.format(it) }
            if (newText != logTextCache) {
                logTextCache = newText
                logView.text = newText.ifEmpty { "（暂无日志）" }
            }
        }
    }
}
