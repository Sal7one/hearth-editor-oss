package dev.hearth.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp

/** Decorative overlay; expose adjustable semantics on the owning ruler to avoid duplicate focus. */
@Composable
fun HearthPlayhead(modifier: Modifier = Modifier) {
    Canvas(modifier.width(12.dp).fillMaxHeight()) {
        drawRoundRect(
            HearthColors.ember,
            size = Size(size.width, 16.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx()),
        )
        drawLine(
            HearthColors.ember,
            Offset(size.width / 2, 12.dp.toPx()),
            Offset(size.width / 2, size.height),
            2.dp.toPx(),
        )
    }
}
