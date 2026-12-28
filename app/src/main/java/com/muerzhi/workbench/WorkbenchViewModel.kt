package com.muerzhi.workbench

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class WorkbenchViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("muerzhi_workbench", Context.MODE_PRIVATE)

    var config by mutableStateOf(
        ServerConfig(
            baseUrl = prefs.getString("base_url", "") ?: "",
            token = prefs.getString("token", "") ?: "",
        )
    )
        private set

    var agentStatus by mutableStateOf(AgentStatus())
        private set

    var todos by mutableStateOf<List<TodoItem>>(emptyList())
        private set

    var isConnected by mutableStateOf(false)
        private set

    var isBusy by mutableStateOf(false)
        private set

    var statusMessage by mutableStateOf<String?>(null)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var activeNotification by mutableStateOf<ToolNotification?>(null)
        private set

    var latestSystemNotification by mutableStateOf<ToolNotification?>(null)
        private set

    var isAudioStreaming by mutableStateOf(false)
        private set

    private var lastShownNotificationId = 0L
    private var pollJob: Job? = null

    init {
        if (config.isConfigured) {
            startPolling()
            refreshTodos()
        }
    }

    fun saveConfig(baseUrl: String, token: String) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val cleanToken = token.trim()
        prefs.edit()
            .putString("base_url", cleanUrl)
            .putString("token", cleanToken)
            .apply()
        config = ServerConfig(cleanUrl, cleanToken)
        errorMessage = null
        if (config.isConfigured) {
            testConnection()
            startPolling()
            refreshTodos()
        } else {
            stopPolling()
            isConnected = false
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            isBusy = true
            errorMessage = null
            when (val res = ApiClient.ping(config.baseUrl, config.token)) {
                is ApiResult.Success -> {
                    isConnected = true
                    statusMessage = res.data
                }
                is ApiResult.Error -> {
                    isConnected = false
                    errorMessage = res.message
                }
            }
            isBusy = false
        }
    }

    fun startPolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                if (config.isConfigured) {
                    when (val res = ApiClient.getAgentStatus(config.baseUrl, config.token)) {
                        is ApiResult.Success -> {
                            agentStatus = res.data
                            handleIncomingNotifications(res.data.notifications)
                            isConnected = true
                            errorMessage = null
                        }
                        is ApiResult.Error -> {
                            isConnected = false
                            errorMessage = res.message
                        }
                    }
                }
                delay(2500L)
            }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun refreshAgentNow() {
        if (!config.isConfigured) return
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.getAgentStatus(config.baseUrl, config.token)) {
                is ApiResult.Success -> {
                    agentStatus = res.data
                    handleIncomingNotifications(res.data.notifications)
                    isConnected = true
                    errorMessage = null
                }
                is ApiResult.Error -> {
                    isConnected = false
                    errorMessage = res.message
                }
            }
            isBusy = false
        }
    }

    fun respondPermission(behavior: String) {
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.respondPermission(config.baseUrl, config.token, behavior)) {
                is ApiResult.Success -> {
                    statusMessage = when (behavior) {
                        "allow" -> "已允许本次操作"
                        "always" -> "已设为此会话始终允许"
                        else -> "已拒绝该请求"
                    }
                    refreshAgentNow()
                }
                is ApiResult.Error -> errorMessage = res.message
            }
            isBusy = false
        }
    }

    fun respondQuestion(action: String, sessionId: String, answerText: String = "") {
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.respondQuestion(config.baseUrl, config.token, action, sessionId, answerText)) {
                is ApiResult.Success -> {
                    statusMessage = if (action == "submit") "已提交回复" else "已关闭提问"
                    refreshAgentNow()
                }
                is ApiResult.Error -> errorMessage = res.message
            }
            isBusy = false
        }
    }

    fun refreshTodos() {
        if (!config.isConfigured) return
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.getTodos(config.baseUrl, config.token)) {
                is ApiResult.Success -> {
                    todos = res.data
                    isConnected = true
                    errorMessage = null
                }
                is ApiResult.Error -> errorMessage = res.message
            }
            isBusy = false
        }
    }

    fun createTodo(type: String, title: String, content: String, priority: String) {
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.createTodo(config.baseUrl, config.token, type, title, content, priority)) {
                is ApiResult.Success -> {
                    todos = res.data
                    statusMessage = "已创建并同步到电脑"
                }
                is ApiResult.Error -> errorMessage = res.message
            }
            isBusy = false
        }
    }

    fun updateTodo(id: String, title: String, content: String, priority: String) {
        viewModelScope.launch {
            isBusy = true
            when (val res = ApiClient.updateTodo(config.baseUrl, config.token, id, title, content, priority)) {
                is ApiResult.Success -> {
                    todos = res.data
                    statusMessage = "已更新并同步到电脑"
                }
                is ApiResult.Error -> errorMessage = res.message
            }
            isBusy = false
        }
    }

    fun toggleTodoDone(id: String) {
        viewModelScope.launch {
            when (val res = ApiClient.toggleTodoDone(config.baseUrl, config.token, id)) {
                is ApiResult.Success -> todos = res.data
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    fun toggleTodoPin(id: String) {
        viewModelScope.launch {
            when (val res = ApiClient.toggleTodoPin(config.baseUrl, config.token, id)) {
                is ApiResult.Success -> todos = res.data
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    fun deleteTodo(id: String) {
        viewModelScope.launch {
            when (val res = ApiClient.deleteTodo(config.baseUrl, config.token, id)) {
                is ApiResult.Success -> {
                    todos = res.data
                    statusMessage = "已删除"
                }
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    private fun handleIncomingNotifications(list: List<ToolNotification>) {
        val newest = list.maxByOrNull { it.id } ?: return
        if (newest.id > lastShownNotificationId) {
            lastShownNotificationId = newest.id
            activeNotification = newest
            latestSystemNotification = newest
        }
    }

    fun dismissNotification() {
        val cur = activeNotification
        activeNotification = null
        if (cur != null && config.isConfigured) {
            viewModelScope.launch {
                ApiClient.ackNotifications(config.baseUrl, config.token, cur.id)
            }
        }
    }

    fun clearMessage() {
        statusMessage = null
        errorMessage = null
    }

    fun toggleAudioStream() {
        if (isAudioStreaming) {
            AudioStreamPlayer.stop()
            isAudioStreaming = false
            statusMessage = "已停止电脑音频监听"
            return
        }
        if (!config.isConfigured) {
            errorMessage = "请先配置服务器连接"
            return
        }
        isAudioStreaming = true
        statusMessage = "正在连接电脑音频流..."
        AudioStreamPlayer.start(
            scope = viewModelScope,
            baseUrl = config.baseUrl,
            token = config.token,
            onError = { msg ->
                viewModelScope.launch {
                    isAudioStreaming = false
                    errorMessage = msg
                }
            },
            onStopped = {
                viewModelScope.launch {
                    isAudioStreaming = false
                }
            },
        )
    }

    override fun onCleared() {
        AudioStreamPlayer.stop()
        super.onCleared()
    }
}
