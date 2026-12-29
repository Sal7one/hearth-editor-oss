package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

/** V03 position/opacity drafts remain separate from the actual video preview. */
@Composable
fun OverlaySelectedScreen(
    state: VideoWorkspaceState,
    draft: OverlayDraft,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
) {
    val l = state.language
    var tab by rememberSaveable { mutableIntStateOf(0) }
    VideoWorkspaceFrame(state, onAction, modifier, preview, timeline) {
        VideoFormDone(
            state,
            l.videoText("Image overlay", "تراكب صورة", "图片叠加"),
            HearthMediaKind.Photo,
            onAction,
        )
        HearthChoiceRow {
            HearthChip(
                l.videoText("Position", "الموضع", "位置"),
                tab == 0,
                { tab = 0 },
                icon = HearthIconName.Resize,
                revealSelected = true,
            )
            HearthChip(
                l.videoText("Opacity", "العتامة", "不透明度"),
                tab == 1,
                { tab = 1 },
                icon = HearthIconName.Contrast,
                revealSelected = true,
            )
            HearthChip(
                l.videoText("Timing", "التوقيت", "时间"),
                false,
                {},
                icon = HearthIconName.History,
                enabled = false,
            )
            HearthChip(
                l.videoText("Motion", "الحركة", "动画"),
                false,
                {},
                icon = HearthIconName.Keyframe,
                enabled = false,
            )
        }
        VideoDraftNotice(
            l,
            l.videoText(
                "No image overlay is in this timeline. Draft values do not change the preview.",
                "لا توجد صورة متراكبة في الخط الزمني. قيم المسودة لا تغير المعاينة.",
                "时间线上没有图片叠加。草稿值不会更改预览。",
            ),
        )
        if (tab == 0)
            OverlayPositionControls(l, draft, !state.busy) {
                onAction(VideoWorkspaceAction.OverlayChanged(it))
            }
        else
            OverlayOpacityControls(l, draft, !state.busy) {
                onAction(VideoWorkspaceAction.OverlayChanged(it))
            }
        HearthButton(
            l.videoText("Apply overlay", "تطبيق التراكب", "应用叠加"),
            {},
            Modifier.fillMaxWidth(),
            icon = HearthIconName.Check,
            enabled = false,
            compact = true,
        )
    }
}
