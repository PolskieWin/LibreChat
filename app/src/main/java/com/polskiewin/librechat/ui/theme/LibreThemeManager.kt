package com.polskiewin.librechat.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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
    val wallpaperAlpha: Float = 0.25f,
) {
    companion object {
        val Default = LibreThemeSpec()
    }
}

object LibreThemeManager {
    private const val PREFS_NAME = "librechat_theme_prefs"
    private const val PREF_ACTIVE_PATH = "active_theme_path"
    private const val PREF_ACTIVE_URI = "active_theme_uri"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val _themeSpec = MutableStateFlow(LibreThemeSpec.Default)
    val themeSpec: StateFlow<LibreThemeSpec> = _themeSpec.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPath = prefs.getString(PREF_ACTIVE_PATH, null)
        val savedUri = prefs.getString(PREF_ACTIVE_URI, null)

        when {
            !savedPath.isNullOrBlank() && File(savedPath).exists() -> {
                loadFromFile(context, File(savedPath))
            }
            !savedUri.isNullOrBlank() -> {
                loadFromUri(context, Uri.parse(savedUri))
            }
            else -> {
                _themeSpec.value = LibreThemeSpec.Default
            }
        }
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
            val localFile = resolveLocalPathFromUri(context, destUri)
            localFile?.absolutePath ?: destUri.toString()
        }
    }

    fun createLocalEditableThemeFile(context: Context): File {
        val dir = File(context.filesDir, "themes/custom").apply { mkdirs() }
        val file = File(dir, "theme.json")
        if (!file.exists()) {
            file.writeText(getStarterTemplateJson(context), Charsets.UTF_8)
        }
        loadFromFile(context, file)
        return file
    }

    fun loadFromUri(context: Context, uri: Uri): Boolean {
        _lastError.value = null
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }

        val resolvedLocal = resolveLocalPathFromUri(context, uri)
        if (resolvedLocal != null && resolvedLocal.exists() && resolvedLocal.canRead()) {
            return loadFromFile(context, resolvedLocal, persistedUri = uri.toString())
        }

        val rawText = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()

        if (rawText.isNullOrBlank()) {
            _lastError.value = "Unable to read selected theme.json"
            return false
        }

        val displayLabel = queryUriDisplayName(context, uri) ?: "theme.json"
        val spec = parseThemeSpec(
            rawJson = rawText,
            themeDir = null,
            sourceLabel = displayLabel,
            loadTypeface = ::loadSafeFontFamily
        )
        _themeSpec.value = spec
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(PREF_ACTIVE_PATH)
            .putString(PREF_ACTIVE_URI, uri.toString())
            .apply()
        return true
    }

    fun loadFromFile(context: Context, themeFile: File, persistedUri: String? = null): Boolean {
        _lastError.value = null
        if (!themeFile.exists() || !themeFile.isFile) {
            _lastError.value = "Theme file not found: ${themeFile.name}"
            return false
        }
        val rawText = runCatching { themeFile.readText(Charsets.UTF_8) }.getOrNull()
        if (rawText.isNullOrBlank()) {
            _lastError.value = "Theme file is empty or unreadable"
            return false
        }

        val spec = parseThemeSpec(
            rawJson = rawText,
            themeDir = themeFile.parentFile,
            sourceLabel = themeFile.absolutePath,
            loadTypeface = ::loadSafeFontFamily
        )
        _themeSpec.value = spec
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString(PREF_ACTIVE_PATH, themeFile.absolutePath)
            if (persistedUri != null) putString(PREF_ACTIVE_URI, persistedUri) else remove(PREF_ACTIVE_URI)
        }.apply()
        return true
    }

    fun reloadActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedPath = prefs.getString(PREF_ACTIVE_PATH, null)
        val savedUri = prefs.getString(PREF_ACTIVE_URI, null)
        return when {
            !savedPath.isNullOrBlank() -> loadFromFile(context, File(savedPath), savedUri)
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
            .apply()
        _themeSpec.value = LibreThemeSpec.Default
    }

    /**
     * Pure, deterministic parser with clamping and strict directory confinement for relative asset paths.
     */
    internal fun parseThemeSpec(
        rawJson: String,
        themeDir: File?,
        sourceLabel: String,
        loadTypeface: (File) -> FontFamily? = ::loadSafeFontFamily,
    ): LibreThemeSpec {
        val defaults = LibreThemeSpec.Default
        val parsed = runCatching { json.decodeFromString<LibreThemeJson>(rawJson) }.getOrNull()
            ?: return defaults.copy(
                isCustom = false,
                sourceLabel = "$sourceLabel (invalid JSON, fallback applied)"
            )

        val bodyFont = resolveRelativeAsset(themeDir, parsed.bodyFontFile, ALLOWED_FONT_EXTS)
            ?.let(loadTypeface) ?: FontFamily.SansSerif
        val monoFont = resolveRelativeAsset(themeDir, parsed.monoFontFile, ALLOWED_FONT_EXTS)
            ?.let(loadTypeface) ?: FontFamily.Monospace
        val wallpaper = resolveRelativeAsset(themeDir, parsed.wallpaperFile, ALLOWED_IMAGE_EXTS)
            ?.absolutePath

        return LibreThemeSpec(
            name = parsed.name?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.name,
            isCustom = true,
            sourceLabel = sourceLabel,
            primary = parseHexColor(parsed.primary, defaults.primary),
            onPrimary = parseHexColor(parsed.onPrimary, defaults.onPrimary),
            primaryContainer = parseHexColor(parsed.primaryContainer, defaults.primaryContainer),
            onPrimaryContainer = parseHexColor(parsed.onPrimaryContainer, defaults.onPrimaryContainer),
            secondary = parseHexColor(parsed.secondary, defaults.secondary),
            onSecondary = parseHexColor(parsed.onSecondary, defaults.onSecondary),
            secondaryContainer = parseHexColor(parsed.secondaryContainer, defaults.secondaryContainer),
            onSecondaryContainer = parseHexColor(parsed.onSecondaryContainer, defaults.onSecondaryContainer),
            tertiary = parseHexColor(parsed.tertiary, defaults.tertiary),
            onTertiary = parseHexColor(parsed.onTertiary, defaults.onTertiary),
            tertiaryContainer = parseHexColor(parsed.tertiaryContainer, defaults.tertiaryContainer),
            onTertiaryContainer = parseHexColor(parsed.onTertiaryContainer, defaults.onTertiaryContainer),
            background = parseHexColor(parsed.background, defaults.background),
            onBackground = parseHexColor(parsed.onBackground, defaults.onBackground),
            surface = parseHexColor(parsed.surface, defaults.surface),
            onSurface = parseHexColor(parsed.onSurface, defaults.onSurface),
            surfaceContainer = parseHexColor(parsed.surfaceContainer, defaults.surfaceContainer),
            surfaceContainerHigh = parseHexColor(parsed.surfaceContainerHigh, defaults.surfaceContainerHigh),
            surfaceContainerHighest = parseHexColor(parsed.surfaceContainerHighest, defaults.surfaceContainerHighest),
            outline = parseHexColor(parsed.outline, defaults.outline),
            radiusSmallDp = (parsed.radiusSmallDp ?: defaults.radiusSmallDp).coerceIn(0f, 32f),
            radiusMediumDp = (parsed.radiusMediumDp ?: defaults.radiusMediumDp).coerceIn(0f, 32f),
            radiusLargeDp = (parsed.radiusLargeDp ?: defaults.radiusLargeDp).coerceIn(0f, 32f),
            fontScale = (parsed.fontScale ?: defaults.fontScale).coerceIn(0.75f, 1.5f),
            bodyFontFamily = bodyFont,
            monoFontFamily = monoFont,
            wallpaperPath = wallpaper,
            wallpaperAlpha = (parsed.wallpaperAlpha ?: defaults.wallpaperAlpha).coerceIn(0.0f, 0.8f),
        )
    }

    internal fun parseHexColor(raw: String?, fallback: Color): Color {
        val hex = raw?.trim()?.removePrefix("#") ?: return fallback
        if (hex.length != 6 && hex.length != 8) return fallback
        val parsed = hex.toLongOrNull(16) ?: return fallback
        val argb = if (hex.length == 6) (0xFF000000L or parsed) else parsed
        return Color(argb.toInt())
    }

    /**
     * Resolve `relativePath` strictly inside `themeDir`, rejecting absolute paths, `..` traversal,
     * symlinks escaping `themeDir`, and disallowed file extensions.
     */
    internal fun resolveRelativeAsset(
        themeDir: File?,
        relativePath: String?,
        allowedExtensions: Set<String>,
    ): File? {
        if (themeDir == null || relativePath.isNullOrBlank()) return null
        val trimmed = relativePath.trim()
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains("..")) {
            return null
        }
        val ext = trimmed.substringAfterLast('.', "").lowercase()
        if (ext !in allowedExtensions) return null

        return runCatching {
            val baseCanonical = themeDir.canonicalFile
            val targetCanonical = File(baseCanonical, trimmed).canonicalFile
            val basePrefix = baseCanonical.path.trimEnd(File.separatorChar) + File.separator
            if (!targetCanonical.path.startsWith(basePrefix)) return null
            if (targetCanonical.exists() && targetCanonical.isFile) targetCanonical else null
        }.getOrNull()
    }

    private fun loadSafeFontFamily(fontFile: File): FontFamily? {
        return runCatching {
            val tf = Typeface.createFromFile(fontFile)
            FontFamily(tf)
        }.getOrNull()
    }

    private fun resolveLocalPathFromUri(context: Context, uri: Uri): File? {
        if (uri.scheme == "file") {
            return uri.path?.let(::File)
        }
        if (uri.authority == "com.android.externalstorage.documents") {
            val docId = android.provider.DocumentsContract.getDocumentId(uri)
            val parts = docId.split(":", limit = 2)
            if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
                return File("/storage/emulated/0/${parts[1]}")
            }
        }
        if (uri.authority == "${context.packageName}.fileprovider") {
            val segs = uri.pathSegments
            if (segs.size >= 2) {
                val rel = segs.drop(1).joinToString(File.separator)
                val inFiles = File(context.filesDir, rel)
                if (inFiles.exists()) return inFiles
            }
        }
        return null
    }

    private fun queryUriDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private val ALLOWED_FONT_EXTS = setOf("ttf", "otf")
    private val ALLOWED_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp")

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
          "wallpaper_alpha": 0.25
        }
    """.trimIndent()
}
