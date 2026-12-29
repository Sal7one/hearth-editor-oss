package dev.hearth.feature.craft

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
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
) {
    Box(Modifier.fillMaxSize()) {
        if (strip != null) {
            val inset = Modifier.fillMaxSize().padding(2.dp).clipToBounds()
            if (audio) {
                Image(strip, null, inset, contentScale = ContentScale.FillBounds)
            } else BoxWithConstraints(inset) {
                // FilmCraft supplies the first, middle and final frames in one horizontal strip.
                // Fit the whole timeline interval while keeping each frame's aspect ratio.
                val frameWidth = maxHeight * (strip.width / (3f * strip.height))
                if (maxWidth <= frameWidth) {
                    Image(strip, null, Modifier.fillMaxSize(), alignment = Alignment.CenterStart, contentScale = ContentScale.FillHeight)
                } else {
                    val stripWidth = maxOf(frameWidth * 3, maxWidth)
                    Row(Modifier.fillMaxSize()) {
                        listOf(Alignment.Start, Alignment.CenterHorizontally, Alignment.End).forEach { anchor ->
                            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                                Image(strip, null, Modifier.fillMaxHeight().wrapContentWidth(anchor, unbounded = true)
                                    .width(stripWidth), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
        }
        Text(
            label,
            modifier = Modifier.align(if (strip == null) Alignment.CenterStart else Alignment.BottomStart)
                .padding(start = if (handles) 14.dp else 4.dp, end = if (handles) 14.dp else 4.dp, bottom = 2.dp)
                .then(if (strip == null) Modifier else Modifier.background(HearthColors.background.copy(alpha = .82f), HearthShapes.field))
                .padding(horizontal = 4.dp),
            style = if (strip == null) HearthType.caption else HearthType.clipLabel,
            color = HearthColors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
