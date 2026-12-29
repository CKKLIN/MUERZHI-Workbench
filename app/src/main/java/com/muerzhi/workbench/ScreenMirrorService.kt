package com.muerzhi.workbench

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object ScreenMirrorState {
    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _statusText = MutableStateFlow("未开启")
    val statusText = _statusText.asStateFlow()

    fun update(running: Boolean, text: String) {
        _isRunning.value = running
        _statusText.value = text
    }
}

class ScreenMirrorService : Service() {

    companion object {
        const val ACTION_START = "com.muerzhi.workbench.ACTION_START_MIRROR"
        const val ACTION_STOP = "com.muerzhi.workbench.ACTION_STOP_MIRROR"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "muerzhi_screen_mirror"
        private const val NOTIF_ID = 4102

        fun stop(context: Context) {
            if (!ScreenMirrorState.isRunning.value) return
            val intent = Intent(context, ScreenMirrorService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private val running = AtomicBoolean(false)
    private val encoderRunning = AtomicBoolean(false)
    private val pipelineLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val controlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MuerzhiMirrorCtrl").apply { isDaemon = true }
    }

    @Volatile
    private var mediaProjection: MediaProjection? = null
    @Volatile
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile
    private var mediaCodec: MediaCodec? = null
    @Volatile
    private var inputSurface: Surface? = null
    @Volatile
    private var encoderThread: Thread? = null
    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var qualityPreset = "balanced" // smooth | balanced | hd
    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED

    private val okClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMirror("未开启")
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_START) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val resultData: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
            if (resultCode != Activity.RESULT_OK || resultData == null) {
                ScreenMirrorState.update(false, "录屏授权无效")
                stopSelf()
                return START_NOT_STICKY
            }

            startAsForeground()
            lastOrientation = resources.configuration.orientation
            startMirror(resultCode, resultData)
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running.get() && newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation
            controlExecutor.execute { rebuildEncoder() }
        }
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "手机实时投屏",
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(ch)

