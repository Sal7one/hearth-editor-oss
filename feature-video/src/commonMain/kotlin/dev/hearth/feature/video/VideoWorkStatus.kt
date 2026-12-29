package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

@Composable
internal fun VideoWorkStatus(
    state: VideoWorkspaceState,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val l = state.language
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.working?.let {
            HearthProgress(it, state.progress)
            HearthButton(
                if (state.cancelling) l.videoText("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
                else l.videoText("Cancel", "إلغاء", "取消"),
                { onAction(VideoWorkspaceAction.Cancel) },
                variant = HearthButtonVariant.Danger,
                enabled = !state.cancelling,
                compact = true,
            )
        }
        state.message
            ?.takeIf { it.isNotBlank() }
            ?.let { Text(it, style = HearthType.caption, color = HearthColors.textSecondary) }
        state.error?.let { HearthFeedback(it, tone = HearthFeedbackTone.Error) }
    }
}
