package dev.hearth.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/** Physical media direction is independent of the localized app chrome. */
@Composable
fun HearthMediaLtr(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

/** Isolate a complete numeric expression, never individual digits, in RTL prose. */
fun hearthLtrIsolate(text: String): String = "\u2066$text\u2069"
