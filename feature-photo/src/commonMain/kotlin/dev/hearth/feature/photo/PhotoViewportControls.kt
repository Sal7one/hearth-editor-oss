package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Keyboard and TalkBack route to the same bounded viewport changes as pinch and pan. */
@Composable
internal fun PhotoViewportControls(
    state: PhotoState,
    viewport: PhotoViewport,
    geometry: PhotoViewportGeometry,
    onChange: (PhotoViewport) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = HearthShapes.card,
        color = HearthColors.surface2,
        border = BorderStroke(1.dp, HearthColors.line),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HearthButton(
                    state.text("Zoom out", "تصغير", "缩小"),
                    { onChange(viewport.zoomBy(.8f, geometry)) },
                    icon = HearthIconName.Remove,
                    variant = HearthButtonVariant.Secondary,
                    enabled = viewport.zoom > 1f,
                    compact = true,
                )
                HearthButton(
                    state.text("Zoom in", "تكبير", "放大"),
                    { onChange(viewport.zoomBy(1.25f, geometry)) },
                    icon = HearthIconName.Add,
                    variant = HearthButtonVariant.Secondary,
                    enabled = viewport.zoom < 5f,
                    compact = true,
                )
                HearthButton(
                    state.text("Fit image", "ملاءمة الصورة", "适应图像"),
                    { onChange(viewport.fit()) },
                    icon = HearthIconName.Resize,
                    variant = HearthButtonVariant.Quiet,
                    enabled = viewport != PhotoViewport(),
                    compact = true,
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                        Triple(state.text("Pan up", "تحريك لأعلى", "向上平移"), 0f, -.1f),
                        Triple(state.text("Pan left", "تحريك لليسار", "向左平移"), -.1f, 0f),
                        Triple(state.text("Pan right", "تحريك لليمين", "向右平移"), .1f, 0f),
                        Triple(state.text("Pan down", "تحريك لأسفل", "向下平移"), 0f, .1f),
                    )
                    .forEach { (label, dx, dy) ->
                        val next = viewport.panBy(dx, dy, geometry)
                        HearthButton(
                            label,
                            { onChange(next) },
                            variant = HearthButtonVariant.Quiet,
                            enabled = next != viewport,
                            compact = true,
                        )
                    }
            }
        }
    }
}
