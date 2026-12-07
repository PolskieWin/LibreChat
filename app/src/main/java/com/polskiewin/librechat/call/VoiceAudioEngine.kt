package com.polskiewin.librechat.call

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.polskiewin.librechat.nativebridge.LibreChatNative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Dedicated foreground-service VoIP audio engine using Android AudioRecord (with hardware AEC/NS/AGC)
 * and low-latency AudioTrack, feeding/draining 48 kHz mono PCM16 frames directly through Rust Opus.
 */
class VoiceAudioEngine {
    companion object {
        private const val TARGET_RATE = 48_000
        private const val TARGET_FRAME_SAMPLES = 960 // 20 ms at 48 kHz
        private const val FALLBACK_RATE = 16_000
        private const val FALLBACK_FRAME_SAMPLES = 320 // 20 ms at 16 kHz

        private val _liveMicLevel = MutableStateFlow(0f)
        val liveMicLevel: StateFlow<Float> = _liveMicLevel.asStateFlow()
    }

    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null
    private var playoutThread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        _liveMicLevel.value = 0f

        captureThread = thread(start = true, name = "librechat-voice-cap") {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            runCaptureLoop()
        }
        playoutThread = thread(start = true, name = "librechat-voice-play") {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            runPlayoutLoop()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { captureThread?.join(400) }
        runCatching { playoutThread?.join(400) }
        captureThread = null
        playoutThread = null
        _liveMicLevel.value = 0f
    }

    private fun runCaptureLoop() {
        val pcm48k = ShortArray(TARGET_FRAME_SAMPLES)
        var lastMeterMs = 0L

        while (running.get()) {
            val opened = openBestAudioRecord()
            if (opened == null) {
                Thread.sleep(200)
                continue
            }
            val (record, sampleRate) = opened
            val readFrameLen = if (sampleRate == TARGET_RATE) TARGET_FRAME_SAMPLES else FALLBACK_FRAME_SAMPLES
            val readBuf = ShortArray(readFrameLen)
            val effects = attachCaptureEffects(record.audioSessionId)

            try {
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Thread.sleep(150)
                    continue
                }
                while (running.get()) {
                    var filled = 0
                    var failed = false
                    while (filled < readFrameLen && running.get()) {
                        val n = record.read(readBuf, filled, readFrameLen - filled, AudioRecord.READ_BLOCKING)
                        if (n <= 0) {
                            failed = true
                            break
                        }
                        filled += n
                    }
                    if (failed || !running.get()) break

                    val outFrame = if (sampleRate == TARGET_RATE) {
                        readBuf
                    } else {
                        upsample16kTo48k(readBuf, pcm48k)
                        pcm48k
                    }
                    val rms = LibreChatNative.pushVoicePcmFrame(outFrame, TARGET_FRAME_SAMPLES)
                    val now = System.currentTimeMillis()
                    if (now - lastMeterMs >= 40L) {
                        lastMeterMs = now
                        _liveMicLevel.value = rms
                    }
                }
            } catch (_: Throwable) {
                Thread.sleep(120)
            } finally {
                effects.forEach { it() }
                runCatching { record.stop() }
                runCatching { record.release() }
            }
        }
    }

    private fun runPlayoutLoop() {
        val playBuf = ShortArray(TARGET_FRAME_SAMPLES)
        while (running.get()) {
            val track = openBestAudioTrack()
            if (track == null) {
                Thread.sleep(200)
                continue
            }
            try {
                track.play()
                while (running.get()) {
                    LibreChatNative.popVoicePcmFrame(playBuf, TARGET_FRAME_SAMPLES)
                    var offset = 0
                    var failed = false
                    while (offset < TARGET_FRAME_SAMPLES && running.get()) {
                        val written = track.write(
                            playBuf,
                            offset,
                            TARGET_FRAME_SAMPLES - offset,
                            AudioTrack.WRITE_BLOCKING
                        )
                        if (written < 0) {
                            failed = true
                            break
                        }
                        offset += written
                    }
                    if (failed) break
                }
            } catch (_: Throwable) {
                Thread.sleep(120)
            } finally {
                runCatching {
                    track.pause()
                    track.flush()
                    track.stop()
                    track.release()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(): Pair<AudioRecord, Int>? {
        val candidates = listOf(
            TARGET_RATE to MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            TARGET_RATE to MediaRecorder.AudioSource.VOICE_RECOGNITION,
            TARGET_RATE to MediaRecorder.AudioSource.MIC,
            FALLBACK_RATE to MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            FALLBACK_RATE to MediaRecorder.AudioSource.MIC,
        )
        for ((rate, source) in candidates) {
            val minBytes = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBytes <= 0) continue
            val frameBytes = (rate / 50) * 2
            val bufBytes = maxOf(minBytes, frameBytes * 4)
            val rec = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufBytes)
                    .build()
            }.getOrNull() ?: continue

            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec to rate
            }
            runCatching { rec.release() }
        }
        return null
    }

    private fun openBestAudioTrack(): AudioTrack? {
        val minBytes = AudioTrack.getMinBufferSize(
            TARGET_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return null
        val bufBytes = maxOf(minBytes, TARGET_FRAME_SAMPLES * 2 * 4)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(TARGET_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        for (perfMode in listOf(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY, AudioTrack.PERFORMANCE_MODE_NONE)) {
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(perfMode)
                    .setBufferSizeInBytes(bufBytes)
                    .build()
            }.getOrNull() ?: continue
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                return track
            }
            runCatching { track.release() }
        }
        return null
    }

    private fun attachCaptureEffects(sessionId: Int): List<() -> Unit> {
        val cleanups = mutableListOf<() -> Unit>()
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                AcousticEchoCanceler.create(sessionId)?.let { aec ->
                    aec.enabled = true
                    cleanups += { runCatching { aec.release() } }
                }
            }
        }
        if (NoiseSuppressor.isAvailable()) {
            runCatching {
                NoiseSuppressor.create(sessionId)?.let { ns ->
                    ns.enabled = true
                    cleanups += { runCatching { ns.release() } }
                }
            }
        }
        if (AutomaticGainControl.isAvailable()) {
            runCatching {
                AutomaticGainControl.create(sessionId)?.let { agc ->
                    agc.enabled = true
                    cleanups += { runCatching { agc.release() } }
                }
            }
        }
        return cleanups
    }

    private fun upsample16kTo48k(src: ShortArray, dst: ShortArray) {
        val n = src.size
        for (i in 0 until n) {
            val s0 = src[i].toInt()
            val s1 = src[(i + 1).coerceAtMost(n - 1)].toInt()
            val base = i * 3
            dst[base] = s0.toShort()
            dst[base + 1] = (((s0 * 2) + s1) / 3).toShort()
            dst[base + 2] = ((s0 + (s1 * 2)) / 3).toShort()
        }
    }
}
