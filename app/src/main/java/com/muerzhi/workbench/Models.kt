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

data class ToolNotification(
    val id: Long,
    val tool: String,
    val title: String,
    val message: String,
    val status: String, // "success" | "error" | "warning" | "info"
    val timestampMs: Long,
)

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
