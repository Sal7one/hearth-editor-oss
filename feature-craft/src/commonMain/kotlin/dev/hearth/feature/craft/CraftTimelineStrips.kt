package dev.hearth.feature.craft

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

const val TIMELINE_STRIP_LIMIT = 24

fun CraftWorkspaceState.timelineStripsAllowed() =
    !photo && !playing && !busy && !previewBusy && timelineSeekReady && draftCount == 0 &&
        !gainAuditionActive && !exportActive && panel != CraftPanel.EXPORT

/** Project visible rows and horizontal bounds only. FilmCraft owns all sampling and rendering. */
internal fun timelineStripTargets(
    rows: List<List<CraftClip>>, duration: Long, first: Long, end: Long,
    top: Int, bottom: Int, rowHeight: Int, minTicks: Long,
): List<String> {
    if (duration <= 0 || end <= first || bottom <= top || rowHeight <= 0) return emptyList()
    val result = ArrayList<String>()
    for (index in (top / rowHeight).coerceAtLeast(0)..minOf(rows.lastIndex, (bottom - 1) / rowHeight)) {
        for (clip in rows[index]) {
            if (clip.start < 0 || clip.duration <= 0 || clip.duration < minTicks ||
                clip.start >= end || clip.start >= duration || clip.start > Long.MAX_VALUE - clip.duration ||
                clip.start + clip.duration <= first) continue
            result.add(clip.id)
            if (result.size == TIMELINE_STRIP_LIMIT) return result
        }
    }
    return result
}

@Composable
internal fun TimelineClipContent(
    label: String, strip: ImageBitmap?, audio: Boolean, handles: Boolean,
    interval: CraftTimelineInterval, window: CraftTimelineInterval,
) {
    Box(Modifier.fillMaxSize()) {
        if (strip != null) {
            val inset = Modifier.fillMaxSize().padding(2.dp).clipToBounds()
            if (audio) {
                Image(strip, null, inset, contentScale = ContentScale.FillBounds)
            } else Canvas(modifier = inset) {
                // Draw each complete native frame directly from the montage without making
                // cropped bitmaps or measuring children wider than the scrollable rail.
                val frameWidth = strip.width / 3
                timelineVideoFrames(
                    size.width.toInt(), size.height.toInt(), frameWidth, strip.height, interval, window,
                ) { sample, x, y, width, height ->
                    drawImage(
                        image = strip,
                        srcOffset = IntOffset(sample * frameWidth, 0),
                        srcSize = IntSize(frameWidth, strip.height),
                        dstOffset = IntOffset(x, y),
                        dstSize = IntSize(width, height),
                    )
                }
            }
        }
        val labelInset = when {
            !handles -> 4.dp
            audio -> 24.dp
            else -> 14.dp
        }
        Text(
            label,
            modifier = Modifier.align(if (strip == null) Alignment.CenterStart else Alignment.BottomStart)
                .padding(start = labelInset, end = labelInset, bottom = 2.dp)
                .then(if (strip == null) Modifier else Modifier.background(HearthColors.background.copy(alpha = .82f), HearthShapes.field))
                .padding(horizontal = 4.dp),
            style = if (strip == null) HearthType.caption else HearthType.clipLabel,
            color = HearthColors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
