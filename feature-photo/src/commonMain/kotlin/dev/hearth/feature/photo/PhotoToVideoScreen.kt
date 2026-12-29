package dev.hearth.feature.photo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** P06: add the saved photo to a video as a flattened or linked still, or save a PNG snapshot. */
@Composable
fun PhotoToVideoScreen(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    modifier: Modifier = Modifier,
    image: @Composable (Modifier) -> Unit,
) {
    var target by
        rememberSaveable(state.project.id) {
            mutableStateOf(state.videoTargets.firstOrNull()?.projectId)
        }
    // A target that is no longer offered falls back to a new video.
    if (target != null && state.videoTargets.none { it.projectId == target }) target = null
    var linked by rememberSaveable(state.project.id) { mutableStateOf(false) }
    BoxWithConstraints(
        modifier.fillMaxSize().background(HearthColors.background).safeDrawingPadding()
    ) {
        val maxSheetHeight =
            maxHeight * (if (LocalDensity.current.fontScale >= 1.5f) .90f else .78f)
        Column(Modifier.fillMaxSize()) {
            PhotoFlowBackdrop(state, image, Modifier.weight(1f))
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .clip(HearthShapes.sheet)
                    .background(HearthColors.surface2)
                    .semantics {
                        paneTitle = state.text("Use in a video", "استخدام في فيديو", "用于视频")
                    }
                    .padding(16.dp)
            ) {
                PhotoFlowSheetHeader(
                    state.text("Use in a video", "استخدام في فيديو", "用于视频"),
                    state.text("Close", "إغلاق", "关闭"),
                ) {
                    onAction(PhotoAction.Back)
                }
                Column(
                    Modifier.weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PhotoVideoTargets(state, target) { target = it }
                    if (state.videoInsertAvailable) PhotoVideoModeRow(state, linked) { linked = it }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HearthButton(
                        state.text("Save PNG snapshot", "حفظ لقطة PNG", "保存 PNG 快照"),
                        { onAction(PhotoAction.SaveImage) },
                        Modifier.fillMaxWidth(),
                        icon = HearthIconName.Download,
                        enabled = !state.busy,
                    )
                    if (state.videoInsertAvailable) {
                        val title = state.videoTargets.firstOrNull { it.projectId == target }?.title
                        HearthButton(
                            if (title == null)
                                state.text("Create new video", "إنشاء فيديو جديد", "创建新视频")
                            else state.text("Add to $title", "إضافة إلى $title", "添加到 $title"),
                            { onAction(PhotoAction.AddToVideo(target, linked)) },
                            Modifier.fillMaxWidth().hearthTag("photo.video.add"),
                            icon = HearthIconName.Video,
                            variant = HearthButtonVariant.Secondary,
                            enabled = !state.busy,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}
