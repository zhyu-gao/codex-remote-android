package com.codex.remote.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

object SessionExport {
    fun buildMarkdown(title: String, messages: List<ChatMsgUi>): String {
        val sb = StringBuilder()
        sb.append("# ").append(title.ifBlank { "Codex Remote 会话" }).append("\n\n")
        sb.append("> 导出时间：").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())).append("\n\n")
        for (m in messages) {
            val who = if (m.isUser) "用户" else (m.author.ifBlank { "Codex" })
            sb.append("## ").append(who).append("\n\n")
            if (m.content.isNotBlank()) sb.append(m.content.trim()).append("\n\n")
            if (m.imageUrls.isNotEmpty()) {
                sb.append("（含 ").append(m.imageUrls.size).append(" 张图片）").append("\n\n")
            }
        }
        return sb.toString()
    }

    fun share(context: Context, title: String, messages: List<ChatMsgUi>) {
        if (messages.isEmpty()) {
            Toast.makeText(context, "暂无可导出的消息", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val safe = title.replace(Regex("[^\\w\\u4e00-\\u9fa5-]+"), "_").take(40).ifBlank { "session" }
            val file = File(dir, "$safe.md")
            file.writeText(buildMarkdown(title, messages), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "导出会话").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            Toast.makeText(context, "导出失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
        }
    }
}
