package com.muerzhi.workbench

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object ApiClient {

    private fun normalizeBaseUrl(raw: String): String {
        return raw.trim().trimEnd('/')
    }

    private suspend fun request(
        baseUrl: String,
        token: String,
        method: String,
        path: String,
        body: JSONObject? = null,
    ): ApiResult<JSONObject> = withContext(Dispatchers.IO) {
        val cleanBase = normalizeBaseUrl(baseUrl)
        if (cleanBase.isBlank()) {
            return@withContext ApiResult.Error("请先填写服务器地址")
        }
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$cleanBase$path")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${token.trim()}")
                }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(body.toString())
                        writer.flush()
                    }
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()

            if (code == 401) {
                return@withContext ApiResult.Error("Token 鉴权失败 (401)，请核对密钥", code)
            }
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("error") }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "请求失败 ($code)"
                return@withContext ApiResult.Error(msg, code)
            }

            val json = if (text.isBlank()) JSONObject() else JSONObject(text)
            ApiResult.Success(json)
        } catch (e: Exception) {
            ApiResult.Error(e.localizedMessage ?: "网络连接异常")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun ping(baseUrl: String, token: String): ApiResult<String> {
        return when (val res = request(baseUrl, token, "GET", "/api/mobile/ping")) {
            is ApiResult.Success -> {
                val appName = res.data.optString("app", "MUERZHI 工作台")
                val port = res.data.optInt("port", 60020)
                ApiResult.Success("已连接 $appName (端口 $port)")
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun getAgentStatus(baseUrl: String, token: String): ApiResult<AgentStatus> {
        return when (val res = request(baseUrl, token, "GET", "/api/mobile/agent/status")) {
            is ApiResult.Success -> {
                val data = res.data.optJSONObject("data") ?: JSONObject()
                val sessionsArr = data.optJSONArray("sessions") ?: JSONArray()
                val sessions = buildList {
                    for (i in 0 until sessionsArr.length()) {
                        val s = sessionsArr.optJSONObject(i) ?: continue
                        add(
                            AgentSession(
                                sessionId = s.optString("sessionId", ""),
                                title = s.optString("title", "未命名会话")
                                    .ifBlank { s.optString("sessionId", "").take(12) },
                                state = s.optString("state", "idle"),
                            )
                        )
                    }
                }

                val cardObj = data.optJSONObject("currentCard")
                val card = cardObj?.let {
                    val toolInput = it.opt("toolInput")
                    val prettyInput = when (toolInput) {
                        is JSONObject -> toolInput.toString(2)
                        is JSONArray -> toolInput.toString(2)
                        null, JSONObject.NULL -> "{}"
                        else -> toolInput.toString()
                    }
                    val questionsArr = it.optJSONArray("questions")
                    val qText = buildString {
                        if (questionsArr != null) {
                            for (i in 0 until questionsArr.length()) {
                                val q = questionsArr.optJSONObject(i) ?: continue
                                val qStr = q.optString("question", q.optString("text", ""))
                                if (qStr.isNotBlank()) {
                                    if (isNotEmpty()) append("\n")
                                    append("• ").append(qStr)
                                }
                            }
                        }
                    }
                    AgentCard(
                        kind = it.optString("kind", "permission"),
                        sessionId = it.optString("sessionId", ""),
                        agentId = it.optString("agentId", ""),
                        toolName = it.optString("toolName", "未知工具"),
                        toolInputPretty = prettyInput,
                        answerable = it.optBoolean("answerable", false),
                        questionsText = qText,
                    )
                }

                val notifArr = data.optJSONArray("notifications") ?: JSONArray()
                val notifications = parseNotifications(notifArr)

                ApiResult.Success(
                    AgentStatus(
                        serverRunning = data.optBoolean("serverRunning", false),
                        displayState = data.optString("displayState", "idle"),
                        sessionCount = data.optInt("sessionCount", sessions.size),
                        queueLength = data.optInt("queueLength", if (card != null) 1 else 0),
                        claudeRunning = data.optBoolean("claudeRunning", false),
                        sessions = sessions,
                        currentCard = card,
                        notifications = notifications,
                    )
                )
            }
            is ApiResult.Error -> res
        }
    }

    private fun parseNotifications(arr: JSONArray): List<ToolNotification> = buildList {
        for (i in 0 until arr.length()) {
            val n = arr.optJSONObject(i) ?: continue
            add(ToolNotification.fromJson(n))
        }
    }

    suspend fun getNotifications(baseUrl: String, token: String): ApiResult<List<ToolNotification>> {
        return when (val res = request(baseUrl, token, "GET", "/api/mobile/notifications")) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("items") ?: JSONArray()
                ApiResult.Success(parseNotifications(arr))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun ackNotifications(
        baseUrl: String,
        token: String,
        id: Long? = null,
        single: Boolean = false,
    ): ApiResult<List<ToolNotification>> {
        val body = JSONObject().apply {
            if (id != null) put("id", id)
            if (single) put("single", true)
        }
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/notifications/ack", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("items") ?: JSONArray()
                ApiResult.Success(parseNotifications(arr))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun clearNotifications(
        baseUrl: String,
        token: String,
        onlyAcked: Boolean = false,
    ): ApiResult<List<ToolNotification>> {
        val body = JSONObject().apply {
            put("onlyAcked", onlyAcked)
        }
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/notifications/clear", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("items") ?: JSONArray()
                ApiResult.Success(parseNotifications(arr))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun respondPermission(
        baseUrl: String,
        token: String,
        behavior: String, // "allow" | "deny" | "always"
    ): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("kind", "permission")
            put("behavior", behavior)
        }
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/agent/respond", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    suspend fun respondQuestion(
        baseUrl: String,
        token: String,
        action: String, // "submit" | "dismiss"
        sessionId: String,
        answerText: String = "",
    ): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("kind", "question")
            put("action", action)
            put("sessionId", sessionId)
            if (action == "submit") {
                put("answers", JSONObject().apply { put("response", answerText) })
            }
        }
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/agent/respond", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    private fun parseTodos(arr: JSONArray?): List<TodoItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    TodoItem(
                        id = o.optString("id", ""),
                        type = o.optString("type", "todo"),
                        title = o.optString("title", ""),
                        content = o.optString("content", ""),
                        priority = o.optString("priority", "medium"),
                        reminder = o.optStringOrNull("reminder"),
                        done = o.optBoolean("done", false),
                        pinned = o.optBoolean("pinned", false),
                        createdAt = o.optLong("createdAt", 0L),
                        updatedAt = o.optLong("updatedAt", 0L),
                    )
                )
            }
        }
    }

    suspend fun getTodos(baseUrl: String, token: String): ApiResult<List<TodoItem>> {
        return when (val res = request(baseUrl, token, "GET", "/api/mobile/todos")) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }

    suspend fun createTodo(
        baseUrl: String,
        token: String,
        type: String,
        title: String,
        content: String,
        priority: String,
    ): ApiResult<List<TodoItem>> {
        val body = JSONObject().apply {
            put("type", type)
            put("title", title)
            put("content", content)
            put("priority", priority)
        }
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/todos", body)) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }

    suspend fun updateTodo(
        baseUrl: String,
        token: String,
        id: String,
        title: String,
        content: String,
        priority: String,
    ): ApiResult<List<TodoItem>> {
        val body = JSONObject().apply {
            put("title", title)
            put("content", content)
            put("priority", priority)
        }
        return when (val res = request(baseUrl, token, "PUT", "/api/mobile/todos/$id", body)) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }

    suspend fun toggleTodoDone(baseUrl: String, token: String, id: String): ApiResult<List<TodoItem>> {
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/todos/$id/toggle-done", JSONObject())) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }

    suspend fun toggleTodoPin(baseUrl: String, token: String, id: String): ApiResult<List<TodoItem>> {
        return when (val res = request(baseUrl, token, "POST", "/api/mobile/todos/$id/toggle-pin", JSONObject())) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }

    suspend fun deleteTodo(baseUrl: String, token: String, id: String): ApiResult<List<TodoItem>> {
        return when (val res = request(baseUrl, token, "DELETE", "/api/mobile/todos/$id")) {
            is ApiResult.Success -> ApiResult.Success(parseTodos(res.data.optJSONArray("items")))
            is ApiResult.Error -> res
        }
    }
}
