package dev.hearth.core.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

@Composable
fun HearthTimecode(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = HearthColors.textSecondary,
) {
    Text(text, modifier, color = color, style = HearthType.numeric)
}
