package com.muerzhi.workbench

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

sealed class MobileStreamEvent {
    data object Connected : MobileStreamEvent()
    data class Disconnected(val reason: String?) : MobileStreamEvent()
    data class NotificationArrived(val item: ToolNotification) : MobileStreamEvent()
    data object NotificationsUpdated : MobileStreamEvent()
    data object AgentUpdated : MobileStreamEvent()
}

object MobileEventBus {
    private val _events = MutableSharedFlow<MobileStreamEvent>(extraBufferCapacity = 32)
    val events = _events.asSharedFlow()

    private val _streamConnected = MutableStateFlow(false)
    val streamConnected = _streamConnected.asStateFlow()

    fun setStreamConnected(connected: Boolean) {
        _streamConnected.value = connected
    }

    fun emit(event: MobileStreamEvent) {
        _events.tryEmit(event)
    }
}

object MobileStreamClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sseJob: Job? = null
    @Volatile
    private var activeConn: HttpURLConnection? = null
    private var lastNotifiedId = 0L

    @Synchronized
    fun start(context: Context) {
        if (sseJob?.isActive == true) return
        val appContext = context.applicationContext
        sseJob = scope.launch {
            var backoffMs = 2000L
            while (isActive) {
                val prefs = appContext.getSharedPreferences("muerzhi_workbench", Context.MODE_PRIVATE)
                val baseUrl = (prefs.getString("base_url", "") ?: "").trim().trimEnd('/')
                val token = (prefs.getString("token", "") ?: "").trim()
                if (baseUrl.isBlank() || token.isBlank()) {
                    MobileEventBus.setStreamConnected(false)
                    delay(3000L)
                    continue
                }

                var conn: HttpURLConnection? = null
                try {
                    val url = URL("$baseUrl/api/mobile/events")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10_000
                        readTimeout = 45_000
                        setRequestProperty("Authorization", "Bearer $token")
                        setRequestProperty("Accept", "text/event-stream")
                        setRequestProperty("Cache-Control", "no-cache")
                    }
                    activeConn = conn
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code")
                    }

                    MobileEventBus.setStreamConnected(true)
                    MobileEventBus.emit(MobileStreamEvent.Connected)
                    backoffMs = 2000L

                    val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                    var currentEvent = "message"
                    val dataBuf = StringBuilder()

                    while (isActive) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) {
                            if (dataBuf.isNotEmpty()) {
                                val dataStr = dataBuf.toString().trim()
                                dataBuf.setLength(0)
                                handleSseFrame(appContext, currentEvent, dataStr)
                            }
                            currentEvent = "message"
                            continue
                        }
                        if (line.startsWith(":")) {
                            continue
                        }
                        if (line.startsWith("event:")) {
                            currentEvent = line.removePrefix("event:").trim()
                        } else if (line.startsWith("data:")) {
                            if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                            dataBuf.append(line.removePrefix("data:").trim())
                        }
                    }
                } catch (e: Exception) {
                    MobileEventBus.setStreamConnected(false)
                    MobileEventBus.emit(MobileStreamEvent.Disconnected(e.message))
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                    activeConn = null
                }

                if (isActive) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(15_000L)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        MobileEventBus.setStreamConnected(false)
        try {
            activeConn?.disconnect()
        } catch (_: Exception) {
        }
        activeConn = null
        sseJob?.cancel()
        sseJob = null
    }

    @Synchronized
    fun restart(context: Context) {
        stop()
        start(context)
    }

    fun ensureConnected(context: Context) {
        if (!MobileEventBus.streamConnected.value) {
            restart(context)
        } else {
            start(context)
        }
    }

    private fun handleSseFrame(context: Context, eventType: String, dataStr: String) {
        when (eventType) {
            "init" -> {
                MobileEventBus.emit(MobileStreamEvent.Connected)
            }
            "notification" -> {
                try {
                    val obj = JSONObject(dataStr)
                    val itemJson = obj.optJSONObject("item") ?: return
                    val item = ToolNotification.fromJson(itemJson)
                    if (item.id > lastNotifiedId) {
                        lastNotifiedId = item.id
                        NotificationHelper.showSystemNotification(context, item)
                    }
                    MobileEventBus.emit(MobileStreamEvent.NotificationArrived(item))
                } catch (_: Exception) {
                }
            }
            "notifications_updated" -> {
                MobileEventBus.emit(MobileStreamEvent.NotificationsUpdated)
            }
            "agent_updated" -> {
                MobileEventBus.emit(MobileStreamEvent.AgentUpdated)
            }
        }
    }
}
