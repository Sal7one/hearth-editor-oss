package dev.hearth.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

/** V06 shows actual source audio presence; detach/mute are never simulated in the timeline. */
@Composable
fun VideoClipAudioScreen(
    state: VideoWorkspaceState,
    draft: AudioDraft,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
) {
    val l = state.language
    VideoWorkspaceFrame(
        state,
        onAction,
        modifier,
        preview,
        timeline,
        footer = {
            HearthActionToolbar(
                listOf(
                    HearthAction(
                        "split",
                        l.videoText("Split", "تقسيم", "分割"),
                        HearthIconName.Split,
                        {},
                        enabled = false,
                    ),
                    HearthAction(
                        "audio",
                        l.videoText("Audio", "صوت", "音频"),
                        HearthIconName.Audio,
                        {},
                        enabled = false,
                        selected = true,
                    ),
                    HearthAction(
                        "speed",
                        l.videoText("Speed", "السرعة", "速度"),
                        HearthIconName.History,
                        {},
                        enabled = false,
                    ),
                    HearthAction(
                        "reframe",
                        l.videoText("Reframe", "إعادة التأطير", "重构画面"),
                        HearthIconName.Reframe,
                        {},
                        enabled = false,
                    ),
                    HearthAction(
                        "delete",
                        l.videoText("Delete", "حذف", "删除"),
                        HearthIconName.Delete,
                        {},
                        enabled = false,
                    ),
                )
            )
        },
    ) {
        VideoFormDone(state, state.sourceTitle, HearthMediaKind.Video, onAction)
        ClipSourceAudioSection(l, state.hasAudio, state.busy, draft) {
            onAction(VideoWorkspaceAction.AudioChanged(it))
        }
        VideoDraftNotice(
            l,
            l.videoText(
                "Detach, gain and mute processing are not available yet.",
                "معالجة فصل الصوت والكسب والكتم غير متاحة بعد.",
                "暂不支持分离、增益和静音处理。",
            ),
        )
    }
}
