package com.polskiewin.librechat.util

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.provider.Settings

object GamePresenceDetector {
    private const val PREFS_NAME = "librechat_presence_prefs"
    private const val KEY_AUTO_DETECT_GAME = "auto_detect_game"

    private val KNOWN_GAME_PACKAGES: Map<String, String> = mapOf(
        "com.robtopx.geometryjump" to "Geometry Dash",
        "com.robtopx.geometryjumplite" to "Geometry Dash",
        "com.geode.launcher" to "Geometry Dash (Geode)",
        "com.mojang.minecraftpe" to "Minecraft",
        "com.polskiewin.librelauncher" to "Minecraft (LibreLauncher)",
        "sh.ppy.osulazer" to "osu!lazer",
        "com.innersloth.spacemafia" to "Among Us",
        "com.roblox.client" to "Roblox",
        "com.supercell.brawlstars" to "Brawl Stars",
        "com.supercell.clashroyale" to "Clash Royale",
        "com.miHoYo.GenshinImpact" to "Genshin Impact",
        "com.HoYoverse.hkrpgoversea" to "Honkai: Star Rail",
        "com.riotgames.league.wildrift" to "Wild Rift",
        "com.activision.callofduty.shooter" to "Call of Duty Mobile",
        "com.tencent.ig" to "PUBG Mobile",
    )

    fun isOptInEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_DETECT_GAME, false)
    }

    fun setOptInEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_DETECT_GAME, enabled)
            .apply()
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    fun openUsageAccessSettings(context: Context): Boolean {
        return runCatching {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Returns the foreground game name only when the user explicitly opted in AND granted Usage Access.
     * Never throws or prompts forcibly if permission is denied.
     */
    fun detectForegroundGame(context: Context): String? {
        if (!isOptInEnabled(context) || !hasUsageStatsPermission(context)) {
            return null
        }
        return runCatching {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 300_000L, now) ?: return null
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTs = 0L

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForeground = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                if (isForeground && event.timeStamp >= latestTs) {
                    val pkg = event.packageName
                    if (!pkg.isNullOrBlank() && pkg != context.packageName) {
                        latestPkg = pkg
                        latestTs = event.timeStamp
                    }
                }
            }

            val pkg = latestPkg ?: return null
            KNOWN_GAME_PACKAGES[pkg]?.let { return it }

            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            val isGameCategory = appInfo.category == ApplicationInfo.CATEGORY_GAME ||
                @Suppress("DEPRECATION")
                ((appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0)
            if (isGameCategory) {
                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
            } else {
                null
            }
        }.getOrNull()
    }
}
