package com.muerzhi.workbench

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

object AudioStreamPlayer {
    private const val SAMPLE_RATE = 32000
    private const val FRAME_BYTES = 1280 // 20ms @ 32kHz 16-bit mono

    private var job: Job? = null

    fun start(
        scope: CoroutineScope,
        baseUrl: String,
        token: String,
        onError: (String) -> Unit,
        onStopped: () -> Unit,
    ) {
        stop()
        val cleanBase = baseUrl.trim().trimEnd('/')
        job = scope.launch(Dispatchers.IO) {
            var track: AudioTrack? = null
            var backoffMs = 1500L
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(FRAME_BYTES * 2)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
                track.play()

                while (isActive) {
                    var conn: HttpURLConnection? = null
                    try {
                        val url = URL("$cleanBase/api/mobile/audio/stream")
                        conn = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8000
                            readTimeout = 15000
                            useCaches = false
                            setRequestProperty("Authorization", "Bearer ${token.trim()}")
                        }
                        val code = conn.responseCode
                        if (code == 401 || code == 403) {
                            onError("音频流鉴权失败 ($code)")
                            return@launch
                        }
                        if (code !in 200..299) {
                            throw IllegalStateException("HTTP $code")
                        }

                        backoffMs = 1500L
                        val input = conn.inputStream
                        val buf = ByteArray(FRAME_BYTES)

                        while (isActive) {
                            // 若网络抖动导致内核缓冲积压超过 ~120ms，丢弃陈旧音频追赶最新进度
                            val avail = runCatching { input.available() }.getOrDefault(0)
                            if (avail > FRAME_BYTES * 6) {
                                val toSkip = ((avail - FRAME_BYTES * 2) / 2) * 2
                                if (toSkip > 0) {
                                    input.skip(toSkip.toLong())
                                }
                            }

                            // 确保按 2 字节（16-bit 采样）对齐读取，避免字节错位产生爆音
                            var read = input.read(buf, 0, FRAME_BYTES)
                            if (read < 0) break
                            if (read == 0) continue
                            if (read % 2 != 0) {
                                val extra = input.read()
                                if (extra < 0) break
                                buf[read] = extra.toByte()
                                read += 1
                            }

                            track.write(buf, 0, read)
                        }
                    } catch (_: Exception) {
                        // 网络抖动或隧道断开时自动退避重连，保持音频共享不中断
                    } finally {
                        runCatching { conn?.disconnect() }
                    }

                    if (isActive) {
                        delay(backoffMs)
                        backoffMs = (backoffMs * 2).coerceAtMost(8000L)
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    onError(e.localizedMessage ?: "音频播放初始化失败")
                }
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                onStopped()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
