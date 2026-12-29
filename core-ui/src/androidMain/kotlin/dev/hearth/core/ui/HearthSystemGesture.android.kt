package dev.hearth.core.ui

import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.Modifier

actual fun Modifier.hearthExcludeSystemBackGesture(): Modifier = systemGestureExclusion()
