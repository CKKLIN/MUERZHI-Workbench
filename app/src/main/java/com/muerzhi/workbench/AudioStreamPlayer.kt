package com.muerzhi.workbench

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL

object AudioStreamPlayer {
    private const val SAMPLE_RATE = 24000
    private const val BLOCK_BYTES = 260
    private const val BLOCK_SAMPLES = 513

    private val INDEX_TABLE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)
    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
        73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449,
        494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272,
        2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
        10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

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
            var conn: HttpURLConnection? = null
            var track: AudioTrack? = null
            try {
                val url = URL("$cleanBase/api/mobile/audio/stream")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 15000
                    setRequestProperty("Authorization", "Bearer ${token.trim()}")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    onError("音频流连接失败 ($code)")
                    return@launch
                }

                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(BLOCK_SAMPLES * 4)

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
                    .build()
                track.play()

                val input = BufferedInputStream(conn.inputStream, 8192)
                val block = ByteArray(BLOCK_BYTES)
                val pcm = ShortArray(BLOCK_SAMPLES)

                while (isActive) {
                    var offset = 0
                    while (offset < BLOCK_BYTES) {
                        val read = input.read(block, offset, BLOCK_BYTES - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    if (offset < BLOCK_BYTES) break

                    decodeImaBlock(block, pcm)
                    track.write(pcm, 0, BLOCK_SAMPLES)
                }
            } catch (e: Exception) {
                if (isActive) {
                    onError(e.localizedMessage ?: "音频流中断")
                }
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                runCatching { conn?.disconnect() }
                onStopped()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun decodeImaBlock(block: ByteArray, out: ShortArray) {
        val lo = block[0].toInt() and 0xFF
        val hi = block[1].toInt()
        var predictor = ((hi shl 8) or lo).toShort().toInt()
        var idx = (block[2].toInt() and 0xFF).coerceIn(0, 88)

        out[0] = predictor.toShort()
        var outIdx = 1
        for (byteIdx in 4 until BLOCK_BYTES) {
            val b = block[byteIdx].toInt() and 0xFF
            for (shift in intArrayOf(0, 4)) {
                val code = (b ushr shift) and 0x0F
                val step = STEP_TABLE[idx]
                var diff = step shr 3
                if ((code and 4) != 0) diff += step
                if ((code and 2) != 0) diff += (step shr 1)
                if ((code and 1) != 0) diff += (step shr 2)
                predictor = if ((code and 8) != 0) predictor - diff else predictor + diff
                predictor = predictor.coerceIn(-32768, 32767)
                idx = (idx + INDEX_TABLE[code]).coerceIn(0, 88)
                out[outIdx++] = predictor.toShort()
            }
        }
    }
}
