package dev.hearth.core.ui

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp

/** Font families are injected once at the theme boundary, including script-specific fallback. */
data class HearthFontFamilies(val display: FontFamily, val ui: FontFamily, val mono: FontFamily)

val LocalHearthFonts = staticCompositionLocalOf {
    HearthFontFamilies(FontFamily.SansSerif, FontFamily.SansSerif, FontFamily.Monospace)
}

object HearthType {
    val displayXL: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.display,
                fontSize = 38.sp,
                lineHeight = 41.sp,
                fontWeight = FontWeight.Bold,
            )

    val displayLarge: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.display,
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
            )

    val title: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
            )

    val headline: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )

    val body: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )

    val label: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )

    val caption: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )

    val numeric: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.mono,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                textDirection = TextDirection.Ltr,
            )

    val clipLabel: TextStyle
        @Composable
        get() =
            TextStyle(
                fontFamily = LocalHearthFonts.current.ui,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
            )
}

@Composable
internal fun hearthMaterialTypography() =
    Typography(
        displayLarge = HearthType.displayXL,
        displayMedium = HearthType.displayLarge,
        titleLarge = HearthType.title,
        titleMedium = HearthType.headline,
        titleSmall = HearthType.label,
        bodyLarge = HearthType.body,
        bodyMedium = HearthType.body,
        bodySmall = HearthType.caption,
        labelLarge = HearthType.label,
        labelMedium = HearthType.label,
        labelSmall = HearthType.caption,
    )
