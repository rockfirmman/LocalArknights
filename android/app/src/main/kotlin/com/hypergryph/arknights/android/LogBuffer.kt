package com.hypergryph.arknights.android

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

data class LogLine(val time: Long, val level: String, val tag: String, val message: String)

/** 内存日志环形缓冲：UI 展示最近若干行（logcat 另有全量输出）。 */
object LogBuffer {
    private const val MAX_LINES = 800
    private val lines = ArrayDeque<LogLine>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(level: String, tag: String, message: String) {
        lines.addLast(LogLine(System.currentTimeMillis(), level, tag, message))
        while (lines.size > MAX_LINES) {
            lines.removeFirst()
        }
    }

    @Synchronized
    fun snapshot(): List<LogLine> = ArrayList(lines)

    @Synchronized
    fun count(): Int = lines.size

    fun format(line: LogLine): String {
        val lvl = when (line.level) {
            "ERROR" -> "E"
            "WARN" -> "W"
            "DEBUG" -> "D"
            "TRACE" -> "V"
            else -> "I"
        }
        return "${fmt.format(Date(line.time))} $lvl/${line.tag}: ${line.message}"
    }
}
