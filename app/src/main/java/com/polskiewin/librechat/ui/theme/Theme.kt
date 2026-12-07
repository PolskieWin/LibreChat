package com.polskiewin.librechat.ui.theme

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

val LocalLibreThemeSpec = staticCompositionLocalOf { LibreThemeSpec.Default }

private val BaseTypography = Typography()

object LibreChatPalette {
    val OnlineMint = Color(0xFF5CE6B0)
    val WarningAmber = Color(0xFFFFC971)
    val LiveCrimson = Color(0xFFFF6B81)
    val MonospaceFont = FontFamily.Monospace
}

@Composable
fun peerBadgeShape(seed: String): Shape {
    val idx = (seed.hashCode() and 0x7FFFFFFF) % 5
    return when (idx) {
        0 -> MaterialShapes.Cookie7Sided.toShape()
        1 -> MaterialShapes.Clover4Leaf.toShape()
        2 -> MaterialShapes.SoftBurst.toShape()
        3 -> MaterialShapes.Ghostish.toShape()
        else -> MaterialShapes.Sunny.toShape()
    }
}

private fun buildColorScheme(spec: LibreThemeSpec): ColorScheme = darkColorScheme(
    primary = spec.primary,
    onPrimary = spec.onPrimary,
    primaryContainer = spec.primaryContainer,
    onPrimaryContainer = spec.onPrimaryContainer,
    secondary = spec.secondary,
    onSecondary = spec.onSecondary,
    secondaryContainer = spec.secondaryContainer,
    onSecondaryContainer = spec.onSecondaryContainer,
    tertiary = spec.tertiary,
    onTertiary = spec.onTertiary,
    tertiaryContainer = spec.tertiaryContainer,
    onTertiaryContainer = spec.onTertiaryContainer,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = spec.background,
    onBackground = spec.onBackground,
    surface = spec.surface,
    onSurface = spec.onSurface,
    surfaceVariant = spec.surfaceContainerHighest,
    onSurfaceVariant = Color(0xFFCAC4D4),
    outline = spec.outline,
    outlineVariant = spec.surfaceContainerHighest,
    surfaceContainerLowest = Color(0xFF0B090F),
    surfaceContainerLow = Color(0xFF18151F),
    surfaceContainer = spec.surfaceContainer,
    surfaceContainerHigh = spec.surfaceContainerHigh,
    surfaceContainerHighest = spec.surfaceContainerHighest,
)

private fun TextStyle.withBodyFont(font: FontFamily): TextStyle =
    copy(fontFamily = font)

private fun buildExpressiveTypography(spec: LibreThemeSpec): Typography {
    val bodyFont = spec.bodyFontFamily
    return Typography(
        displayLarge = BaseTypography.displayLarge.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum"
        ),
        displayLargeEmphasized = BaseTypography.displayLargeEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.ExtraBold,
            fontFeatureSettings = "tnum"
        ),
        displayMediumEmphasized = BaseTypography.displayMediumEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.ExtraBold,
            fontFeatureSettings = "tnum"
        ),
        headlineLarge = BaseTypography.headlineLarge.withBodyFont(bodyFont),
        headlineLargeEmphasized = BaseTypography.headlineLargeEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.ExtraBold
        ),
        headlineMedium = BaseTypography.headlineMedium.withBodyFont(bodyFont),
        headlineMediumEmphasized = BaseTypography.headlineMediumEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.Bold
        ),
        headlineSmall = BaseTypography.headlineSmall.withBodyFont(bodyFont),
        titleLarge = BaseTypography.titleLarge.withBodyFont(bodyFont),
        titleLargeEmphasized = BaseTypography.titleLargeEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.Bold
        ),
        titleMedium = BaseTypography.titleMedium.withBodyFont(bodyFont),
        titleMediumEmphasized = BaseTypography.titleMediumEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.SemiBold
        ),
        titleSmall = BaseTypography.titleSmall.withBodyFont(bodyFont),
        bodyLarge = BaseTypography.bodyLarge.withBodyFont(bodyFont),
        bodyMedium = BaseTypography.bodyMedium.withBodyFont(bodyFont),
        bodySmall = BaseTypography.bodySmall.withBodyFont(bodyFont).copy(
            fontFeatureSettings = "tnum"
        ),
        labelLarge = BaseTypography.labelLarge.withBodyFont(bodyFont),
        labelLargeEmphasized = BaseTypography.labelLargeEmphasized.withBodyFont(bodyFont).copy(
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum"
        ),
        labelMedium = BaseTypography.labelMedium.withBodyFont(bodyFont).copy(
            fontFeatureSettings = "tnum"
        ),
        labelSmall = BaseTypography.labelSmall.withBodyFont(bodyFont),
    )
}

private fun buildExpressiveShapes(spec: LibreThemeSpec): Shapes {
    val small = spec.radiusSmallDp.dp
    val med = spec.radiusMediumDp.dp
    val large = spec.radiusLargeDp.dp
    return Shapes(
        extraSmall = RoundedCornerShape((small.value * 0.7f).coerceIn(0f, 32f).dp),
        small = RoundedCornerShape(small),
        medium = RoundedCornerShape(med),
        large = RoundedCornerShape(large),
        extraLarge = RoundedCornerShape((large.value + 6f).coerceIn(0f, 38f).dp),
    )
}

@Composable
fun LibreChatTheme(
    themeSpec: LibreThemeSpec = LibreThemeSpec.Default,
    useDynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val baseDensity = LocalDensity.current

    val colorScheme = remember(themeSpec, useDynamicColor) {
        if (themeSpec.isCustom) {
            buildColorScheme(themeSpec)
        } else if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicDarkColorScheme(context).copy(
                background = Color(0xFF0E0C13),
                surface = Color(0xFF121018),
                surfaceContainerLowest = Color(0xFF09080D),
                surfaceContainerLow = Color(0xFF17141F),
            )
        } else {
            buildColorScheme(themeSpec)
        }
    }

    val expressiveTypography = remember(themeSpec) { buildExpressiveTypography(themeSpec) }
    val expressiveShapes = remember(themeSpec) { buildExpressiveShapes(themeSpec) }
    val scaledDensity = remember(baseDensity, themeSpec.fontScale) {
        Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale * themeSpec.fontScale
        )
    }

    CompositionLocalProvider(
        LocalLibreThemeSpec provides themeSpec,
        LocalDensity provides scaledDensity,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = if (themeSpec.reduceAnimations) MotionScheme.standard() else MotionScheme.expressive(),
            shapes = expressiveShapes,
            typography = expressiveTypography,
            content = content
        )
    }
}
