package com.polskiewin.librechat

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.polskiewin.librechat.ui.theme.LibreThemeManager
import com.polskiewin.librechat.util.AppFileLogger

class LibreChatApplication : Application() {
    override fun onCreate() {
        AppFileLogger.init(applicationContext)
        LibreThemeManager.installUncaughtExceptionGuard(applicationContext)
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val callChannel = NotificationChannel(
                CHANNEL_CALLS,
                "Active P2P Voice & Screen Share",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing encrypted voice call and screen share notification"
            }
            nm.createNotificationChannel(callChannel)
        }
    }

    companion object {
        const val CHANNEL_CALLS = "librechat_calls"
    }
}
