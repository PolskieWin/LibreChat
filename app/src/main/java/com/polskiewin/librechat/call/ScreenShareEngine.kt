package com.polskiewin.librechat.call

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated H.264/VP8 screen capture encoder (MediaProjection -> VirtualDisplay -> MediaCodec)
 * and remote screen frame decoder (NAL buffer -> MediaCodec -> Surface) with zero-drop fullscreen surface switching.
 */
class ScreenShareEncoder(
    rawWidth: Int = 720,
    rawHeight: Int = 1280,
    private val densityDpi: Int = 320,
    private val fps: Int = 20,
    private val bitrateBps: Int = 1_200_000,
    private val onEncodedFrame: (codec: String, w: Int, h: Int, isKeyframe: Boolean, ptsUs: Long, directBuf: ByteBuffer, len: Int) -> Unit,
    private val onStopped: () -> Unit,
) {
    private val width: Int = (rawWidth - (rawWidth % 16)).coerceAtLeast(320)
    private val height: Int = (rawHeight - (rawHeight % 16)).coerceAtLeast(320)

    private val codecLock = Any()
    private var codec: MediaCodec? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var inputSurface: Surface? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var drainJob: Job? = null
    private val running = AtomicBoolean(false)
    private var activeMime = MediaFormat.MIMETYPE_VIDEO_AVC
    private var codecTag = "h264"

    fun start(mediaProjection: MediaProjection, scope: CoroutineScope) {
        if (!running.compareAndSet(false, true)) return
        projection = mediaProjection
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
                onStopped()
            }
        }
        projectionCallback = cb
        mediaProjection.registerCallback(cb, Handler(Looper.getMainLooper()))

        val encoder = createEncoderWithFallback()
        synchronized(codecLock) {
            codec = encoder
        }

        val format = MediaFormat.createVideoFormat(activeMime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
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

        requestSyncFrame(encoder)

        drainJob = scope.launch(Dispatchers.Default) {
            val info = MediaCodec.BufferInfo()
            var directFrame = ByteBuffer.allocateDirect(1024 * 1024)
            var csdConfig: ByteArray? = null
            var lastSyncRequestMs = System.currentTimeMillis()
            var sentInitialSync = false

            while (isActive && running.get()) {
                val outIndex = try {
                    encoder.dequeueOutputBuffer(info, 15_000L)
                } catch (_: IllegalStateException) {
                    break
                }
                if (outIndex >= 0) {
                    val outBuf = runCatching { encoder.getOutputBuffer(outIndex) }.getOrNull()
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
                            if (totalLen > directFrame.capacity() && totalLen <= 4 * 1024 * 1024) {
                                directFrame = ByteBuffer.allocateDirect(totalLen + 65536)
                            }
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
                    runCatching { encoder.releaseOutputBuffer(outIndex, false) }
                }

                val now = System.currentTimeMillis()
                if ((!sentInitialSync && now - lastSyncRequestMs > 300L) || (now - lastSyncRequestMs > 2000L)) {
                    sentInitialSync = true
                    lastSyncRequestMs = now
                    requestSyncFrame(encoder)
                }
            }
        }
    }

    private fun requestSyncFrame(encoder: MediaCodec) {
        runCatching {
            val b = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            encoder.setParameters(b)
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
        synchronized(codecLock) {
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { inputSurface?.release() }
            inputSurface = null
            runCatching {
                codec?.stop()
                codec?.release()
            }
            codec = null
        }
        val proj = projection
        projection = null
        val cb = projectionCallback
        projectionCallback = null
        if (proj != null) {
            if (cb != null) {
                runCatching { proj.unregisterCallback(cb) }
            }
            runCatching { proj.stop() }
        }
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

    private val codecLock = Any()
    private var decoder: MediaCodec? = null
    private var outputSurface: Surface? = null
    private var configuredMime: String = ""
    private var configuredW: Int = 0
    private var configuredH: Int = 0
    private var hasSeenKeyframe: Boolean = false
    private var latestKeyframe: QueuedFrame? = null
    private val queue = LinkedBlockingQueue<QueuedFrame>(12)
    private var workerJob: Job? = null
    private val running = AtomicBoolean(false)

    private val _videoSize = MutableStateFlow(0 to 0)
    val videoSize: StateFlow<Pair<Int, Int>> = _videoSize.asStateFlow()

    fun attachSurface(surface: Surface, scope: CoroutineScope) {
        if (!surface.isValid) return
        synchronized(codecLock) {
            val prevSurface = outputSurface
            outputSurface = surface
            val dec = decoder
            if (dec != null && prevSurface !== surface) {
                val switched = runCatching {
                    dec.setOutputSurface(surface)
                    true
                }.getOrDefault(false)
                if (!switched) {
                    releaseCodecLocked()
                }
            }
            if (!hasSeenKeyframe) {
                latestKeyframe?.let { kf ->
                    if (queue.isEmpty()) queue.offer(kf)
                }
            }
        }
        if (running.compareAndSet(false, true)) {
            workerJob = scope.launch(Dispatchers.Default) {
                val info = MediaCodec.BufferInfo()
                while (isActive && running.get()) {
                    val frame = queue.poll(40, TimeUnit.MILLISECONDS)
                    if (frame != null) {
                        if (frame.width > 0 && frame.height > 0 &&
                            _videoSize.value != (frame.width to frame.height)
                        ) {
                            _videoSize.value = frame.width to frame.height
                        }
                        feedFrame(frame)
                    }
                    drainOutput(info)
                }
            }
        }
    }

    /**
     * Unbind UI surface without tearing down decoder worker or losing stream continuity
     * when toggling between inline and fullscreen SurfaceViews.
     */
    fun detachSurface(surface: Surface) {
        synchronized(codecLock) {
            if (outputSurface === surface) {
                outputSurface = null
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
        if (bytes.isEmpty()) return
        val frame = QueuedFrame(codecTag, width, height, isKeyframe, ptsUs, bytes)
        if (isKeyframe) {
            latestKeyframe = frame
        }
        if (!running.get()) return
        if (queue.remainingCapacity() == 0) {
            val dropped = queue.poll()
            // Preserve keyframes when dropping stale delta frames under congestion.
            if (dropped != null && dropped.isKeyframe && !isKeyframe) {
                queue.offer(dropped)
                return
            }
        }
        queue.offer(frame)
    }

    private fun feedFrame(frame: QueuedFrame) {
        synchronized(codecLock) {
            val surface = outputSurface
            if (surface == null || !surface.isValid) {
                return
            }
            val mime = if (frame.codecTag == "vp8") {
                MediaFormat.MIMETYPE_VIDEO_VP8
            } else {
                MediaFormat.MIMETYPE_VIDEO_AVC
            }
            if (decoder == null || configuredMime != mime || configuredW != frame.width || configuredH != frame.height) {
                if (!frame.isKeyframe) {
                    // Wait for keyframe containing SPS/PPS before configuring hardware H.264 decoder.
                    return
                }
                if (!configureCodecLocked(surface, mime, frame.width, frame.height)) {
                    return
                }
                hasSeenKeyframe = false
            }

            if (!hasSeenKeyframe) {
                if (!frame.isKeyframe) return
                hasSeenKeyframe = true
            }

            val dec = decoder ?: return
            val queued = runCatching {
                val inIdx = dec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = dec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        val toWrite = minOf(frame.bytes.size, inBuf.capacity())
                        inBuf.put(frame.bytes, 0, toWrite)
                        val flags = if (frame.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        dec.queueInputBuffer(inIdx, 0, toWrite, frame.ptsUs, flags)
                    }
                }
                true
            }.getOrDefault(false)

            if (!queued) {
                releaseCodecLocked()
            }
        }
    }

    private fun drainOutput(info: MediaCodec.BufferInfo) {
        synchronized(codecLock) {
            val dec = decoder ?: return
            val hasValidSurface = outputSurface?.isValid == true
            runCatching {
                var outIdx = dec.dequeueOutputBuffer(info, 0L)
                while (outIdx >= 0) {
                    dec.releaseOutputBuffer(outIdx, hasValidSurface)
                    outIdx = dec.dequeueOutputBuffer(info, 0L)
                }
            }.onFailure {
                releaseCodecLocked()
            }
        }
    }

    private fun configureCodecLocked(surface: Surface, mime: String, width: Int, height: Int): Boolean {
        releaseCodecLocked()
        return runCatching {
            val dec = MediaCodec.createDecoderByType(mime)
            val fmt = MediaFormat.createVideoFormat(mime, width.coerceAtLeast(320), height.coerceAtLeast(240))
            dec.configure(fmt, surface, null, 0)
            dec.start()
            decoder = dec
            configuredMime = mime
            configuredW = width
            configuredH = height
            true
        }.getOrElse {
            releaseCodecLocked()
            false
        }
    }

    private fun releaseCodecLocked() {
        runCatching {
            decoder?.stop()
            decoder?.release()
        }
        decoder = null
        hasSeenKeyframe = false
    }

    fun stop() {
        running.set(false)
        workerJob?.cancel()
        workerJob = null
        queue.clear()
        synchronized(codecLock) {
            releaseCodecLocked()
            outputSurface = null
            latestKeyframe = null
        }
        _videoSize.value = 0 to 0
    }
}
