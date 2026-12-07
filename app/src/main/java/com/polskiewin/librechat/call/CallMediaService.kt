package com.polskiewin.librechat.call

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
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
    private var activeConversationId: String = ""
    private var audioConfigured = false
    private var savedAudioMode = AudioManager.MODE_NORMAL
    private var speakerEnabled = true

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_CALL -> {
                activeConversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Voice Call" }
                speakerEnabled = intent.getBooleanExtra(EXTRA_SPEAKER_ON, true)
                configureVoipAudio(enable = true, speakerOn = speakerEnabled)
                promoteForeground(
                    title = "In call: $title",
                    withScreenShare = false
                )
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
                        title = "Encrypted call & screen share active",
                        withScreenShare = true
                    )
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(resultCode, resultData)
                    if (projection != null) {
                        encoder?.stop()
                        val dm = resources.displayMetrics
                        val dispW = dm.widthPixels.coerceAtLeast(320)
                        val dispH = dm.heightPixels.coerceAtLeast(320)
                        val (targetW, targetH) = if (dispW <= dispH) {
                            val w = 720
                            val h = ((w.toFloat() / dispW) * dispH).toInt().coerceIn(720, 1280)
                            w to (h - (h % 16))
                        } else {
                            val h = 720
                            val w = ((h.toFloat() / dispH) * dispW).toInt().coerceIn(720, 1280)
                            (w - (w % 16)) to h
                        }
                        val conv = activeConversationId
                        encoder = ScreenShareEncoder(
                            rawWidth = targetW,
                            rawHeight = targetH,
                            densityDpi = dm.densityDpi,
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
                            LibreChatNative.setScreenSharingState(true)
                        }
                    }
                }
            }

            ACTION_STOP_SCREEN_SHARE -> {
                stopScreenShareOnly()
            }

            ACTION_STOP_ALL -> {
                stopScreenShareOnly()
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
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (speakerOn) {
                        val speaker = am.availableCommunicationDevices
                            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        if (speaker != null) {
                            am.setCommunicationDevice(speaker)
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
                            am.setCommunicationDevice(earpiece)
                        } else {
                            am.clearCommunicationDevice()
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = speakerOn
                }
            } else if (audioConfigured) {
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
