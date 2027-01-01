package com.hypergryph.arknights.android

import android.app.Application
import android.util.Log
import com.hypergryph.arknights.compat.PlatformLog
import org.springframework.core.io.ClassPathResource
import java.io.File
import java.io.IOException
import java.util.Date

class ArknightsAndroidApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // 未捕获异常落盘，便于 OOM 等问题事后排查
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                File(filesDir, "last_crash.txt").writeText("${Date()}\n${PlatformLog.stackTrace(e)}")
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }

        // 共享代码的 log4j / slf4j 统一落到 logcat + 内存环形缓冲
        PlatformLog.setSink { level, tag, message, throwable ->
            val t = if (tag.length > 22) tag.substring(0, 22) else tag
            when (level) {
                "ERROR" -> Log.e(t, message, throwable)
                "WARN" -> Log.w(t, message, throwable)
                "DEBUG" -> Log.d(t, message, throwable)
                "TRACE" -> Log.v(t, message, throwable)
                else -> Log.i(t, message, throwable)
            }
            val text = if (throwable != null) message + "\n" + PlatformLog.stackTrace(throwable) else message
            LogBuffer.add(level, tag, text)
        }

        // ClassPathResource：gm/index.html 等共享资源打在 APK assets 里
        ClassPathResource.setOpener { path ->
            try {
                assets.open(path)
            } catch (e: IOException) {
                null
            }
        }
    }
}
