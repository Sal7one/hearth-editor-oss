package dev.hearth.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import dev.hearth.core.ui.resources.*
import org.jetbrains.compose.resources.Font

/** Bundled OFL fonts, with real static weights; no font fetch is performed by the app. */
@Composable
fun hearthFontFamilies(language: String = Locale.current.language): HearthFontFamilies {
    val readex =
        FontFamily(
            Font(Res.font.readex_400, FontWeight.Normal),
            Font(Res.font.readex_500, FontWeight.Medium),
            Font(Res.font.readex_600, FontWeight.SemiBold),
            Font(Res.font.readex_700, FontWeight.Bold),
        )
    val display =
        if (language == "ar") readex else FontFamily(Font(Res.font.bricolage_700, FontWeight.Bold))
    // Uncovered scripts, including CJK, use the platform glyph fallback. No CJK font is bundled
    // yet.
    return HearthFontFamilies(
        display,
        readex,
        FontFamily(
            Font(Res.font.ibm_plex_mono_regular, FontWeight.Normal),
            Font(Res.font.ibm_plex_mono_medium, FontWeight.Medium),
        ),
    )
}
