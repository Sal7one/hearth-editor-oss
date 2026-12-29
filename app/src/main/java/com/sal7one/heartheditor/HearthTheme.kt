package com.sal7one.heartheditor

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal object Kiln {
    val background = Color(0xFF110E0C)
    val surface = Color(0xFF231E1A)
    val raised = Color(0xFF2E2722)
    val line = Color(0xFF3F3630)
    val text = Color(0xFFF7EFE7)
    val muted = Color(0xFFCFC2B5)
    val ember = Color(0xFFFF7A3D)
    val photo = Color(0xFFF5C04E)
    val video = Color(0xFF8E9BFF)
    val audio = Color(0xFF53D3A2)
    val danger = Color(0xFFFF6B6B)
}

@Composable
internal fun HearthTheme(content: @Composable () -> Unit) {
    dev.hearth.core.ui.HearthTheme(content = content)
}
