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

fun fmtLogTime(ts: Long?): String {
    if (ts == null || ts <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(ts))
}

fun fmtCount(n: Long): String = NumberFormat.getNumberInstance(Locale.CHINA).format(n)
