package dev.hearth.feature.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.model.*
import dev.hearth.core.ui.*

/** Decorative onboarding illustration; project cards always receive their real thumbnail slot. */
@Composable
internal fun WorkspaceArtwork(photo: Boolean, modifier: Modifier = Modifier) {
    Canvas(
        modifier.background(
            Brush.verticalGradient(
                if (photo) listOf(Color(0xFF494070), Color(0xFFF2AC76))
                else listOf(Color(0xFF24234E), Color(0xFFF5AF86))
            )
        )
    ) {
        val w = size.width
        val h = size.height
        drawCircle(
            Color(0xFFFFDBA2),
            radius = w * .12f,
            center = androidx.compose.ui.geometry.Offset(w * .63f, h * .63f),
        )
        val back =
            Path().apply {
                moveTo(0f, h * .64f)
                quadraticTo(w * .48f, h * .60f, w, h * .72f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
        drawPath(back, if (photo) Color(0xFFB66A37) else Color(0xFF212143))
        if (photo)
            drawCircle(
                Color(0xFF58332E),
                radius = w * .12f,
                center = androidx.compose.ui.geometry.Offset(w * .76f, h * .69f),
            )
        val front =
            Path().apply {
                moveTo(0f, h * .80f)
                quadraticTo(w * .5f, h * .65f, w, h * .74f)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
        drawPath(front, if (photo) Color(0xFFD18740) else Color(0xFF42487D))
        val lower =
            Path().apply {
                moveTo(0f, h * .82f)
                quadraticTo(w * .5f, h * .78f, w, h)
                lineTo(0f, h)
                close()
            }
        drawPath(lower, if (photo) Color(0xFF8C4925) else Color(0xFF272F60))
    }
}
