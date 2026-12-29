package dev.hearth.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** Coordinates, thumbnails and waveform content come from the document/preview owner. */
@Composable
fun HearthTimelineClip(
    title: String,
    kind: HearthMediaKind,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    missing: Boolean = false,
    dimmed: Boolean = false,
    stateLabel: String = title,
    content: (@Composable BoxScope.() -> Unit)? = null,
) {
    Surface(
        onClick = onClick,
        shape = HearthShapes.clip,
        color = kind.fill,
        border =
            BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) HearthColors.selection
                else if (missing) HearthColors.danger else kind.tint,
            ),
        modifier =
            modifier
                .heightIn(min = if (selected) 84.dp else 44.dp)
                .alpha(if (dimmed) .4f else 1f)
                .semantics {
                    this.selected = selected
                    contentDescription = stateLabel
                },
    ) {
        Box {
            content?.invoke(this)
            if (muted || missing)
                Canvas(Modifier.matchParentSize()) {
                    val spacing = 12.dp.toPx()
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(
                            if (missing) HearthColors.danger.copy(alpha = .6f)
                            else kind.tint.copy(alpha = .4f),
                            Offset(x, size.height),
                            Offset(x + size.height, 0f),
                            4.dp.toPx(),
                        )
                        x += spacing
                    }
                }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))
            ) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HearthIcon(
                        if (missing) HearthIconName.Warning
                        else if (muted) HearthIconName.Mute else kind.icon,
                        null,
                        Modifier.size(14.dp),
                        kind.tint,
                    )
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = HearthColors.selection,
                        style = HearthType.clipLabel,
                    )
                }
            }
        }
    }
}
