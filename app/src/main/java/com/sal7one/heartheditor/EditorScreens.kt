package com.sal7one.heartheditor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.hearth.core.ui.*

@Composable
internal fun BusyCurtain(message: String) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = .7f)),
        contentAlignment = Alignment.Center,
    ) {
        HearthProgressRing(null, message)
    }
}
