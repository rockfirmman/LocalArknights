package com.hypergryph.arknights.android

import android.content.Context
import android.content.Intent

/** 服务状态与启停入口（Activity 与 Service 共享）。 */
object ServerController {

    enum class State { IDLE, STARTING, RUNNING, ERROR }

    @Volatile
    var state: State = State.IDLE

    @Volatile
    var statusMessage: String = "未启动"

    @Volatile
    var lastError: String = ""

    @Volatile
    var startedAt: Long = 0L

    @Volatile
    var httpPort: Int = 10029

    @Volatile
    var httpsPort: Int = 36650

    fun start(context: Context) {
        if (state == State.STARTING || state == State.RUNNING) {
            return
        }
        state = State.STARTING
        statusMessage = "正在启动..."
        lastError = ""
        val intent = Intent(context.applicationContext, ServerService::class.java)
            .setAction(ServerService.ACTION_START)
        context.applicationContext.startForegroundService(intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context.applicationContext, ServerService::class.java)
            .setAction(ServerService.ACTION_STOP)
        context.applicationContext.startService(intent)
    }
}
