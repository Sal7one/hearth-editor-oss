package dev.hearth.core.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

@Composable
fun HearthTheme(
    reducedMotion: Boolean = false,
    fonts: HearthFontFamilies = hearthFontFamilies(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalHearthReducedMotion provides reducedMotion,
        LocalHearthFonts provides fonts,
    ) {
        MaterialTheme(
            colorScheme =
                darkColorScheme(
                    primary = HearthColors.ember,
                    onPrimary = HearthColors.onEmber,
                    secondary = HearthColors.video,
                    onSecondary = HearthColors.background,
                    background = HearthColors.background,
                    onBackground = HearthColors.textPrimary,
                    surface = HearthColors.surface2,
                    onSurface = HearthColors.textPrimary,
                    surfaceVariant = HearthColors.surface3,
                    onSurfaceVariant = HearthColors.textSecondary,
                    outline = HearthColors.line,
                    error = HearthColors.danger,
                ),
            typography = hearthMaterialTypography(),
            content = content,
        )
    }
}
