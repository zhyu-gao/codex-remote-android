package com.codex.remote.ui

import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val DRIVER_NAMES = mapOf(
    "codex" to "ChatGPT / API",
    "workbuddy" to "WorkBuddy",
    "antigravity" to "Antigravity",
)

fun effortLabel(e: String): String = mapOf(
    "none" to "None", "minimal" to "Minimal", "low" to "Low", "medium" to "Medium",
    "high" to "High", "xhigh" to "Extra High", "max" to "Max", "ultra" to "Ultra",
)[e] ?: (e.ifEmpty { "默认" })

fun fmtTokens(n: Long): String = when {
    n >= 100_000_000 -> String.format(Locale.CHINA, "%.2f亿", n / 100_000_000.0)
    n >= 1_000_000 -> String.format(Locale.CHINA, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(Locale.CHINA, "%.1fK", n / 1_000.0)
    else -> n.toString()
}

fun fmtDuration(ms: Long?): String {
    if (ms == null || ms < 0) return "—"
    return when {
        ms < 1000 -> "${ms}ms"
        ms < 60_000 -> String.format(Locale.CHINA, "%.1fs", ms / 1000.0)
        else -> "${ms / 60_000}m${(ms % 60_000) / 1000}s"
    }
}

fun fmtDateTime(ts: Long?): String {
    if (ts == null || ts <= 0L) return ""
    val now = System.currentTimeMillis()
    val diff = now - ts
    if (diff in 0 until 60_000L) return "刚刚"
    if (diff in 60_000L until 3_600_000L) return "${diff / 60_000L} 分钟前"
    val date = Date(ts)
    val calNow = java.util.Calendar.getInstance()
    val calD = java.util.Calendar.getInstance().apply { time = date }
    val sameDay = calNow.get(java.util.Calendar.YEAR) == calD.get(java.util.Calendar.YEAR) &&
        calNow.get(java.util.Calendar.DAY_OF_YEAR) == calD.get(java.util.Calendar.DAY_OF_YEAR)
    calNow.add(java.util.Calendar.DAY_OF_YEAR, -1)
    val isYesterday = calNow.get(java.util.Calendar.YEAR) == calD.get(java.util.Calendar.YEAR) &&
        calNow.get(java.util.Calendar.DAY_OF_YEAR) == calD.get(java.util.Calendar.DAY_OF_YEAR)
    val hm = SimpleDateFormat("HH:mm", Locale.CHINA).format(date)
    return when {
        sameDay -> "今天 $hm"
        isYesterday -> "昨天 $hm"
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(date)
    }
}

fun fmtElapsed(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val m = s / 60L
    val r = s % 60L
    return if (m > 0) String.format(Locale.CHINA, "%d:%02d", m, r) else "${r}s"
}

fun fmtLogTime(ts: Long?): String {
    if (ts == null || ts <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(ts))
}

fun fmtCount(n: Long): String = NumberFormat.getNumberInstance(Locale.CHINA).format(n)

fun sameCalendarDay(a: Long, b: Long): Boolean {
    if (a <= 0L || b <= 0L) return true
    val ca = java.util.Calendar.getInstance().apply { timeInMillis = a }
    val cb = java.util.Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR) &&
        ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR)
}

fun fmtDayLabel(ts: Long): String {
    if (ts <= 0L) return ""
    val now = java.util.Calendar.getInstance()
    val d = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    val sameYear = now.get(java.util.Calendar.YEAR) == d.get(java.util.Calendar.YEAR)
    if (sameYear && now.get(java.util.Calendar.DAY_OF_YEAR) == d.get(java.util.Calendar.DAY_OF_YEAR)) return "今天"
    now.add(java.util.Calendar.DAY_OF_YEAR, -1)
    if (now.get(java.util.Calendar.YEAR) == d.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == d.get(java.util.Calendar.DAY_OF_YEAR)
    ) return "昨天"
    return SimpleDateFormat(if (sameYear) "M月d日" else "yyyy年M月d日", Locale.CHINA).format(Date(ts))
}

fun fmtShortTime(ts: Long): String {
    if (ts <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))
}

fun sessionTimeGroup(ts: Long?, isRunning: Boolean): String {
    if (isRunning) return "进行中"
    if (ts == null || ts <= 0L) return "更早"
    val now = java.util.Calendar.getInstance()
    val d = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    if (now.get(java.util.Calendar.YEAR) == d.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == d.get(java.util.Calendar.DAY_OF_YEAR)
    ) return "今天"
    now.add(java.util.Calendar.DAY_OF_YEAR, -1)
    if (now.get(java.util.Calendar.YEAR) == d.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == d.get(java.util.Calendar.DAY_OF_YEAR)
    ) return "昨天"
    return "更早"
}

fun fmtByteSize(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L)
    return when {
        b >= 1024L * 1024L -> String.format(Locale.CHINA, "%.2f MB", b / (1024.0 * 1024.0))
        b >= 1024L -> String.format(Locale.CHINA, "%.1f KB", b / 1024.0)
        else -> "$b B"
    }
}
