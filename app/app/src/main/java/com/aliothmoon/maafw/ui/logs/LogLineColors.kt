package com.aliothmoon.maafw.ui.logs

import androidx.compose.ui.graphics.Color

enum class LogLineLevel {
    NORMAL,
    WARNING,
    ERROR,
}

/**
 * 日志行的级别分类，查看器在 IO 线程预计算，兼容两种落盘格式：
 *
 * - app.log（`AppLogWriter`）：`[时间] E tag: 正文`——单字母级别。
 *   不照抄 MaaMeow 的 `contains("[ERROR]")`：它的写入器打全词，我们打单字母
 * - ALAS 按天日志：`YYYY-MM-DD HH:MM:SS.mmm | LEVEL | msg`——全词级别
 *
 * 堆栈续行与 session.log 的 `[host]`/`[proot-out]` 行都取不到级别，跟默认色
 */
fun classifyLogLineLevel(line: String): LogLineLevel {
    appLogLevel(line)?.let { return it }
    return when {
        line.contains(ALAS_ERROR_MARKER) -> LogLineLevel.ERROR
        line.contains(ALAS_WARNING_MARKER) -> LogLineLevel.WARNING
        else -> LogLineLevel.NORMAL
    }
}

internal fun logLineColor(level: LogLineLevel, error: Color, warning: Color): Color = when (level) {
    LogLineLevel.ERROR -> error
    LogLineLevel.WARNING -> warning
    LogLineLevel.NORMAL -> Color.Unspecified
}

internal fun logLineColor(line: String, error: Color, warning: Color): Color =
    logLineColor(classifyLogLineLevel(line), error, warning)

private fun appLogLevel(line: String): LogLineLevel? {
    val marker = line.indexOf(APP_LEVEL_MARKER)
    if (marker < 0 || line.length <= marker + APP_LEVEL_MARKER.length + 1) return null
    if (line[marker + APP_LEVEL_MARKER.length + 1] != ' ') return null
    return when (line[marker + APP_LEVEL_MARKER.length]) {
        'E', 'A' -> LogLineLevel.ERROR
        'W' -> LogLineLevel.WARNING
        else -> null
    }
}

private const val APP_LEVEL_MARKER = "] "
private const val ALAS_ERROR_MARKER = "| ERROR |"
private const val ALAS_WARNING_MARKER = "| WARNING |"
