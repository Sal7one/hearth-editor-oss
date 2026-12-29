package dev.hearth.feature.photo

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** The optional photo-to-video route uses the video accent and describes its current limit. */
@Composable
internal fun PhotoExportVideoCard(state: PhotoState, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = HearthShapes.card,
        color = HearthColors.video.copy(alpha = .10f).compositeOver(HearthColors.surface2),
        border = BorderStroke(1.dp, HearthColors.video.copy(alpha = .42f)),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).background(HearthColors.video.copy(alpha = .16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                HearthIcon(HearthIconName.Video, null, tint = HearthColors.video)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    state.text("Use in a video", "استخدام في فيديو", "用于视频"),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Text(
                    if (state.videoInsertAvailable)
                        state.text(
                            "Add to a saved video or start a new one",
                            "أضف إلى فيديو محفوظ أو ابدأ فيديو جديدًا",
                            "添加到已保存的视频或新建视频",
                        )
                    else
                        state.text(
                            "Save a PNG snapshot; this build cannot render videos.",
                            "احفظ لقطة PNG؛ هذا الإصدار لا يعالج الفيديو.",
                            "保存 PNG 快照；此版本无法渲染视频。",
                        ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            HearthIcon(HearthIconName.Forward, null, tint = HearthColors.textTertiary)
        }
    }
}
