package com.muerzhi.workbench

import org.json.JSONObject

data class ServerConfig(
    val baseUrl: String = "",
    val token: String = "",
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && token.isNotBlank()
}

data class AgentSession(
    val sessionId: String,
    val title: String,
    val state: String,
)

data class AgentCard(
    val kind: String, // "permission" | "question"
    val sessionId: String,
    val agentId: String,
    val toolName: String,
    val toolInputPretty: String,
    val answerable: Boolean,
    val questionsText: String,
)

data class ToolNotificationDetail(
    val action: String = "",
    val mode: String = "",
    val remotePath: String = "",
    val fileCount: Int? = null,
    val localSize: Long? = null,
    val okCount: Int? = null,
    val errCount: Int? = null,
    val firstError: String = "",
    val error: String = "",
    val scheduleId: String = "",
    val backupId: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (action.isNotBlank()) put("action", action)
        if (mode.isNotBlank()) put("mode", mode)
        if (remotePath.isNotBlank()) put("remotePath", remotePath)
        if (fileCount != null) put("fileCount", fileCount)
        if (localSize != null) put("localSize", localSize)
        if (okCount != null) put("okCount", okCount)
        if (errCount != null) put("errCount", errCount)
        if (firstError.isNotBlank()) put("firstError", firstError)
        if (error.isNotBlank()) put("error", error)
        if (scheduleId.isNotBlank()) put("scheduleId", scheduleId)
        if (backupId.isNotBlank()) put("backupId", backupId)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ToolNotificationDetail? {
            if (obj == null) return null
            return ToolNotificationDetail(
                action = obj.optString("action", ""),
                mode = obj.optString("mode", ""),
                remotePath = obj.optString("remotePath", "").ifBlank { obj.optString("remoteDir", "") },
                fileCount = if (obj.has("fileCount") && !obj.isNull("fileCount")) obj.optInt("fileCount") else null,
                localSize = if (obj.has("localSize") && !obj.isNull("localSize")) obj.optLong("localSize") else null,
                okCount = if (obj.has("okCount") && !obj.isNull("okCount")) obj.optInt("okCount") else null,
                errCount = if (obj.has("errCount") && !obj.isNull("errCount")) obj.optInt("errCount") else null,
                firstError = obj.optString("firstError", ""),
                error = obj.optString("error", ""),
                scheduleId = obj.optString("scheduleId", ""),
                backupId = obj.optString("backupId", ""),
            )
        }
    }
}

data class ToolNotification(
    val id: Long,
    val tool: String,
    val title: String,
    val message: String,
    val status: String, // "success" | "error" | "warning" | "info"
    val timestampMs: Long,
    val acked: Boolean = false,
    val detail: ToolNotificationDetail? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("tool", tool)
        put("title", title)
        put("message", message)
        put("status", status)
        put("timestampMs", timestampMs)
        put("acked", acked)
        detail?.let { put("detail", it.toJson()) }
    }

    companion object {
        fun fromJson(n: JSONObject): ToolNotification = ToolNotification(
            id = n.optLong("id", 0L),
            tool = n.optString("tool", "工具箱"),
            title = n.optString("title", "任务通知"),
            message = n.optString("message", ""),
            status = n.optString("status", "info"),
            timestampMs = n.optLong("timestampMs", 0L),
            acked = n.optBoolean("acked", false),
            detail = ToolNotificationDetail.fromJson(n.optJSONObject("detail")),
        )
    }
}

data class AgentStatus(
    val serverRunning: Boolean = false,
    val displayState: String = "idle",
    val sessionCount: Int = 0,
    val queueLength: Int = 0,
    val claudeRunning: Boolean = false,
    val sessions: List<AgentSession> = emptyList(),
    val currentCard: AgentCard? = null,
    val notifications: List<ToolNotification> = emptyList(),
)

data class TodoItem(
    val id: String,
    val type: String, // "todo" | "memo"
    val title: String,
    val content: String,
    val priority: String, // "low" | "medium" | "high" | "urgent"
    val reminder: String?,
    val done: Boolean,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val message: String, val code: Int = -1) : ApiResult<Nothing>()
}

fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val s = optString(key, "")
    return s.ifBlank { null }
}
