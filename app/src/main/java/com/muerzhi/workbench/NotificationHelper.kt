package com.muerzhi.workbench

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale

data class FormattedNotificationContent(
    val summaryLine: String,
    val detailItems: List<String>,
    val remotePath: String,
    val errorReason: String,
)

object NotificationHelper {
    const val CHANNEL_TOOL_TASKS = "muerzhi_tool_tasks"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val taskChannel = NotificationChannel(
            CHANNEL_TOOL_TASKS,
            "工具箱任务通知",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "接收电脑端工具箱（如 FTP 发布台）的执行状态通知"
        }
        manager.createNotificationChannel(taskChannel)
    }

    fun showSystemNotification(context: Context, notif: ToolNotification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_tab", 2)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notif.id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val formatted = formatNotificationContent(notif)
        val shortText = buildCompactBannerText(notif, formatted)
        val expandedText = buildExpandedBannerText(notif, formatted)
        val builder = NotificationCompat.Builder(context, CHANNEL_TOOL_TASKS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(notif.title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notif.id.toInt(), builder.build())
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.getDefault(), "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.getDefault(), "%.2f MB", mb)
    }

    fun formatNotificationContent(notif: ToolNotification): FormattedNotificationContent {
        val detail = notif.detail
        var msg = notif.message.trim()
        val mode = detail?.mode?.trim().orEmpty()
        if (mode.isNotEmpty() && msg.startsWith("[$mode]")) {
            msg = msg.removePrefix("[$mode]").trim()
        }

        // 将原始字节数替换为可读体积（如 2048 B -> 2.0 KB）
        msg = Regex("""(\d+)\s*B\b""").replace(msg) { m ->
            val b = m.groupValues[1].toLongOrNull()
            if (b != null && b >= 1024L) formatBytes(b) else m.value
        }

        val remotePath = detail?.remotePath?.trim().orEmpty()
        val errReason = detail?.firstError?.ifBlank { detail.error }?.trim().orEmpty()

        // 提取括号中的项目列表或单文件详情，避免和结构化卡片重复
        val detailItems = mutableListOf<String>()
        val parenMatch = Regex("""（([^）]+)）$""").find(msg)
        if (parenMatch != null) {
            val inner = parenMatch.groupValues[1].trim()
            val head = msg.substring(0, parenMatch.range.first).trim()
            // 括号内如果是纯大小（例如 12.5 KB）且指标栏已有 localSize，则省略重复显示
            val isPureSize = Regex("""^\d+(?:\.\d+)?\s*(?:B|KB|MB)$""").matches(inner)
            if (!isPureSize) {
                if (errReason.isNotBlank() && inner.contains(errReason)) {
                    // 错误详情已在红色错误框独立展示，这里仅提取出错项名称
                    val errItemName = inner.substringBefore(":").trim()
                    if (errItemName.isNotBlank()) detailItems.add("失败项：$errItemName")
                } else if (inner.contains("、")) {
                    inner.split("、")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { detailItems.add(it) }
                } else {
                    detailItems.add(inner)
                }
            }
            msg = head
        }

        // 若单文件上传形如 "index.html -> /path/index.html"，仅保留文件名
        if (msg.contains(" -> ")) {
            val filePart = msg.substringBefore(" -> ").trim()
            msg = if (filePart.isNotBlank()) "文件：$filePart" else ""
        }

        // 避免与结构化指标栏/路径框重复：对于批量上传纯提示语做精简
        if (detail != null && detail.fileCount != null && msg.startsWith("已上传")) {
            msg = ""
        }
        if (detail != null && detail.okCount != null && msg.startsWith("共 ") && msg.endsWith("项发布成功")) {
            msg = ""
        }
        if (detail != null && detail.okCount != null && msg.startsWith("成功 ") && msg.contains("失败 ") && errReason.isNotBlank()) {
            msg = ""
        }
        if (remotePath.isNotBlank() && msg == "已回滚 $remotePath") {
            msg = ""
        }

        return FormattedNotificationContent(
            summaryLine = msg,
            detailItems = detailItems,
            remotePath = remotePath,
            errorReason = errReason,
        )
    }

    private fun buildCompactBannerText(
        notif: ToolNotification,
        formatted: FormattedNotificationContent,
    ): String {
        val detail = notif.detail
        val parts = mutableListOf<String>()
        if (detail != null && detail.mode.isNotBlank()) {
            parts.add(detail.mode)
        } else {
            parts.add(notif.tool)
        }
        when {
            detail?.okCount != null -> {
                val ok = detail.okCount
                val err = detail.errCount ?: 0
                if (err > 0) parts.add("成功 $ok 项，失败 $err 项") else parts.add("成功 $ok 项")
            }
            detail?.fileCount != null -> {
                val sizeStr = detail.localSize?.let { " (${formatBytes(it)})" } ?: ""
                parts.add("共 ${detail.fileCount} 个文件$sizeStr")
            }
            formatted.summaryLine.isNotBlank() -> parts.add(formatted.summaryLine)
        }
        return parts.joinToString(" · ")
    }

    private fun buildExpandedBannerText(
        notif: ToolNotification,
        formatted: FormattedNotificationContent,
    ): String {
        val detail = notif.detail
        val lines = mutableListOf<String>()
        val headMeta = buildList {
            add(notif.tool)
            if (detail != null && detail.action.isNotBlank()) add(detail.action)
            if (detail != null && detail.mode.isNotBlank()) add(detail.mode)
        }.joinToString(" · ")
        lines.add("来源：$headMeta")

        if (detail?.okCount != null) {
            val err = detail.errCount ?: 0
            lines.add(if (err > 0) "结果：成功 ${detail.okCount} 项，失败 $err 项" else "结果：共 ${detail.okCount} 项全部成功")
        } else if (detail?.fileCount != null) {
            val sizeStr = detail.localSize?.let { "，总体积 ${formatBytes(it)}" } ?: ""
            lines.add("结果：已上传 ${detail.fileCount} 个文件$sizeStr")
        }

        if (formatted.summaryLine.isNotBlank()) {
            lines.add(formatted.summaryLine)
        }
        if (formatted.detailItems.isNotEmpty()) {
            lines.add("项目：${formatted.detailItems.joinToString("、")}")
        }
        if (formatted.remotePath.isNotBlank()) {
            lines.add("路径：${formatted.remotePath}")
        }
        if (formatted.errorReason.isNotBlank()) {
            lines.add("原因：${formatted.errorReason}")
        }
        return lines.joinToString("\n")
    }
}
