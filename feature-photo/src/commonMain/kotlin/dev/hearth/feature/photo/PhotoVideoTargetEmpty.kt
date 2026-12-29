package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** "m:ss" for a saved video duration. */
internal fun videoDurationText(durationUs: Long): String {
    val seconds = durationUs / 1_000_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** One selectable P06 choice card with a radio mark. */
@Composable
internal fun PhotoChoiceCard(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    icon: HearthIconName?,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = HearthShapes.card,
        color =
            if (selected) HearthColors.ember.copy(alpha = .08f).compositeOver(HearthColors.surface2)
            else HearthColors.surface1,
        border =
            BorderStroke(
                if (selected) 1.5.dp else 1.dp,
                if (selected) HearthColors.ember else HearthColors.line,
            ),
        modifier =
            Modifier.fillMaxWidth()
                .hearthTag(tag)
                .semantics(mergeDescendants = true) {
                    role = Role.RadioButton
                    this.selected = selected
                }
                .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(22.dp)
                    .border(
                        2.dp,
                        if (selected) HearthColors.ember else HearthColors.textTertiary,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Box(Modifier.size(10.dp).background(HearthColors.ember, CircleShape))
            }
            if (icon != null) HearthIcon(icon, null, tint = HearthColors.video)
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}

/**
 * P06 "Add to": each saved video project, then a new 16:9 video. [selected] is a project ID, or
 * null for the new video.
 */
@Composable
internal fun PhotoVideoTargets(state: PhotoState, selected: String?, onSelect: (String?) -> Unit) {
    Text(
        state.text("Add to", "أضف إلى", "添加到"),
        style = HearthType.label,
        color = HearthColors.textPrimary,
    )
    if (!state.videoInsertAvailable) {
        Text(
            state.text(
                "Adding to a video needs the video renderer, which this build does not include. " +
                    "Save a PNG snapshot instead.",
                "تتطلب الإضافة إلى فيديو أداة معالجة الفيديو غير المضمنة في هذا الإصدار. احفظ لقطة PNG بدلًا من ذلك.",
                "添加到视频需要视频渲染器，此版本未包含。请改为保存 PNG 快照。",
            ),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
        return
    }
    state.videoTargets.forEach { target ->
        PhotoChoiceCard(
            target.title,
            target.durationUs?.let { videoDurationText(it) } ?: state.text("Video", "فيديو", "视频"),
            selected == target.projectId,
            !state.busy,
            HearthIconName.Video,
            "photo.video.target",
        ) {
            onSelect(target.projectId)
        }
    }
    PhotoChoiceCard(
        state.text("New video", "فيديو جديد", "新视频"),
        "16:9",
        selected == null,
        !state.busy,
        HearthIconName.Add,
        "photo.video.target.new",
    ) {
        onSelect(null)
    }
}
