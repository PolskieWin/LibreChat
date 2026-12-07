package com.polskiewin.librechat.call

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.polskiewin.librechat.LibreChatApplication
import com.polskiewin.librechat.MainActivity
import com.polskiewin.librechat.R
import com.polskiewin.librechat.nativebridge.LibreChatNative
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class CallMediaService : Service() {
    inner class LocalBinder : Binder() {
        fun service(): CallMediaService = this@CallMediaService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var encoder: ScreenShareEncoder? = null
    private var voiceAudioEngine: VoiceAudioEngine? = null
    private var activeConversationId: String = ""
    private var audioConfigured = false
    private var savedAudioMode = AudioManager.MODE_NORMAL
    private var audioFocusRequest: AudioFocusRequest? = null
    private var speakerEnabled = true

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                activeConversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Voice Call" }
                speakerEnabled = intent.getBooleanExtra(EXTRA_SPEAKER_ON, true)
                // Promote microphone foreground service and configure VoIP audio mode BEFORE opening AudioRecord.
                promoteForeground(
                    title = "In call: $title",
                    withScreenShare = encoder != null
                )
                configureVoipAudio(enable = true, speakerOn = speakerEnabled)
                if (voiceAudioEngine == null) {
                    voiceAudioEngine = VoiceAudioEngine().also { it.start() }
                }
            }

            ACTION_TOGGLE_SPEAKER -> {
                speakerEnabled = intent.getBooleanExtra(EXTRA_SPEAKER_ON, !speakerEnabled)
                configureVoipAudio(enable = true, speakerOn = speakerEnabled)
            }

            ACTION_START_SCREEN_SHARE -> {
                val convId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty()
                if (convId.isNotBlank()) activeConversationId = convId
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    promoteForeground(
                        title = "Encrypted call & HD screen share active",
                        withScreenShare = true
                    )
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(resultCode, resultData)
                    if (projection != null) {
                        encoder?.stop()
                        val dm = resources.displayMetrics
                        val dispW = dm.widthPixels.coerceAtLeast(320)
                        val dispH = dm.heightPixels.coerceAtLeast(320)
                        val shortCap = minOf(minOf(dispW, dispH), 960)
                        val (targetW, targetH) = if (dispW <= dispH) {
                            val w = (shortCap - (shortCap % 16)).coerceAtLeast(320)
                            val rawH = ((w.toLong() * dispH) / dispW).toInt().coerceAtMost(2160)
                            val h = (rawH - (rawH % 16)).coerceAtLeast(320)
                            w to h
                        } else {
                            val h = (shortCap - (shortCap % 16)).coerceAtLeast(320)
                            val rawW = ((h.toLong() * dispW) / dispH).toInt().coerceAtMost(2160)
                            val w = (rawW - (rawW % 16)).coerceAtLeast(320)
                            w to h
                        }
                        val targetBitrate = ((targetW.toLong() * targetH * 22L) / 10L)
                            .coerceIn(2_500_000L, 5_500_000L)
                            .toInt()
                        val conv = activeConversationId
                        LibreChatNative.setScreenSharingState(true)
                        encoder = ScreenShareEncoder(
                            rawWidth = targetW,
                            rawHeight = targetH,
                            densityDpi = dm.densityDpi,
                            fps = 30,
                            bitrateBps = targetBitrate,
                            onEncodedFrame = { codec, w, h, keyframe, ptsUs, buf, len ->
                                LibreChatNative.sendScreenShareFrame(
                                    conv,
                                    codec,
                                    w,
                                    h,
                                    keyframe,
                                    ptsUs,
                                    buf,
                                    len
                                )
                            },
                            onStopped = {
                                stopScreenShareOnly()
                            }
                        ).also {
                            it.start(projection, serviceScope)
                        }
                    }
                }
            }

            ACTION_STOP_SCREEN_SHARE -> {
                stopScreenShareOnly()
            }

            ACTION_STOP_ALL -> {
                stopScreenShareOnly()
                voiceAudioEngine?.stop()
                voiceAudioEngine = null
                configureVoipAudio(enable = false, speakerOn = false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun configureVoipAudio(enable: Boolean, speakerOn: Boolean) {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (enable) {
                if (!audioConfigured) {
                    savedAudioMode = am.mode
                    audioConfigured = true
                }
                if (audioFocusRequest == null) {
                    val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .build()
                    audioFocusRequest = req
                    am.requestAudioFocus(req)
                }
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                runCatching { am.isMicrophoneMute = false }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    var routed = false
                    if (speakerOn) {
                        val speaker = am.availableCommunicationDevices
                            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        if (speaker != null) {
                            routed = am.setCommunicationDevice(speaker)
                        }
                    } else {
                        val earpiece = am.availableCommunicationDevices
                            .firstOrNull {
                                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                                    it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                            }
                        if (earpiece != null) {
                            routed = am.setCommunicationDevice(earpiece)
                        } else {
                            am.clearCommunicationDevice()
                            routed = true
                        }
                    }
                    if (!routed) {
                        @Suppress("DEPRECATION")
                        am.isSpeakerphoneOn = speakerOn
                    }
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = speakerOn
                }
            } else if (audioConfigured) {
                audioFocusRequest?.let { req ->
                    runCatching { am.abandonAudioFocusRequest(req) }
                }
                audioFocusRequest = null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    am.clearCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = false
                }
                am.mode = savedAudioMode
                audioConfigured = false
            }
        }
    }

    fun stopScreenShareOnly() {
        encoder?.stop()
        encoder = null
        runCatching { LibreChatNative.setScreenSharingState(false) }
        if (activeConversationId.isNotBlank()) {
            promoteForeground(title = "Encrypted voice call active", withScreenShare = false)
        }
    }

    private fun promoteForeground(title: String, withScreenShare: Boolean) {
        val notification = buildNotification(title)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (withScreenShare && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, LibreChatApplication.CHANNEL_CALLS)
            .setContentTitle("LibreChat P2P")
            .setContentText(content)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    override fun onDestroy() {
        encoder?.stop()
        encoder = null
        voiceAudioEngine?.stop()
        voiceAudioEngine = null
        configureVoipAudio(enable = false, speakerOn = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 7071
        const val ACTION_START_CALL = "com.polskiewin.librechat.START_CALL"
        const val ACTION_TOGGLE_SPEAKER = "com.polskiewin.librechat.TOGGLE_SPEAKER"
        const val ACTION_START_SCREEN_SHARE = "com.polskiewin.librechat.START_SCREEN_SHARE"
        const val ACTION_STOP_SCREEN_SHARE = "com.polskiewin.librechat.STOP_SCREEN_SHARE"
        const val ACTION_STOP_ALL = "com.polskiewin.librechat.STOP_ALL"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SPEAKER_ON = "speaker_on"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}
