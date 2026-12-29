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
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

object AudioStreamPlayer {
    private const val SAMPLE_RATE = 48000
    private const val FRAME_SAMPLES = 480 // 10ms @ 48kHz
    private const val PCM_FRAME_BYTES = FRAME_SAMPLES * 2 // 960 bytes
    private const val ADPCM_PACKET_BYTES = 4 + (FRAME_SAMPLES - 1 + 1) / 2 // 244 bytes (4:1 压缩)

    private const val PREBUFFER_FRAMES = 1 // 10ms 极速起播
    private const val TRACK_BUFFER_FRAMES = 6 // 60ms AudioTrack 缓冲
    private const val MAX_JITTER_BACKLOG_FRAMES = 7 // 积压超 70ms 立刻平滑追赶
    private const val TARGET_CATCHUP_FRAMES = 2 // 追赶后保留 20ms 余量

    private val IMA_INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8,
    )

    private val IMA_STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
        73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449,
        494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272,
        2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
        10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )

    private var job: Job? = null

    private fun readPacket(input: InputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < ADPCM_PACKET_BYTES) {
            val n = input.read(dst, offset, ADPCM_PACKET_BYTES - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    private fun decodeAdpcmPacket(packet: ByteArray, pcmOut: ByteArray) {
        val s0 = ((packet[1].toInt() shl 8) or (packet[0].toInt() and 0xff)).toShort()
        var predictor = s0.toInt()
        var stepIndex = (packet[2].toInt() and 0xff).coerceIn(0, 88)

        pcmOut[0] = packet[0]
        pcmOut[1] = packet[1]

        for (i in 1 until FRAME_SAMPLES) {
            val nibbleIndex = i - 1
            val rawByte = packet[4 + (nibbleIndex shr 1)].toInt() and 0xff
            val code = if ((nibbleIndex and 1) == 0) rawByte and 0x0f else (rawByte ushr 4) and 0x0f

            val step = IMA_STEP_TABLE[stepIndex]
            var delta = step ushr 3
            if ((code and 4) != 0) delta += step
            if ((code and 2) != 0) delta += step ushr 1
            if ((code and 1) != 0) delta += step ushr 2
            if ((code and 8) != 0) predictor -= delta else predictor += delta
            if (predictor > 32767) predictor = 32767
            if (predictor < -32768) predictor = -32768

            stepIndex = (stepIndex + IMA_INDEX_TABLE[code and 0x0f]).coerceIn(0, 88)
            pcmOut[i * 2] = (predictor and 0xff).toByte()
            pcmOut[i * 2 + 1] = ((predictor ushr 8) and 0xff).toByte()
        }
    }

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
                ).coerceAtLeast(PCM_FRAME_BYTES * TRACK_BUFFER_FRAMES)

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
                        val packet = ByteArray(ADPCM_PACKET_BYTES)
                        val pcm = ByteArray(PCM_FRAME_BYTES)

                        // 预缓冲 1 帧（10ms）后立即开播
                        val preDecoded = ArrayList<ByteArray>(PREBUFFER_FRAMES)
                        while (isActive && preDecoded.size < PREBUFFER_FRAMES) {
                            if (!readPacket(input, packet)) break
                            val copy = ByteArray(PCM_FRAME_BYTES)
                            decodeAdpcmPacket(packet, copy)
                            preDecoded.add(copy)
                        }
                        if (preDecoded.size < PREBUFFER_FRAMES) {
                            throw IllegalStateException("音频流未收到完整首帧")
                        }

                        track.flush()
                        track.play()
                        for (framePcm in preDecoded) {
                            track.write(framePcm, 0, PCM_FRAME_BYTES, AudioTrack.WRITE_BLOCKING)
                        }

                        while (isActive) {
                            // 仅当积压超过 70ms 时按整包边界读取丢弃，保留 20ms 余量并保持包对齐
                            val avail = runCatching { input.available() }.getOrDefault(0)
                            val backlogPackets = avail / ADPCM_PACKET_BYTES
                            if (backlogPackets > MAX_JITTER_BACKLOG_FRAMES) {
                                val dropPackets = backlogPackets - TARGET_CATCHUP_FRAMES
                                var eof = false
                                repeat(dropPackets) {
                                    if (!eof && !readPacket(input, packet)) {
                                        eof = true
                                    }
                                }
                                if (eof) break
                            }

                            if (!readPacket(input, packet)) break
                            decodeAdpcmPacket(packet, pcm)
                            track.write(pcm, 0, PCM_FRAME_BYTES, AudioTrack.WRITE_BLOCKING)
                        }
                    } catch (_: Exception) {
                        runCatching { track.pause() }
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
