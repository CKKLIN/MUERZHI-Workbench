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

import org.json.JSONArray
import java.io.File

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

    var notifications by mutableStateOf<List<ToolNotification>>(emptyList())
        private set

    var pendingSystemNotifications by mutableStateOf<List<ToolNotification>>(emptyList())
        private set

    val unreadNotificationCount: Int
        get() = notifications.count { !it.acked }

    var isAudioStreaming by mutableStateOf(false)
        private set

    var availableUpdate by mutableStateOf<ReleaseInfo?>(null)
        private set

    var showUpdateDialog by mutableStateOf(false)
        private set

    var isCheckingUpdate by mutableStateOf(false)
        private set

    var isDownloadingUpdate by mutableStateOf(false)
        private set

    var downloadProgress by mutableStateOf(0f)
        private set

    var downloadStatusText by mutableStateOf<String?>(null)
        private set

    var downloadedApkFile by mutableStateOf<File?>(null)
        private set

    var downloadedVersionName by mutableStateOf<String?>(null)
        private set

    var signatureMismatchWarning by mutableStateOf<String?>(null)
        private set

    private var downloadJob: Job? = null
    private var lastShownNotificationId = 0L

    init {
        loadCachedNotifications()
        observeStreamEvents()
        if (config.isConfigured) {
            MobileStreamClient.start(getApplication())
            refreshAgentNow()
            refreshTodos()
            refreshNotifications()
        }
        checkForUpdates(manual = false)
    }

    private fun observeStreamEvents() {
        viewModelScope.launch {
            MobileEventBus.events.collect { ev ->
                when (ev) {
                    is MobileStreamEvent.Connected -> {
                        isConnected = true
                        errorMessage = null
                        refreshAgentNow()
                        refreshNotifications()
                        refreshTodos()
                    }
                    is MobileStreamEvent.Disconnected -> {
                        isConnected = false
                    }
                    is MobileStreamEvent.NotificationArrived -> {
                        isConnected = true
                        lastShownNotificationId = maxOf(lastShownNotificationId, ev.item.id)
                        val merged = listOf(ev.item) + notifications.filterNot { it.id == ev.item.id }
                        updateNotifications(merged)
                    }
                    is MobileStreamEvent.NotificationsUpdated -> {
                        refreshNotifications()
                    }
                    is MobileStreamEvent.AgentUpdated -> {
                        refreshAgentNow()
                    }
                }
            }
        }
    }

    private fun loadCachedNotifications() {
        val raw = prefs.getString("cached_notifications", null) ?: return
        try {
            val arr = JSONArray(raw)
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(ToolNotification.fromJson(obj))
                }
            }
            if (list.isNotEmpty()) {
                notifications = list
                lastShownNotificationId = maxOf(lastShownNotificationId, list.maxOf { it.id })
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNotifications(list: List<ToolNotification>) {
        notifications = list
        try {
            val arr = JSONArray()
            list.take(100).forEach { arr.put(it.toJson()) }
            prefs.edit().putString("cached_notifications", arr.toString()).apply()
        } catch (_: Exception) {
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
            MobileStreamClient.restart(getApplication())
            refreshAgentNow()
            refreshTodos()
            refreshNotifications()
        } else {
            MobileStreamClient.stop()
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
                    refreshNotifications()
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
        val fresh = list.filter { it.id > lastShownNotificationId }.sortedBy { it.id }
        if (fresh.isNotEmpty()) {
            lastShownNotificationId = fresh.last().id
            pendingSystemNotifications = pendingSystemNotifications + fresh
            refreshNotifications()
        }
    }

    fun consumeSystemNotifications() {
        pendingSystemNotifications = emptyList()
    }

    fun refreshNotifications() {
        if (!config.isConfigured) return
        viewModelScope.launch {
            when (val res = ApiClient.getNotifications(config.baseUrl, config.token)) {
                is ApiResult.Success -> updateNotifications(res.data)
                is ApiResult.Error -> { /* keep cached notifications */ }
            }
        }
    }

    fun markNotificationRead(id: Long) {
        if (!config.isConfigured) return
        viewModelScope.launch {
            when (val res = ApiClient.ackNotifications(config.baseUrl, config.token, id = id, single = true)) {
                is ApiResult.Success -> updateNotifications(res.data)
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    fun markAllNotificationsRead() {
        if (!config.isConfigured) return
        viewModelScope.launch {
            when (val res = ApiClient.ackNotifications(config.baseUrl, config.token)) {
                is ApiResult.Success -> {
                    updateNotifications(res.data)
                    statusMessage = "已全部标为已读"
                }
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    fun clearNotifications(onlyAcked: Boolean = false) {
        if (!config.isConfigured) return
        viewModelScope.launch {
            when (val res = ApiClient.clearNotifications(config.baseUrl, config.token, onlyAcked)) {
                is ApiResult.Success -> {
                    updateNotifications(res.data)
                    statusMessage = if (onlyAcked) "已清空已读通知" else "已清空全部通知"
                }
                is ApiResult.Error -> errorMessage = res.message
            }
        }
    }

    fun clearMessage() {
        statusMessage = null
        errorMessage = null
    }

    fun notifyError(message: String) {
        errorMessage = message
    }

    fun checkForUpdates(manual: Boolean = false) {
        if (isCheckingUpdate) return
        viewModelScope.launch {
            isCheckingUpdate = true
            when (val res = AppUpdater.fetchLatestRelease()) {
                is ApiResult.Success -> {
                    val release = res.data
                    if (AppUpdater.isNewerVersion(release.versionName, BuildConfig.VERSION_NAME)) {
                        if (downloadedVersionName != release.versionName) {
                            downloadedApkFile = null
                            downloadedVersionName = null
                            signatureMismatchWarning = null
                        }
                        availableUpdate = release
                        val ignored = prefs.getString("ignored_update_version", "") ?: ""
                        if (manual || ignored != release.versionName) {
                            showUpdateDialog = true
                        }
                    } else {
                        availableUpdate = null
                        signatureMismatchWarning = null
                        if (manual) {
                            statusMessage = "当前已是最新版本 (v${BuildConfig.VERSION_NAME})"
                        }
                    }
                }
                is ApiResult.Error -> {
                    if (manual) {
                        errorMessage = res.message
                    }
                }
            }
            isCheckingUpdate = false
        }
    }

    fun openUpdateDialog() {
        if (availableUpdate != null) {
            showUpdateDialog = true
        }
    }

    fun dismissUpdateDialog(ignoreVersion: Boolean = false) {
        showUpdateDialog = false
        if (ignoreVersion) {
            availableUpdate?.versionName?.let { ver ->
                prefs.edit().putString("ignored_update_version", ver).apply()
            }
        }
    }

    fun startUpdateDownload() {
        if (isDownloadingUpdate) return
        val release = availableUpdate ?: return
        val existing = downloadedApkFile
        if (existing != null && existing.exists() && downloadedVersionName == release.versionName) {
            installDownloadedApk()
            return
        }
        val apkUrl = release.apkUrl
        if (apkUrl.isNullOrBlank()) {
            errorMessage = "该版本未附带 APK 安装包，请前往浏览器下载"
            return
        }
        signatureMismatchWarning = null
        downloadJob = viewModelScope.launch {
            isDownloadingUpdate = true
            downloadProgress = 0f
            downloadStatusText = "正在准备下载..."
            var lastUiUpdateAt = 0L
            when (
                val res = AppUpdater.downloadApk(
                    context = getApplication(),
                    downloadUrl = apkUrl,
                    versionName = release.versionName,
                ) { progress, downloaded, total ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastUiUpdateAt < 80L && progress < 1f) return@downloadApk
                    lastUiUpdateAt = now
                    val dlMb = downloaded / (1024f * 1024f)
                    val text = if (total > 0L) {
                        val totalMb = total / (1024f * 1024f)
                        String.format(java.util.Locale.US, "正在下载 %.1f / %.1f MB", dlMb, totalMb)
                    } else {
                        String.format(java.util.Locale.US, "正在下载 %.1f MB", dlMb)
                    }
                    viewModelScope.launch {
                        downloadProgress = progress
                        downloadStatusText = text
                    }
                }
            ) {
                is ApiResult.Success -> {
                    downloadedApkFile = res.data
                    downloadedVersionName = release.versionName
                    isDownloadingUpdate = false
                    downloadProgress = 1f
                    downloadStatusText = "下载完成，准备安装"
                    installDownloadedApk()
                }
                is ApiResult.Error -> {
                    isDownloadingUpdate = false
                    downloadStatusText = null
                    errorMessage = res.message
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        downloadJob?.cancel()
        downloadJob = null
        isDownloadingUpdate = false
        downloadProgress = 0f
        downloadStatusText = null
    }

    fun installDownloadedApk(force: Boolean = false) {
        val file = downloadedApkFile ?: return
        if (!file.exists()) {
            downloadedApkFile = null
            downloadedVersionName = null
            signatureMismatchWarning = null
            errorMessage = "安装包文件不存在，请重新下载"
            return
        }
        val ctx = getApplication<Application>()
        if (!force && AppUpdater.isApkSignatureCompatible(ctx, file) == false) {
            signatureMismatchWarning = "当前版本与新版本签名不同（如调试版升级正式版），无法直接覆盖。请先卸载旧版后再安装。"
            errorMessage = "安装包签名冲突，请先卸载旧版"
            return
        }
        if (!AppUpdater.canInstallPackages(ctx)) {
            statusMessage = "请先授予「安装未知应用」权限，授权后再次点击安装"
            AppUpdater.openInstallPermissionSettings(ctx)
            return
        }
        runCatching {
            AppUpdater.installApk(ctx, file)
        }.onFailure {
            errorMessage = "无法拉起系统安装器：${it.localizedMessage}"
        }
    }

    fun toggleAudioStream() {
        if (isAudioStreaming) {
            AudioStreamPlayer.stop()
            isAudioStreaming = false
            statusMessage = "已停止共享电脑音频"
            return
        }
        if (!config.isConfigured) {
            errorMessage = "请先配置服务器连接"
            return
        }
        isAudioStreaming = true
        statusMessage = "正在连接共享电脑音频..."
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
