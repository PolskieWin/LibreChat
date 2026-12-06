package com.polskiewin.librechat.call

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated H.264/VP8 screen capture encoder (MediaProjection -> VirtualDisplay -> MediaCodec)
 * and remote screen frame decoder (NAL buffer -> MediaCodec -> Surface).
 */
class ScreenShareEncoder(
    private val width: Int = 720,
    private val height: Int = 1280,
    private val densityDpi: Int = 320,
    private val fps: Int = 24,
    private val bitrateBps: Int = 1_800_000,
    private val onEncodedFrame: (codec: String, w: Int, h: Int, isKeyframe: Boolean, ptsUs: Long, directBuf: ByteBuffer, len: Int) -> Unit,
    private val onStopped: () -> Unit,
) {
    private var codec: MediaCodec? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var inputSurface: Surface? = null
    private var projection: MediaProjection? = null
    private var drainJob: Job? = null
    private val running = AtomicBoolean(false)
    private var activeMime = MediaFormat.MIMETYPE_VIDEO_AVC
    private var codecTag = "h264"

    fun start(mediaProjection: MediaProjection, scope: CoroutineScope) {
        if (!running.compareAndSet(false, true)) return
        projection = mediaProjection
        mediaProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
                onStopped()
            }
        }, null)

        val encoder = createEncoderWithFallback()
        codec = encoder

        val format = MediaFormat.createVideoFormat(activeMime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        inputSurface = surface
        encoder.start()

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "LibreChatScreenShare",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null
        )

        drainJob = scope.launch(Dispatchers.Default) {
            val info = MediaCodec.BufferInfo()
            val directFrame = ByteBuffer.allocateDirect(512 * 1024)
            var csdConfig: ByteArray? = null
            var lastSyncRequestMs = 0L

            while (isActive && running.get()) {
                val outIndex = try {
                    encoder.dequeueOutputBuffer(info, 15_000L)
                } catch (_: IllegalStateException) {
                    break
                }
                if (outIndex >= 0) {
                    val outBuf = encoder.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)

                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isKeyframe = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0

                        if (isConfig) {
                            csdConfig = ByteArray(info.size).also { outBuf.get(it) }
                        } else {
                            val cfg = csdConfig
                            val prefixLen = if (isKeyframe && cfg != null) cfg.size else 0
                            val totalLen = prefixLen + info.size
                            if (totalLen <= directFrame.capacity()) {
                                directFrame.clear()
                                if (cfg != null && isKeyframe) {
                                    directFrame.put(cfg)
                                }
                                directFrame.put(outBuf)
                                directFrame.flip()
                                onEncodedFrame(
                                    codecTag,
                                    width,
                                    height,
                                    isKeyframe,
                                    info.presentationTimeUs,
                                    directFrame,
                                    totalLen
                                )
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                }

                val now = System.currentTimeMillis()
                if (now - lastSyncRequestMs > 4000L) {
                    lastSyncRequestMs = now
                    runCatching {
                        val b = Bundle().apply {
                            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                        }
                        encoder.setParameters(b)
                    }
                }
            }
        }
    }

    private fun createEncoderWithFallback(): MediaCodec {
        return try {
            activeMime = MediaFormat.MIMETYPE_VIDEO_AVC
            codecTag = "h264"
            MediaCodec.createEncoderByType(activeMime)
        } catch (_: Throwable) {
            activeMime = MediaFormat.MIMETYPE_VIDEO_VP8
            codecTag = "vp8"
            MediaCodec.createEncoderByType(activeMime)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        drainJob?.cancel()
        drainJob = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        runCatching {
            codec?.stop()
            codec?.release()
        }
        codec = null
        runCatching { projection?.stop() }
        projection = null
    }
}

class ScreenShareDecoder {
    private data class QueuedFrame(
        val codecTag: String,
        val width: Int,
        val height: Int,
        val isKeyframe: Boolean,
        val ptsUs: Long,
        val bytes: ByteArray
    )

    private var decoder: MediaCodec? = null
    private var outputSurface: Surface? = null
    private var configuredMime: String = ""
    private var configuredW: Int = 0
    private var configuredH: Int = 0
    private val queue = LinkedBlockingQueue<QueuedFrame>(16)
    private var workerJob: Job? = null
    private val running = AtomicBoolean(false)

    fun attachSurface(surface: Surface, scope: CoroutineScope) {
        outputSurface = surface
        if (running.compareAndSet(false, true)) {
            workerJob = scope.launch(Dispatchers.Default) {
                val info = MediaCodec.BufferInfo()
                while (isActive && running.get()) {
                    val frame = queue.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (frame != null) {
                        ensureConfigured(frame)
                        val dec = decoder ?: continue
                        val inIdx = runCatching { dec.dequeueInputBuffer(10_000L) }.getOrDefault(-1)
                        if (inIdx >= 0) {
                            val inBuf = dec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val toWrite = minOf(frame.bytes.size, inBuf.capacity())
                                inBuf.put(frame.bytes, 0, toWrite)
                                val flags = if (frame.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                                runCatching {
                                    dec.queueInputBuffer(inIdx, 0, toWrite, frame.ptsUs, flags)
                                }
                            }
                        }
                    }
                    val dec = decoder ?: continue
                    var outIdx = runCatching { dec.dequeueOutputBuffer(info, 0L) }.getOrDefault(-1)
                    while (outIdx >= 0) {
                        dec.releaseOutputBuffer(outIdx, true)
                        outIdx = runCatching { dec.dequeueOutputBuffer(info, 0L) }.getOrDefault(-1)
                    }
                }
            }
        }
    }

    fun submitFrame(
        codecTag: String,
        width: Int,
        height: Int,
        isKeyframe: Boolean,
        ptsUs: Long,
        bytes: ByteArray
    ) {
        if (!running.get()) return
        if (queue.remainingCapacity() == 0) {
            queue.poll()
        }
        queue.offer(QueuedFrame(codecTag, width, height, isKeyframe, ptsUs, bytes))
    }

    private fun ensureConfigured(frame: QueuedFrame) {
        val surface = outputSurface ?: return
        val mime = if (frame.codecTag == "vp8") {
            MediaFormat.MIMETYPE_VIDEO_VP8
        } else {
            MediaFormat.MIMETYPE_VIDEO_AVC
        }
        if (decoder != null && configuredMime == mime && configuredW == frame.width && configuredH == frame.height) {
            return
        }
        releaseCodecOnly()
        runCatching {
            val dec = MediaCodec.createDecoderByType(mime)
            val fmt = MediaFormat.createVideoFormat(mime, frame.width.coerceAtLeast(320), frame.height.coerceAtLeast(240))
            dec.configure(fmt, surface, null, 0)
            dec.start()
            decoder = dec
            configuredMime = mime
            configuredW = frame.width
            configuredH = frame.height
        }
    }

    private fun releaseCodecOnly() {
        runCatching {
            decoder?.stop()
            decoder?.release()
        }
        decoder = null
    }

    fun stop() {
        running.set(false)
        workerJob?.cancel()
        workerJob = null
        queue.clear()
        releaseCodecOnly()
        outputSurface = null
    }
}
