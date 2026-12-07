package com.polskiewin.librechat

import androidx.compose.ui.graphics.Color
import com.polskiewin.librechat.ui.theme.LibreThemeManager
import com.polskiewin.librechat.ui.theme.LibreThemeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class LibreThemeManagerTest {
    @Test
    fun parsesAndClampsOutOfRangeValues() {
        val dir = Files.createTempDirectory("libretheme_test").toFile()
        try {
            val wall = File(dir, "wall.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val json = """
                {
                  "name": "CyberMint",
                  "primary": "#00FFA3",
                  "background": "#80101218",
                  "surface": "bad_hex",
                  "radius_small_dp": -12.0,
                  "radius_medium_dp": 99.0,
                  "radius_large_dp": 24.0,
                  "font_scale": 3.5,
                  "wallpaper_file": "wall.webp",
                  "wallpaper_alpha": 1.5
                }
            """.trimIndent()

            val spec = LibreThemeManager.parseThemeSpec(json, dir, "theme.json") { null }
            assertTrue(spec.isCustom)
            assertEquals("CyberMint", spec.name)
            assertEquals(Color(0xFF00FFA3), spec.primary)
            assertEquals(Color(0x80101218), spec.background)
            assertEquals(LibreThemeSpec.Default.surface, spec.surface)
            assertEquals(0f, spec.radiusSmallDp, 0.001f)
            assertEquals(32f, spec.radiusMediumDp, 0.001f)
            assertEquals(24f, spec.radiusLargeDp, 0.001f)
            assertEquals(1.5f, spec.fontScale, 0.001f)
            assertEquals(0.8f, spec.wallpaperAlpha, 0.001f)
            assertEquals(wall.canonicalPath, spec.wallpaperPath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsPathTraversalAndDisallowedExtensions() {
        val root = Files.createTempDirectory("libretheme_root").toFile()
        val themeDir = File(root, "theme").apply { mkdirs() }
        val outsideSecret = File(root, "secret.png").apply { writeBytes(byteArrayOf(9, 9)) }
        val insideBadExt = File(themeDir, "script.sh").apply { writeText("echo hi") }
        val insideFont = File(themeDir, "custom.ttf").apply { writeBytes(byteArrayOf(0)) }

        try {
            assertNull(LibreThemeManager.resolveRelativeAsset(themeDir, "../secret.png", setOf("png")))
            assertNull(LibreThemeManager.resolveRelativeAsset(themeDir, outsideSecret.absolutePath, setOf("png")))
            assertNull(LibreThemeManager.resolveRelativeAsset(themeDir, insideBadExt.name, setOf("png", "ttf")))
            assertEquals(
                insideFont.canonicalFile,
                LibreThemeManager.resolveRelativeAsset(themeDir, "custom.ttf", setOf("ttf", "otf"))
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun fallsBackCleanlyOnMalformedJson() {
        val spec = LibreThemeManager.parseThemeSpec("{not valid json", null, "broken.json") { null }
        assertFalse(spec.isCustom)
        assertEquals(LibreThemeSpec.Default.primary, spec.primary)
        assertEquals(LibreThemeSpec.Default.fontScale, spec.fontScale, 0.001f)
    }

    @Test
    fun reduceAnimationsFlagDefaultsFalseAndCopiesCleanly() {
        val base = LibreThemeSpec.Default
        assertFalse(base.reduceAnimations)
        val reduced = base.copy(reduceAnimations = true)
        assertTrue(reduced.reduceAnimations)
        assertEquals(base.primary, reduced.primary)
    }

    @Test
    fun rejectsAllRemoteAndExternalUrisAcrossThemeFields() {
        val dir = Files.createTempDirectory("libretheme_uri_test").toFile()
        try {
            val legitWall = File(dir, "wall.webp").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertTrue(legitWall.exists())
            val malicious = """
                {
                  "name": "https://tracker.evil/leak?id=1",
                  "primary": "http://evil.example/#FF0000",
                  "secondary": "#00FFAA",
                  "body_font_file": "https://cdn.evil/font.ttf",
                  "mono_font_file": "ftp://files.evil/mono.otf",
                  "wallpaper_file": "https://img.evil/wall.png",
                  "icon_file": "data:image/png;base64,AAAA",
                  "extra_remote": "h t t p s : //exfil.evil/x.webp"
                }
            """.trimIndent()

            val spec = LibreThemeManager.parseThemeSpec(malicious, dir, "malicious.json") { null }
            assertTrue(spec.isCustom)
            assertEquals(LibreThemeSpec.Default.name, spec.name)
            assertEquals(LibreThemeSpec.Default.primary, spec.primary)
            assertEquals(Color(0xFF00FFAA), spec.secondary)
            assertNull(spec.wallpaperPath)
            assertNull(spec.iconPath)
            assertTrue(spec.securityWarnings.isNotEmpty())
            assertTrue(LibreThemeManager.containsDisallowedUri("HTTPS://evil.example/a"))
            assertTrue(LibreThemeManager.containsDisallowedUri("javascript:alert(1)"))
            assertTrue(LibreThemeManager.containsDisallowedUri("content://com.other.app/secret.db"))
            assertFalse(LibreThemeManager.containsDisallowedUri("wallpapers/dark_sky.webp"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun blocksSymlinksAndSensitiveDatabaseOrKeystorePaths() {
        val root = Files.createTempDirectory("libretheme_symlink_root").toFile()
        val themesDir = File(root, "themes").apply { mkdirs() }
        val outsideDb = File(root, "librechat.db").apply { writeText("secret") }
        val outsideImg = File(root, "outside.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val dbSubdir = File(themesDir, "databases").apply { mkdirs() }
        val spoofDb = File(dbSubdir, "wall.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        assertTrue(spoofDb.exists() && outsideDb.exists())

        try {
            val linkFile = File(themesDir, "escaped.png")
            runCatching {
                Files.createSymbolicLink(linkFile.toPath(), outsideImg.toPath())
            }.onSuccess {
                assertNull(
                    LibreThemeManager.resolveRelativeAsset(
                        themesDir,
                        "escaped.png",
                        setOf("png"),
                        allowedThemesDir = themesDir
                    )
                )
            }

            assertNull(
                LibreThemeManager.resolveRelativeAsset(
                    themesDir,
                    "../../librechat.db",
                    setOf("png", "db"),
                    allowedThemesDir = themesDir
                )
            )
            assertNull(
                LibreThemeManager.resolveRelativeAsset(
                    themesDir,
                    "databases/wall.png",
                    setOf("png"),
                    allowedThemesDir = themesDir
                )
            )
            assertNull(
                LibreThemeManager.resolveRelativeAsset(
                    themesDir,
                    "sub\\evil.png",
                    setOf("png"),
                    allowedThemesDir = themesDir
                )
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun clampsExtremeMalformedNumericsAndGuardsImageOrFontBombs() {
        val dir = Files.createTempDirectory("libretheme_bomb_test").toFile()
        try {
            // PNG bomb claiming 12000x12000 inside a 32-byte file
            val pngBomb = File(dir, "bomb.png").apply {
                writeBytes(buildFakePngHeader(12000, 12000))
            }
            // Oversized > 10 MB dummy file
            val hugeFile = File(dir, "huge.webp").apply {
                RandomAccessFile(this, "rw").use { raf ->
                    raf.setLength(LibreThemeManager.MAX_THEME_ASSET_BYTES + 1024L)
                }
            }
            // Corrupted text file posing as TTF font
            val badFont = File(dir, "bad.ttf").apply {
                writeText("NOT_A_VALID_FONT_HEADER")
            }

            val extremeJson = """
                {
                  "name": "Extreme",
                  "font_scale": 999.0,
                  "radius_small_dp": "not_a_number",
                  "radius_medium_dp": 5000,
                  "radius_large_dp": -50,
                  "wallpaper_alpha": -12.0,
                  "wallpaper_file": "bomb.png",
                  "icon_file": "huge.webp",
                  "body_font_file": "bad.ttf"
                }
            """.trimIndent()

            val spec = LibreThemeManager.parseThemeSpec(
                rawJson = extremeJson,
                themeDir = dir,
                sourceLabel = "extreme.json",
                allowedThemesDir = dir,
                strictImageHeaders = true
            )
            assertEquals(1.5f, spec.fontScale, 0.001f)
            assertEquals(LibreThemeSpec.Default.radiusSmallDp, spec.radiusSmallDp, 0.001f)
            assertEquals(32f, spec.radiusMediumDp, 0.001f)
            assertEquals(0f, spec.radiusLargeDp, 0.001f)
            assertEquals(0f, spec.wallpaperAlpha, 0.001f)
            assertNull(spec.wallpaperPath)
            assertNull(spec.iconPath)
            assertEquals(androidx.compose.ui.text.font.FontFamily.SansSerif, spec.bodyFontFamily)

            assertFalse(LibreThemeManager.isImageWithinLimits(4097, 100, 1024L))
            assertFalse(LibreThemeManager.isImageWithinLimits(100, 100, LibreThemeManager.MAX_THEME_ASSET_BYTES + 1L))
            assertTrue(LibreThemeManager.isImageWithinLimits(4096, 4096, LibreThemeManager.MAX_THEME_ASSET_BYTES))
            assertEquals(4, LibreThemeManager.computeDownsampleFactor(4096, 4096, 1080, 1080))
            assertFalse(LibreThemeManager.hasValidFontHeader(badFont.readBytes()))
            assertTrue(LibreThemeManager.hasValidFontHeader(byteArrayOf(0x00, 0x01, 0x00, 0x00)))
            assertTrue(LibreThemeManager.hasValidFontHeader("OTTO".toByteArray(Charsets.US_ASCII)))
            assertTrue(pngBomb.exists() && hugeFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun crashLoopStateTransitionsTriggerSafeModeRecovery() {
        val cleanStart = LibreThemeManager.evaluateCrashRecovery(
            applyingInProgress = false,
            priorCrashCount = 0,
            safeModePending = false
        )
        assertFalse(cleanStart.enterSafeMode)
        assertEquals(0, cleanStart.updatedCrashCount)

        val diedMidApply = LibreThemeManager.evaluateCrashRecovery(
            applyingInProgress = true,
            priorCrashCount = 0,
            safeModePending = false
        )
        assertTrue(diedMidApply.enterSafeMode)
        assertEquals(1, diedMidApply.updatedCrashCount)

        val uncaughtDuringRender = LibreThemeManager.evaluateCrashRecovery(
            applyingInProgress = false,
            priorCrashCount = 1,
            safeModePending = true
        )
        assertTrue(uncaughtDuringRender.enterSafeMode)
        assertEquals(2, uncaughtDuringRender.updatedCrashCount)
    }

    private fun buildFakePngHeader(width: Int, height: Int): ByteArray {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        buf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        buf.putInt(13) // IHDR chunk length
        buf.put("IHDR".toByteArray(Charsets.US_ASCII))
        buf.putInt(width)
        buf.putInt(height)
        buf.put(8) // bit depth
        buf.put(6) // RGBA
        buf.put(byteArrayOf(0, 0, 0))
        return buf.array()
    }
}
