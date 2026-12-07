package com.polskiewin.librechat.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import com.polskiewin.librechat.util.AppFileLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest

@Serializable
data class LibreThemeJson(
    val name: String? = null,
    val primary: String? = null,
    @SerialName("on_primary") val onPrimary: String? = null,
    @SerialName("primary_container") val primaryContainer: String? = null,
    @SerialName("on_primary_container") val onPrimaryContainer: String? = null,
    val secondary: String? = null,
    @SerialName("on_secondary") val onSecondary: String? = null,
    @SerialName("secondary_container") val secondaryContainer: String? = null,
    @SerialName("on_secondary_container") val onSecondaryContainer: String? = null,
    val tertiary: String? = null,
    @SerialName("on_tertiary") val onTertiary: String? = null,
    @SerialName("tertiary_container") val tertiaryContainer: String? = null,
    @SerialName("on_tertiary_container") val onTertiaryContainer: String? = null,
    val background: String? = null,
    @SerialName("on_background") val onBackground: String? = null,
    val surface: String? = null,
    @SerialName("on_surface") val onSurface: String? = null,
    @SerialName("surface_container") val surfaceContainer: String? = null,
    @SerialName("surface_container_high") val surfaceContainerHigh: String? = null,
    @SerialName("surface_container_highest") val surfaceContainerHighest: String? = null,
    val outline: String? = null,
    @SerialName("radius_small_dp") val radiusSmallDp: Float? = null,
    @SerialName("radius_medium_dp") val radiusMediumDp: Float? = null,
    @SerialName("radius_large_dp") val radiusLargeDp: Float? = null,
    @SerialName("font_scale") val fontScale: Float? = null,
    @SerialName("body_font_file") val bodyFontFile: String? = null,
    @SerialName("mono_font_file") val monoFontFile: String? = null,
    @SerialName("wallpaper_file") val wallpaperFile: String? = null,
    @SerialName("icon_file") val iconFile: String? = null,
    @SerialName("wallpaper_alpha") val wallpaperAlpha: Float? = null,
)

@Immutable
data class LibreThemeSpec(
    val name: String = "LibreCord Obsidian Expressive",
    val isCustom: Boolean = false,
    val sourceLabel: String = "Built-in Material 3 Expressive",
    val primary: Color = Color(0xFFD2BCFF),
    val onPrimary: Color = Color(0xFF391D72),
    val primaryContainer: Color = Color(0xFF51348B),
    val onPrimaryContainer: Color = Color(0xFFEBDDFF),
    val secondary: Color = Color(0xFFCFC2DE),
    val onSecondary: Color = Color(0xFF352D43),
    val secondaryContainer: Color = Color(0xFF4C435A),
    val onSecondaryContainer: Color = Color(0xFFEBDFF9),
    val tertiary: Color = Color(0xFF8BE2C6),
    val onTertiary: Color = Color(0xFF00382B),
    val tertiaryContainer: Color = Color(0xFF005140),
    val onTertiaryContainer: Color = Color(0xFFA7FFE2),
    val background: Color = Color(0xFF0F0D14),
    val onBackground: Color = Color(0xFFE7E0EC),
    val surface: Color = Color(0xFF121018),
    val onSurface: Color = Color(0xFFE7E0EC),
    val surfaceContainer: Color = Color(0xFF1D1A26),
    val surfaceContainerHigh: Color = Color(0xFF282433),
    val surfaceContainerHighest: Color = Color(0xFF342E41),
    val outline: Color = Color(0xFF938E9E),
    val radiusSmallDp: Float = 14f,
    val radiusMediumDp: Float = 22f,
    val radiusLargeDp: Float = 28f,
    val fontScale: Float = 1.0f,
    val bodyFontFamily: FontFamily = FontFamily.SansSerif,
    val monoFontFamily: FontFamily = FontFamily.Monospace,
    val wallpaperPath: String? = null,
    val iconPath: String? = null,
    val wallpaperAlpha: Float = 0.25f,
    val reduceAnimations: Boolean = false,
    val safeModeRecovered: Boolean = false,
    val securityWarnings: List<String> = emptyList(),
) {
    companion object {
        val Default = LibreThemeSpec()
    }
}

internal data class SafeModeDecision(
    val enterSafeMode: Boolean,
    val updatedCrashCount: Int,
)

object LibreThemeManager {
    private const val PREFS_NAME = "librechat_theme_prefs"
    private const val PREF_ACTIVE_PATH = "active_theme_path"
    private const val PREF_ACTIVE_URI = "active_theme_uri"
    private const val PREF_REDUCE_ANIMATIONS = "reduce_animations"
    private const val PREF_THEME_APPLYING = "theme_applying_in_progress"
    private const val PREF_CRASH_COUNT = "theme_crash_count"
    private const val PREF_SAFE_MODE_ACTIVE = "theme_safe_mode_active"
    private const val PREF_SAFE_MODE_REASON = "theme_safe_mode_reason"

    const val MAX_THEME_JSON_BYTES = 512 * 1024
    const val MAX_THEME_ASSET_BYTES = 10L * 1024L * 1024L
    const val MAX_THEME_IMAGE_DIMENSION = 4096
    private const val TARGET_WALLPAPER_MAX_DIM = 1920
    private const val TARGET_ICON_MAX_DIM = 512

