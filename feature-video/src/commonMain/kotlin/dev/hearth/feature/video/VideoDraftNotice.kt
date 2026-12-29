package dev.hearth.feature.video

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@Composable
internal fun VideoDraftNotice(language: AppLanguage, message: String) {
    Surface(
        shape = HearthShapes.card,
        color = HearthColors.surface2,
        border = BorderStroke(1.dp, HearthColors.line),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HearthIcon(HearthIconName.Info, null, Modifier.size(18.dp), HearthColors.warning)
            Text(message, style = HearthType.caption, color = HearthColors.textSecondary)
        }
    }
}

@Composable
internal fun VideoFormDone(
    state: VideoWorkspaceState,
    title: String,
    kind: HearthMediaKind,
    onAction: (VideoWorkspaceAction) -> Unit,
) {
    val l = state.language
    HearthSelectionHeader(
        title,
        l.videoText("Draft only", "مسودة فقط", "仅为草稿"),
        kind,
        l.videoText("Done", "تم", "完成"),
        { onAction(VideoWorkspaceAction.Page(VideoPage.TIMELINE)) },
    )
}
