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
}