    private val strictJson = Json {
        ignoreUnknownKeys = true
        isLenient = false
        coerceInputValues = false
    }

    private val _themeSpec = MutableStateFlow(LibreThemeSpec.Default)
    val themeSpec: StateFlow<LibreThemeSpec> = _themeSpec.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Volatile
    private var crashGuardInstalled = false

    fun allowedThemesDir(context: Context): File =
        File(context.filesDir, "themes").apply { mkdirs() }

    fun isPathInsideThemesSandbox(context: Context, path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return isFileInsideDirectory(File(path), allowedThemesDir(context))
    }

    /**
     * Installs a chained JVM uncaught exception handler that clears broken custom themes
     * synchronously if a crash happens during theme load or UI rendering.
     */
    fun installUncaughtExceptionGuard(context: Context) {
        if (crashGuardInstalled) return
        val appContext = context.applicationContext
        synchronized(this) {
            if (crashGuardInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                AppFileLogger.logCrashSync(thread.name, throwable)
                runCatching {
                    val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val applying = prefs.getBoolean(PREF_THEME_APPLYING, false)
                    val customActive = _themeSpec.value.isCustom ||
                        !prefs.getString(PREF_ACTIVE_PATH, null).isNullOrBlank() ||
                        !prefs.getString(PREF_ACTIVE_URI, null).isNullOrBlank()
                    if (applying || customActive) {
                        val nextCrashes = prefs.getInt(PREF_CRASH_COUNT, 0) + 1
                        prefs.edit()
                            .remove(PREF_ACTIVE_PATH)
                            .remove(PREF_ACTIVE_URI)
                            .putBoolean(PREF_THEME_APPLYING, false)
                            .putBoolean(PREF_SAFE_MODE_ACTIVE, true)
                            .putInt(PREF_CRASH_COUNT, nextCrashes)
                            .putString(
                                PREF_SAFE_MODE_REASON,
                                throwable.javaClass.simpleName + (throwable.message?.let { ": $it" } ?: "")
                            )
                            .commit()
                    }
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashGuardInstalled = true
        }
    }

    internal fun evaluateCrashRecovery(
        applyingInProgress: Boolean,
        priorCrashCount: Int,
        safeModePending: Boolean = false,
    ): SafeModeDecision {
        return if (applyingInProgress || safeModePending) {
            SafeModeDecision(enterSafeMode = true, updatedCrashCount = priorCrashCount + 1)
        } else {
            SafeModeDecision(enterSafeMode = false, updatedCrashCount = priorCrashCount)
        }
    }

    fun init(context: Context) {
        installUncaughtExceptionGuard(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val reduceAnim = prefs.getBoolean(PREF_REDUCE_ANIMATIONS, false)
        val applying = prefs.getBoolean(PREF_THEME_APPLYING, false)
        val safePending = prefs.getBoolean(PREF_SAFE_MODE_ACTIVE, false)
        val priorCrashes = prefs.getInt(PREF_CRASH_COUNT, 0)
        val decision = evaluateCrashRecovery(applying, priorCrashes, safePending)

        if (decision.enterSafeMode) {
            val storedReason = prefs.getString(PREF_SAFE_MODE_REASON, null)
            prefs.edit()
                .remove(PREF_ACTIVE_PATH)
                .remove(PREF_ACTIVE_URI)
                .putBoolean(PREF_THEME_APPLYING, false)
                .putBoolean(PREF_SAFE_MODE_ACTIVE, false)
                .putInt(PREF_CRASH_COUNT, decision.updatedCrashCount)
                .remove(PREF_SAFE_MODE_REASON)
                .commit()
            val notice = buildString {
                append("Safe mode activated: previous custom theme caused a crash and was reset to default.")
                if (!storedReason.isNullOrBlank()) {
                    append(" (").append(storedReason.take(120)).append(")")
                }
            }
            _lastError.value = notice
            AppFileLogger.w("Theme", notice)
            _themeSpec.value = LibreThemeSpec.Default.copy(
                reduceAnimations = reduceAnim,
                safeModeRecovered = true,
                securityWarnings = listOf(notice),
            )
            return
        }

        val savedPath = prefs.getString(PREF_ACTIVE_PATH, null)
        val savedUri = prefs.getString(PREF_ACTIVE_URI, null)
        val themesRoot = allowedThemesDir(context)

        when {
            !savedPath.isNullOrBlank() -> {
                val targetFile = File(savedPath)
                if (isFileInsideDirectory(targetFile, themesRoot) && targetFile.exists()) {
                    loadFromFile(context, targetFile)
                } else {
                    prefs.edit().remove(PREF_ACTIVE_PATH).remove(PREF_ACTIVE_URI).commit()
                    _themeSpec.value = LibreThemeSpec.Default.copy(reduceAnimations = reduceAnim)
                    if (!isFileInsideDirectory(targetFile, themesRoot)) {
                        _lastError.value = "Blocked theme path outside sandbox and reset to default."
                    }
                }
            }
            !savedUri.isNullOrBlank() -> {
                val importedFallback = File(themesRoot, "imported/theme.json")
                if (importedFallback.exists()) {
                    loadFromFile(context, importedFallback, persistedUri = savedUri)
                } else {
                    loadFromUri(context, Uri.parse(savedUri))
                }
            }
            else -> {
                _themeSpec.value = LibreThemeSpec.Default.copy(reduceAnimations = reduceAnim)
            }
        }
        _themeSpec.value = _themeSpec.value.copy(reduceAnimations = reduceAnim)
    }

    fun markThemeRenderedCleanly(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(PREF_THEME_APPLYING, false)) {
            prefs.edit()
                .putBoolean(PREF_THEME_APPLYING, false)
                .putInt(PREF_CRASH_COUNT, 0)
                .commit()
        }
    }

    fun setReduceAnimations(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_REDUCE_ANIMATIONS, enabled)
            .apply()
        _themeSpec.value = _themeSpec.value.copy(reduceAnimations = enabled)
    }

    fun getStarterTemplateJson(context: Context): String {
        return runCatching {
            context.assets.open("theme_template.json").bufferedReader().use { it.readText() }
        }.getOrElse {
            DEFAULT_TEMPLATE_JSON
        }
    }

    fun exportTemplateToUri(context: Context, destUri: Uri): Result<String> {
        return runCatching {
            val payload = getStarterTemplateJson(context)
            context.contentResolver.openOutputStream(destUri, "wt")?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Cannot open output stream for template export")
            queryUriDisplayName(context, destUri) ?: destUri.toString()
        }
    }

    fun createLocalEditableThemeFile(context: Context): File {
        val dir = File(allowedThemesDir(context), "custom").apply { mkdirs() }
        val file = File(dir, "theme.json")
        if (!file.exists()) {
            file.writeText(getStarterTemplateJson(context), Charsets.UTF_8)
        }
        loadFromFile(context, file)
        return file
    }

    /**
     * Safely imports a user-picked `content://` `theme.json` into app-private `filesDir/themes/imported/`
     * with size caps and strict sandbox enforcement — never resolving or reading external SD/system paths.
     */
    fun loadFromUri(context: Context, uri: Uri): Boolean {
        _lastError.value = null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(PREF_THEME_APPLYING, true).commit()

        return try {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, MAX_THEME_JSON_BYTES)
            }
            if (rawBytes == null) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = "Unable to read selected theme.json"
                return false
            }
            if (rawBytes.size > MAX_THEME_JSON_BYTES) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = "theme.json exceeds 512 KB limit and was rejected."
                return false
            }

            val rawText = rawBytes.toString(Charsets.UTF_8)
            if (rawText.isBlank()) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = "Selected theme.json is empty"
                return false
            }

            val themesRoot = allowedThemesDir(context)
            val importedDir = File(themesRoot, "imported").apply { mkdirs() }
            val importedFile = File(importedDir, "theme.json")
            importedFile.writeText(rawText, Charsets.UTF_8)

            val displayLabel = queryUriDisplayName(context, uri) ?: "imported/theme.json"
            val spec = parseThemeSpec(
                rawJson = rawText,
                themeDir = importedDir,
                sourceLabel = displayLabel,
                allowedThemesDir = themesRoot,
                loadTypeface = ::loadSafeFontFamily,
                resolveImage = { file, isIcon ->
                    val maxDim = if (isIcon) TARGET_ICON_MAX_DIM else TARGET_WALLPAPER_MAX_DIM
                    decodeAndCacheThemeImage(context, file, maxDim, themesRoot)
                }
            )
            if (!spec.isCustom) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = spec.securityWarnings.firstOrNull() ?: "Invalid theme.json syntax"
                return false
            }

            if (spec.securityWarnings.isNotEmpty()) {
                val joined = spec.securityWarnings.joinToString(" • ")
                _lastError.value = joined
                AppFileLogger.w("Theme", "Theme warnings (${spec.name}): $joined")
            } else {
                AppFileLogger.i("Theme", "Loaded theme from URI: ${spec.name}")
            }
            _themeSpec.value = spec.copy(
                reduceAnimations = _themeSpec.value.reduceAnimations,
                safeModeRecovered = false,
            )
            prefs.edit()
                .putString(PREF_ACTIVE_PATH, importedFile.absolutePath)
                .putString(PREF_ACTIVE_URI, uri.toString())
                .apply()
            true
        } catch (t: Throwable) {
            prefs.edit()
                .remove(PREF_ACTIVE_PATH)
                .remove(PREF_ACTIVE_URI)
                .putBoolean(PREF_THEME_APPLYING, false)
                .commit()
            _themeSpec.value = LibreThemeSpec.Default.copy(
                reduceAnimations = _themeSpec.value.reduceAnimations,
                safeModeRecovered = true,
            )
            _lastError.value = "Failed to apply theme safely: ${t.message}"
            AppFileLogger.e("Theme", "loadFromUri failed", t)
            false
        }
    }

    fun loadFromFile(context: Context, themeFile: File, persistedUri: String? = null): Boolean {
        _lastError.value = null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val themesRoot = allowedThemesDir(context)

        if (!isFileInsideDirectory(themeFile, themesRoot) || hasSensitivePathComponent(themeFile.path)) {
            _lastError.value = "Security guard blocked theme outside ${themesRoot.name}/"
            return false
        }
        if (!themeFile.exists() || !themeFile.isFile) {
            _lastError.value = "Theme file not found: ${themeFile.name}"
            return false
        }
        if (themeFile.length() <= 0L || themeFile.length() > MAX_THEME_JSON_BYTES.toLong()) {
            _lastError.value = "Theme file empty or exceeds 512 KB size limit"
            return false
        }

        prefs.edit().putBoolean(PREF_THEME_APPLYING, true).commit()

        return try {
            val rawText = runCatching { themeFile.readText(Charsets.UTF_8) }.getOrNull()
            if (rawText.isNullOrBlank()) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = "Theme file is empty or unreadable"
                return false
            }

            val spec = parseThemeSpec(
                rawJson = rawText,
                themeDir = themeFile.parentFile,
                sourceLabel = themeFile.name,
                allowedThemesDir = themesRoot,
                loadTypeface = ::loadSafeFontFamily,
                resolveImage = { file, isIcon ->
                    val maxDim = if (isIcon) TARGET_ICON_MAX_DIM else TARGET_WALLPAPER_MAX_DIM
                    decodeAndCacheThemeImage(context, file, maxDim, themesRoot)
                }
            )
            if (!spec.isCustom) {
                prefs.edit().putBoolean(PREF_THEME_APPLYING, false).commit()
                _lastError.value = spec.securityWarnings.firstOrNull() ?: "Invalid theme.json"
                return false
            }
            if (spec.securityWarnings.isNotEmpty()) {
                val joined = spec.securityWarnings.joinToString(" • ")
                _lastError.value = joined
                AppFileLogger.w("Theme", "Theme warnings (${spec.name}): $joined")
            } else {
                AppFileLogger.i("Theme", "Loaded theme from URI: ${spec.name}")
            }
            _themeSpec.value = spec.copy(
                reduceAnimations = _themeSpec.value.reduceAnimations,
                safeModeRecovered = false,
            )
            prefs.edit().apply {
                putString(PREF_ACTIVE_PATH, themeFile.canonicalPath)
                if (persistedUri != null) putString(PREF_ACTIVE_URI, persistedUri) else remove(PREF_ACTIVE_URI)
            }.apply()
            true
        } catch (t: Throwable) {
            prefs.edit()
                .remove(PREF_ACTIVE_PATH)
                .remove(PREF_ACTIVE_URI)
                .putBoolean(PREF_THEME_APPLYING, false)
                .commit()
            _themeSpec.value = LibreThemeSpec.Default.copy(
                reduceAnimations = _themeSpec.value.reduceAnimations,
                safeModeRecovered = true,
            )
            _lastError.value = "Theme rolled back safely after error: ${t.message}"
            AppFileLogger.e("Theme", "loadFromFile failed", t)
            false
        }
    }

    fun reloadActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPath = prefs.getString(PREF_ACTIVE_PATH, null)
        val savedUri = prefs.getString(PREF_ACTIVE_URI, null)
        val themesRoot = allowedThemesDir(context)
        return when {
            !savedPath.isNullOrBlank() && isFileInsideDirectory(File(savedPath), themesRoot) -> {
                loadFromFile(context, File(savedPath), savedUri)
            }
            !savedUri.isNullOrBlank() -> loadFromUri(context, Uri.parse(savedUri))
            else -> {
                _lastError.value = "No custom theme.json is currently active"
                false
            }
        }
    }

    fun resetToDefault(context: Context) {
        _lastError.value = null
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(PREF_ACTIVE_PATH)
            .remove(PREF_ACTIVE_URI)
            .putBoolean(PREF_THEME_APPLYING, false)
            .putBoolean(PREF_SAFE_MODE_ACTIVE, false)
            .remove(PREF_SAFE_MODE_REASON)
            .commit()
        _themeSpec.value = LibreThemeSpec.Default.copy(
            reduceAnimations = _themeSpec.value.reduceAnimations,
            safeModeRecovered = false,
        )
    }

    /**
     * Pure, deterministic parser enforcing:
     * - Strict schema validation without exceptions/panics
     * - Total ban on outbound/external URLs (`http://`, `https://`, `ftp://`, `data:`, etc.)
     * - Strict sandbox containment inside `allowedThemesDir` (blocking `..`, symlinks, DB/keystore access)
     * - Clamping of UI floats (protecting against `NaN`, `Infinity`, extreme values)
     */
    internal fun parseThemeSpec(
        rawJson: String,
        themeDir: File?,
        sourceLabel: String,
        allowedThemesDir: File? = themeDir,
        strictImageHeaders: Boolean = false,
        resolveImage: (File, Boolean) -> String? = { file, _ ->
            if (strictImageHeaders) {
                validateImageFilePure(file)
            } else if (file.length() in 1L..MAX_THEME_ASSET_BYTES) {
                file.canonicalPath
            } else {
                null
            }
        },
        loadTypeface: (File) -> FontFamily? = ::loadSafeFontFamily,
    ): LibreThemeSpec {
        val defaults = LibreThemeSpec.Default
        if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_THEME_JSON_BYTES) {
            return defaults.copy(
                isCustom = false,
                sourceLabel = "$sourceLabel (oversized JSON rejected)",
                securityWarnings = listOf("theme.json exceeds maximum size of 512 KB")
            )
        }

        val rootElement = runCatching { strictJson.parseToJsonElement(rawJson) }.getOrNull()
        val obj = rootElement as? JsonObject
            ?: return defaults.copy(
                isCustom = false,
                sourceLabel = "$sourceLabel (invalid JSON, fallback applied)",
                securityWarnings = listOf("Malformed JSON or non-object root")
            )

        val warnings = mutableListOf<String>()
        scanElementForDisallowedUris(obj, "$", warnings)

        fun cleanString(key: String): String? {
            val raw = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            if (containsDisallowedUri(raw)) {
                warnings += "Blocked external/disallowed URI in '$key'"
                return null
            }
            return raw
        }

        fun cleanColor(key: String, fallback: Color): Color {
            val raw = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return fallback
            if (containsDisallowedUri(raw)) {
                warnings += "Blocked URI in color '$key'"
                return fallback
            }
            return parseHexColor(raw, fallback)
        }

        fun cleanFloat(key: String, fallback: Float, min: Float, max: Float): Float {
            val elem = obj[key] ?: return fallback
            val prim = elem as? JsonPrimitive
            val num = prim?.takeIf { !it.isString }?.doubleOrNull
            if (num == null || !num.isFinite()) {
                warnings += "Invalid or non-finite numeric value in '$key', defaulted"
                return fallback
            }
            return num.toFloat().coerceIn(min, max)
        }

        val cleanName = cleanString("name")
            ?.replace(Regex("[\\p{Cntrl}]"), "")
            ?.trim()
            ?.take(64)
            ?.takeIf { it.isNotEmpty() }
            ?: defaults.name

        val bodyFontFile = resolveRelativeAsset(themeDir, cleanString("body_font_file"), ALLOWED_FONT_EXTS, allowedThemesDir)
        val bodyFont = bodyFontFile?.let { file ->
            loadTypeface(file) ?: run {
                warnings += "Fallback to system sans-serif: invalid font ${file.name}"
                null
            }
        } ?: FontFamily.SansSerif

        val monoFontFile = resolveRelativeAsset(themeDir, cleanString("mono_font_file"), ALLOWED_FONT_EXTS, allowedThemesDir)
        val monoFont = monoFontFile?.let { file ->
            loadTypeface(file) ?: run {
                warnings += "Fallback to system monospace: invalid font ${file.name}"
                null
            }
        } ?: FontFamily.Monospace

        val wallpaperFile = resolveRelativeAsset(themeDir, cleanString("wallpaper_file"), ALLOWED_IMAGE_EXTS, allowedThemesDir)
        val wallpaperPath = if (wallpaperFile != null) {
            resolveImage(wallpaperFile, false) ?: run {
                warnings += "Rejected unsafe/oversized/corrupt wallpaper ${wallpaperFile.name}"
                null
            }
        } else {
            null
        }

        val iconFile = resolveRelativeAsset(themeDir, cleanString("icon_file"), ALLOWED_IMAGE_EXTS, allowedThemesDir)
        val iconPath = if (iconFile != null) {
            resolveImage(iconFile, true) ?: run {
                warnings += "Rejected unsafe/oversized/corrupt icon ${iconFile.name}"
                null
            }
        } else {
            null
        }

        return LibreThemeSpec(
            name = cleanName,
            isCustom = true,
            sourceLabel = sourceLabel,
            primary = cleanColor("primary", defaults.primary),
            onPrimary = cleanColor("on_primary", defaults.onPrimary),
            primaryContainer = cleanColor("primary_container", defaults.primaryContainer),
            onPrimaryContainer = cleanColor("on_primary_container", defaults.onPrimaryContainer),
            secondary = cleanColor("secondary", defaults.secondary),
            onSecondary = cleanColor("on_secondary", defaults.onSecondary),
            secondaryContainer = cleanColor("secondary_container", defaults.secondaryContainer),
            onSecondaryContainer = cleanColor("on_secondary_container", defaults.onSecondaryContainer),
            tertiary = cleanColor("tertiary", defaults.tertiary),
            onTertiary = cleanColor("on_tertiary", defaults.onTertiary),
            tertiaryContainer = cleanColor("tertiary_container", defaults.tertiaryContainer),
            onTertiaryContainer = cleanColor("on_tertiary_container", defaults.onTertiaryContainer),
            background = cleanColor("background", defaults.background),
            onBackground = cleanColor("on_background", defaults.onBackground),
            surface = cleanColor("surface", defaults.surface),
            onSurface = cleanColor("on_surface", defaults.onSurface),
            surfaceContainer = cleanColor("surface_container", defaults.surfaceContainer),
            surfaceContainerHigh = cleanColor("surface_container_high", defaults.surfaceContainerHigh),
            surfaceContainerHighest = cleanColor("surface_container_highest", defaults.surfaceContainerHighest),
            outline = cleanColor("outline", defaults.outline),
            radiusSmallDp = cleanFloat("radius_small_dp", defaults.radiusSmallDp, 0f, 32f),
            radiusMediumDp = cleanFloat("radius_medium_dp", defaults.radiusMediumDp, 0f, 32f),
            radiusLargeDp = cleanFloat("radius_large_dp", defaults.radiusLargeDp, 0f, 32f),
            fontScale = cleanFloat("font_scale", defaults.fontScale, 0.75f, 1.5f),
            bodyFontFamily = bodyFont,
            monoFontFamily = monoFont,
            wallpaperPath = wallpaperPath,
            iconPath = iconPath,
            wallpaperAlpha = cleanFloat("wallpaper_alpha", defaults.wallpaperAlpha, 0.0f, 0.8f),
            securityWarnings = warnings.distinct(),
        )
    }

    internal fun containsDisallowedUri(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        val compact = lower.filterNot { it.isWhitespace() || it.isISOControl() }

        val blockedTokens = listOf(
            "http://", "https://", "ftp://", "ftps://", "ws://", "wss://",
            "file://", "content://", "intent://", "javascript:", "vbscript:",
            "data:", "blob:", "about:"
        )
        if (blockedTokens.any { token -> lower.contains(token) || compact.contains(token) }) {
            return true
        }
        if (compact.startsWith("//") || trimmed.startsWith("\\\\")) {
            return true
        }
        return GENERIC_SCHEME_REGEX.containsMatchIn(compact)
    }

    private fun scanElementForDisallowedUris(
        element: JsonElement,
        path: String,
        warnings: MutableList<String>,
    ) {
        when (element) {
            is JsonObject -> element.forEach { (k, v) ->
                if (k !in KNOWN_STRING_KEYS && v is JsonPrimitive && v.isString && containsDisallowedUri(v.content)) {
                    warnings += "Blocked external URI in field '$path.$k'"
                } else {
                    scanElementForDisallowedUris(v, "$path.$k", warnings)
                }
            }
            is JsonArray -> element.forEachIndexed { idx, child ->
                scanElementForDisallowedUris(child, "$path[$idx]", warnings)
            }
            is JsonPrimitive -> Unit
        }
    }

    internal fun parseHexColor(raw: String?, fallback: Color): Color {
        if (containsDisallowedUri(raw)) return fallback
        val hex = raw?.trim()?.removePrefix("#") ?: return fallback
        if (hex.length != 6 && hex.length != 8) return fallback
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return fallback
        val parsed = hex.toLongOrNull(16) ?: return fallback
        val argb = if (hex.length == 6) (0xFF000000L or parsed) else parsed
        return Color(argb.toInt())
    }

    /**
     * Resolve `relativePath` strictly inside `themeDir` AND `allowedThemesDir`,
     * rejecting URLs, absolute paths, `..` traversal, symlinks escaping sandbox,
     * sensitive storage segments (databases/keystores), and disallowed file extensions.
     */
    internal fun resolveRelativeAsset(
        themeDir: File?,
        relativePath: String?,
        allowedExtensions: Set<String>,
        allowedThemesDir: File? = themeDir,
    ): File? {
        if (themeDir == null || allowedThemesDir == null || relativePath.isNullOrBlank()) return null
        val trimmed = relativePath.trim()
        if (trimmed.indexOf('\u0000') >= 0 || containsDisallowedUri(trimmed)) return null
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains("\\")) return null
        if (trimmed.contains("..") || trimmed.contains(':')) return null
        if (hasSensitivePathComponent(trimmed)) return null

        val ext = trimmed.substringAfterLast('.', "").lowercase()
        if (ext !in allowedExtensions) return null

        return runCatching {
            val allowedCanonical = allowedThemesDir.canonicalFile
            val themeCanonical = themeDir.canonicalFile
            if (!isCanonicalChildOrSame(themeCanonical, allowedCanonical)) return null

            val candidate = File(themeDir, trimmed)
            // Block any symlink segment inside relativePath pointing inside or outside sandbox
            var walk = themeDir
            for (segment in trimmed.split('/')) {
                if (segment.isEmpty() || segment == ".") return null
                walk = File(walk, segment)
                if (Files.isSymbolicLink(walk.toPath())) {
                    return null
                }
            }

            val targetCanonical = candidate.canonicalFile
            if (!isCanonicalStrictChild(targetCanonical, allowedCanonical)) return null
            if (!isCanonicalStrictChild(targetCanonical, themeCanonical)) return null
            if (hasSensitivePathComponent(targetCanonical.path)) return null

            if (targetCanonical.exists() && targetCanonical.isFile && targetCanonical.length() in 1L..MAX_THEME_ASSET_BYTES) {
                targetCanonical
            } else {
                null
            }
        }.getOrNull()
    }

    internal fun isImageWithinLimits(width: Int, height: Int, fileSizeBytes: Long): Boolean {
        return fileSizeBytes in 1L..MAX_THEME_ASSET_BYTES &&
            width in 1..MAX_THEME_IMAGE_DIMENSION &&
            height in 1..MAX_THEME_IMAGE_DIMENSION
    }

    internal fun computeDownsampleFactor(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var sampleSize = 1
        while ((srcWidth / sampleSize) > reqWidth || (srcHeight / sampleSize) > reqHeight) {
            sampleSize *= 2
        }
        return sampleSize.coerceAtLeast(1)
    }

    internal fun hasValidFontHeader(header: ByteArray): Boolean {
        if (header.size < 4) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        // TrueType sfnt (00 01 00 00)
        if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true
        val tag = String(byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte(), b3.toByte()), Charsets.US_ASCII)
        return tag == "OTTO" || tag == "true" || tag == "typ1" || tag == "ttcf"
    }

    internal fun inspectImageHeaderDimensions(header: ByteArray): Pair<Int, Int>? {
        if (header.size < 10) return null
        // PNG: 89 50 4E 47 0D 0A 1A 0A + IHDR (bytes 16..23)
        if (header.size >= 24 &&
            (header[0].toInt() and 0xFF) == 0x89 &&
            header[1] == 'P'.code.toByte() &&
            header[2] == 'N'.code.toByte() &&
            header[3] == 'G'.code.toByte()
        ) {
            val w = readBeU32(header, 16)
            val h = readBeU32(header, 20)
            return if (w > 0 && h > 0) w to h else null
        }
        // GIF87a / GIF89a
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte()) {
            val w = readLeU16(header, 6)
            val h = readLeU16(header, 8)
            return if (w > 0 && h > 0) w to h else null
        }
        // WebP: RIFF....WEBP
        if (header.size >= 30 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            val chunk = String(header, 12, 4, Charsets.US_ASCII)
            return when (chunk) {
                "VP8 " -> {
                    val w = readLeU16(header, 26) and 0x3FFF
                    val h = readLeU16(header, 28) and 0x3FFF
                    if (w > 0 && h > 0) w to h else null
                }
                "VP8L" -> {
                    val bits = readLeU32(header, 21)
                    val w = (bits and 0x3FFF) + 1
                    val h = ((bits ushr 14) and 0x3FFF) + 1
                    if (w > 0 && h > 0) w to h else null
                }
                "VP8X" -> {
                    val w = readLeU24(header, 24) + 1
                    val h = readLeU24(header, 27) + 1
                    if (w > 0 && h > 0) w to h else null
                }
                else -> null
            }
        }
        // JPEG: FF D8
        if ((header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xFF) == 0xD8) {
            var pos = 2
            while (pos + 3 < header.size) {
                while (pos < header.size && (header[pos].toInt() and 0xFF) != 0xFF) pos++
                while (pos < header.size && (header[pos].toInt() and 0xFF) == 0xFF) pos++
                if (pos >= header.size) break
                val marker = header[pos++].toInt() and 0xFF
                if (marker == 0xD8 || marker == 0xD9 || marker == 0x00 || marker in 0xD0..0xD7) continue
                if (pos + 1 >= header.size) break
                val segLen = readBeU16(header, pos)
                if (segLen < 2 || pos + segLen > header.size) break
                if (marker in 0xC0..0xC3 || marker in 0xC5..0xC7 || marker in 0xC9..0xCB || marker in 0xCD..0xCF) {
                    if (pos + 7 > header.size) break
                    val h = readBeU16(header, pos + 3)
                    val w = readBeU16(header, pos + 5)
                    return if (w > 0 && h > 0) w to h else null
                }
                pos += segLen
            }
        }
        return null
    }

    internal fun validateImageFilePure(file: File): String? {
        if (!file.exists() || !file.isFile) return null
        val len = file.length()
        if (len !in 1L..MAX_THEME_ASSET_BYTES) return null
        val header = ByteArray(minOf(len, 65536L).toInt())
        val readLen = runCatching {
            FileInputStream(file).use { it.read(header) }
        }.getOrDefault(-1)
        if (readLen <= 0) return null
        val (w, h) = inspectImageHeaderDimensions(header.copyOf(readLen)) ?: return null
        return if (isImageWithinLimits(w, h, len)) file.canonicalPath else null
    }

    private fun decodeAndCacheThemeImage(
        context: Context,
        imageFile: File,
        targetMaxDim: Int,
        allowedThemesDir: File,
    ): String? {
        if (!isFileInsideDirectory(imageFile, allowedThemesDir)) return null
        val fileLen = imageFile.length()
        if (fileLen !in 1L..MAX_THEME_ASSET_BYTES) return null

        // Header inspection before touching BitmapFactory on huge bombs
        val headerBuf = ByteArray(minOf(fileLen, 65536L).toInt())
        val headerRead = runCatching { FileInputStream(imageFile).use { it.read(headerBuf) } }.getOrDefault(-1)
        if (headerRead <= 0) return null
        val parsedHeaderDims = inspectImageHeaderDimensions(headerBuf.copyOf(headerRead))
        if (parsedHeaderDims != null && !isImageWithinLimits(parsedHeaderDims.first, parsedHeaderDims.second, fileLen)) {
            return null
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(imageFile.absolutePath, boundsOpts)
        } catch (_: Throwable) {
            return null
        }

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (!isImageWithinLimits(srcW, srcH, fileLen)) {
            return null
        }

        val dm = context.resources.displayMetrics
        val displayCap = maxOf(dm.widthPixels, dm.heightPixels).coerceIn(720, targetMaxDim)
        val reqMax = minOf(targetMaxDim, displayCap)
        val sampleSize = computeDownsampleFactor(srcW, srcH, reqMax, reqMax)

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        var decoded: Bitmap? = null
        return try {
            decoded = BitmapFactory.decodeFile(imageFile.absolutePath, decodeOpts)
            val bmp = decoded ?: return null

            val cacheDir = File(allowedThemesDir, "cache").apply { mkdirs() }
            val keyHash = sha256Short("${imageFile.canonicalPath}:${fileLen}:${imageFile.lastModified()}:$reqMax")
            val cachedOut = File(cacheDir, "${keyHash}.webp")

            @Suppress("DEPRECATION")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            val baos = ByteArrayOutputStream()
            if (!bmp.compress(format, 84, baos)) return null
            FileOutputStream(cachedOut).use { it.write(baos.toByteArray()) }
            cachedOut.canonicalPath
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            if (decoded != null && !decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    private fun loadSafeFontFamily(fontFile: File): FontFamily? {
        val len = fontFile.length()
        if (len !in 12L..MAX_THEME_ASSET_BYTES) return null
        val header = ByteArray(4)
        val read = runCatching { FileInputStream(fontFile).use { it.read(header) } }.getOrDefault(-1)
        if (read < 4 || !hasValidFontHeader(header)) return null

        return try {
            val tf = Typeface.createFromFile(fontFile) ?: return null
            // Exercise native Skia glyph table synchronously inside try/catch before Compose uses it
            Paint().apply { typeface = tf }.measureText("LibreCord0123")
            FontFamily(tf)
        } catch (_: Throwable) {
            null
        }
    }

    private fun isFileInsideDirectory(candidate: File, allowedDir: File): Boolean {
        return runCatching {
            val allowedCanonical = allowedDir.canonicalFile
            val targetCanonical = candidate.canonicalFile
            isCanonicalStrictChild(targetCanonical, allowedCanonical)
        }.getOrDefault(false)
    }

    private fun isCanonicalChildOrSame(targetCanonical: File, baseCanonical: File): Boolean {
        if (targetCanonical == baseCanonical) return true
        val basePrefix = baseCanonical.path.trimEnd(File.separatorChar) + File.separator
        return targetCanonical.path.startsWith(basePrefix)
    }

    private fun isCanonicalStrictChild(targetCanonical: File, baseCanonical: File): Boolean {
        val basePrefix = baseCanonical.path.trimEnd(File.separatorChar) + File.separator
        return targetCanonical.path.startsWith(basePrefix)
    }

    private fun hasSensitivePathComponent(path: String): Boolean {
        val lowerSegments = path.lowercase().split('/', '\\').filter { it.isNotEmpty() }
        if (lowerSegments.any { it in SENSITIVE_SEGMENTS }) return true
        val fileName = lowerSegments.lastOrNull().orEmpty()
        return SENSITIVE_SUFFIXES.any { fileName.endsWith(it) }
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                return ByteArray(maxBytes + 1)
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun readBeU16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readBeU32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readLeU16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readLeU24(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16)

    private fun readLeU32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun queryUriDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private val ALLOWED_FONT_EXTS = setOf("ttf", "otf")
    private val ALLOWED_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp")
    private val GENERIC_SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{1,24}:(?://|/|[^0-9])")
    private val SENSITIVE_SEGMENTS = setOf(
        "databases", "shared_prefs", "keystore", "librechat_core", "recovery", "backup"
    )
    private val SENSITIVE_SUFFIXES = setOf(
        ".db", ".sqlite", ".sqlite3", ".wal", ".shm", ".key", ".pem", ".enc", ".jks", ".bks", ".p12", ".pfx"
    )
    private val KNOWN_STRING_KEYS = setOf(
        "name", "primary", "on_primary", "primary_container", "on_primary_container",
        "secondary", "on_secondary", "secondary_container", "on_secondary_container",
        "tertiary", "on_tertiary", "tertiary_container", "on_tertiary_container",
        "background", "on_background", "surface", "on_surface",
        "surface_container", "surface_container_high", "surface_container_highest", "outline",
        "body_font_file", "mono_font_file", "wallpaper_file", "icon_file"
    )

    private val DEFAULT_TEMPLATE_JSON = """
        {
          "name": "LibreCord Obsidian Expressive",
          "primary": "#D2BCFF",
          "on_primary": "#391D72",
          "primary_container": "#51348B",
          "on_primary_container": "#EBDDFF",
          "secondary": "#CFC2DE",
          "on_secondary": "#352D43",
          "secondary_container": "#4C435A",
          "on_secondary_container": "#EBDFF9",
          "tertiary": "#8BE2C6",
          "on_tertiary": "#00382B",
          "tertiary_container": "#005140",
          "on_tertiary_container": "#A7FFE2",
          "background": "#0F0D14",
          "on_background": "#E7E0EC",
          "surface": "#121018",
          "on_surface": "#E7E0EC",
          "surface_container": "#1D1A26",
          "surface_container_high": "#282433",
          "surface_container_highest": "#342E41",
          "outline": "#938E9E",
          "radius_small_dp": 14,
          "radius_medium_dp": 22,
          "radius_large_dp": 28,
          "font_scale": 1.0,
          "body_font_file": null,
          "mono_font_file": null,
          "wallpaper_file": null,
          "icon_file": null,
          "wallpaper_alpha": 0.25
        }
    """.trimIndent()
}
