package dev.hearth.core.ui

import androidx.compose.ui.Modifier

/** Excludes left/right system edge-back gestures on interactive canvases (crop, draw, heal, text). */
expect fun Modifier.hearthExcludeSystemBackGesture(): Modifier