        val stopIntent = Intent(this, ScreenMirrorService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_tab", 3)
        }
        val openPending = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("MUERZHI 正在投屏到电脑")
            .setContentText("点击返回工作台或停止投屏")
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "停止投屏", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startMirror(resultCode: Int, resultData: Intent) {
        stopMirrorInternal()
        val prefs = getSharedPreferences("muerzhi_workbench", Context.MODE_PRIVATE)
        val baseUrl = (prefs.getString("base_url", "") ?: "").trim().trimEnd('/')
        val token = (prefs.getString("token", "") ?: "").trim()
        if (baseUrl.isBlank() || token.isBlank()) {
            ScreenMirrorState.update(false, "请先配置电脑端地址与 Token")
            stopSelf()
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            ScreenMirrorState.update(false, "无法获取 MediaProjection")
            stopSelf()
            return
        }
        mediaProjection = projection
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === mediaProjection) {
                    stopMirror("系统已停止录屏")
                    stopSelf()
                }
            }
        }, mainHandler)

        val wsUrl = when {
            baseUrl.startsWith("https://", ignoreCase = true) ->
                "wss://${baseUrl.removePrefix("https://")}/api/mobile/mirror/phone/ws"
            baseUrl.startsWith("http://", ignoreCase = true) ->
                "ws://${baseUrl.removePrefix("http://")}/api/mobile/mirror/phone/ws"
            else -> "ws://$baseUrl/api/mobile/mirror/phone/ws"
        }

        running.set(true)
        ScreenMirrorState.update(true, "正在连接电脑端…")

        val req = Request.Builder()
            .url(wsUrl)
            .addHeader("Authorization", "Bearer $token")
            .build()

        webSocket = okClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (ws !== webSocket || !running.get()) return
                ScreenMirrorState.update(true, "投屏中（${qualityLabel()}）")
                controlExecutor.execute { startEncoderPipelineSafe(ws) }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (ws !== webSocket || !running.get()) return
                handleRemoteMessage(text)
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (ws !== webSocket) return
                stopMirror("连接断开：${t.message ?: "网络异常"}")
                mainHandler.post { stopSelf() }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (ws !== webSocket) return
                stopMirror("投屏已结束")
                mainHandler.post { stopSelf() }
            }
        })
    }

    private fun qualityLabel(): String = when (qualityPreset) {
        "smooth" -> "流畅 720p"
        "hd" -> "超清 60帧"
        else -> "高清 1080p"
    }

    private fun handleRemoteMessage(text: String) {
        runCatching {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "request_idr" -> {
                    val b = Bundle().apply {
                        putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                    }
                    runCatching { mediaCodec?.setParameters(b) }
                }
                "quality" -> {
                    val next = json.optString("preset", "balanced")
                    if (next != qualityPreset) {
                        qualityPreset = next
                        ScreenMirrorState.update(true, "投屏中（${qualityLabel()}）")
                        controlExecutor.execute { rebuildEncoder() }
                    }
                }
                "stop" -> {
                    stopMirror("电脑端已停止投屏")
                    mainHandler.post { stopSelf() }
                }
                else -> {
                    RemoteControlAccessibilityService.instance?.handleCommand(json)
                }
            }
        }
    }

    private fun computeCaptureProfile(): Triple<Int, Int, Pair<Int, Int>> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val realSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        val (realW, realH) = realSize

        val (targetShort, bitrate, fps) = when (qualityPreset) {
            "smooth" -> Triple(720, 1_400_000, 30)
            "hd" -> Triple(1080, 4_500_000, 60)
            else -> Triple(1080, 2_800_000, 30)
        }

        val shortSide = minOf(realW, realH).coerceAtLeast(1)
        val scale = (targetShort.toFloat() / shortSide.toFloat()).coerceAtMost(1f)
        val encW = ((realW * scale).toInt() / 16 * 16).coerceAtLeast(256)
        val encH = ((realH * scale).toInt() / 16 * 16).coerceAtLeast(256)
        return Triple(encW, encH, (bitrate to fps))
    }

    private fun startEncoderPipelineSafe(expectedWs: WebSocket? = null) {
        synchronized(pipelineLock) {
            if (!running.get()) return
            if (expectedWs != null && expectedWs !== webSocket) return
            try {
                startEncoderPipeline()
            } catch (e: Exception) {
                stopMirror("编码器启动失败：${e.localizedMessage ?: "设备不支持"}")
                mainHandler.post { stopSelf() }
            }
        }
    }

    private fun rebuildEncoder() {
        synchronized(pipelineLock) {
            if (!running.get()) return
            stopEncoderOnly()
            try {
                startEncoderPipeline()
            } catch (e: Exception) {
                stopMirror("编码器重建失败：${e.localizedMessage ?: "设备不支持"}")
                mainHandler.post { stopSelf() }
            }
        }
    }

    private fun createConfiguredCodec(encW: Int, encH: Int, bitrate: Int, fps: Int): MediaCodec {
        val level = if (fps > 30) {
            MediaCodecInfo.CodecProfileLevel.AVCLevel5
        } else {
            MediaCodecInfo.CodecProfileLevel.AVCLevel41
        }
        val primary = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            setInteger(MediaFormat.KEY_LEVEL, level)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        return try {
            codec.configure(primary, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec
        } catch (_: Exception) {
            // 部分机型不支持显式指定 Profile/Level/CBR，释放原实例后以兼容参数重建
            runCatching { codec.release() }
            val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(fallback, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun startEncoderPipeline() {
        if (!running.get()) return
        val projection = mediaProjection ?: return
        val (encW, encH, rateFps) = computeCaptureProfile()
        val (bitrate, fps) = rateFps
        val dpi = resources.configuration.densityDpi

        val codec = createConfiguredCodec(encW, encH, bitrate, fps)
        val surface = codec.createInputSurface()
        codec.start()

        val vd = projection.createVirtualDisplay(
            "MUERZHI-Mirror",
            encW,
            encH,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null,
        )

        mediaCodec = codec
        inputSurface = surface
        virtualDisplay = vd
        encoderRunning.set(true)

        webSocket?.send(
            JSONObject().apply {
                put("type", "meta")
                put("width", encW)
                put("height", encH)
                put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            }.toString()
        )

        val currentCodec = codec
        encoderThread = Thread {
            val info = MediaCodec.BufferInfo()
            var needKeyFrame = false
            var lastIdrRequestAt = 0L
            while (running.get() && encoderRunning.get() && mediaCodec === currentCodec) {
                val idx = try {
                    currentCodec.dequeueOutputBuffer(info, 15_000)
                } catch (_: Exception) {
                    break
                }
                if (idx >= 0) {
                    try {
                        val buf = currentCodec.getOutputBuffer(idx)
                        if (buf != null && info.size > 0) {
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val ws = webSocket
                            // 严控发送队列在 96KB 内；若丢弃了普通帧则跳过后续 P 帧并请求 IDR 重同步
                            if (ws != null) {
                                val q = ws.queueSize()
                                val shouldSend = when {
                                    isConfig -> q < 512 * 1024
                                    isKey -> q < 256 * 1024
                                    needKeyFrame -> false
                                    else -> q < 96 * 1024
                                }
                                if (shouldSend) {
                                    if (isKey) needKeyFrame = false
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    val packet = ByteBuffer.allocate(13 + info.size).order(ByteOrder.LITTLE_ENDIAN)
                                    packet.put(0x01.toByte())
                                    packet.putInt(info.flags)
                                    packet.putLong(info.presentationTimeUs)
                                    packet.put(buf)
                                    ws.send(packet.array().toByteString())
                                } else if (!isConfig) {
                                    needKeyFrame = true
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastIdrRequestAt >= 300L) {
                                        lastIdrRequestAt = now
                                        val b = Bundle().apply {
                                            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                                        }
                                        runCatching { currentCodec.setParameters(b) }
                                    }
                                }
                            }
                        }
                    } finally {
                        runCatching { currentCodec.releaseOutputBuffer(idx, false) }
                    }
                }
            }
        }.apply {
            name = "MuerzhiMirrorEncoder"
            start()
        }
    }

    private fun stopEncoderOnly() {
        encoderRunning.set(false)
        val t = encoderThread
        encoderThread = null
        val vd = virtualDisplay
        virtualDisplay = null
        val codec = mediaCodec
        mediaCodec = null
        val surface = inputSurface
        inputSurface = null

        runCatching { codec?.signalEndOfInputStream() }
        runCatching { t?.join(500) }
        runCatching { vd?.release() }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { surface?.release() }
    }

    private fun stopMirrorInternal() {
        running.set(false)
        val oldWs = webSocket
        webSocket = null
        val oldProjection = mediaProjection
        mediaProjection = null

        runCatching { oldWs?.close(1000, "stopped") }
        runCatching { oldProjection?.stop() }
        synchronized(pipelineLock) {
            stopEncoderOnly()
        }
    }

    private fun stopMirror(statusText: String = "未开启") {
        stopMirrorInternal()
        ScreenMirrorState.update(false, statusText)
    }

    override fun onDestroy() {
        stopMirrorInternal()
        if (ScreenMirrorState.isRunning.value) {
            ScreenMirrorState.update(false, "未开启")
        }
        controlExecutor.shutdownNow()
        super.onDestroy()
    }
}
