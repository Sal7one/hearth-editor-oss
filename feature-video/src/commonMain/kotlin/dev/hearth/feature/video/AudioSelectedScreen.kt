package dev.hearth.feature.video

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.hearth.core.ui.*

/**
 * V02 audio inspector: shows the saved A1 clip when one exists (Delete executes through the
 * journal) and never invents a clip or waveform. Split, Range and Mute stay disabled.
 */
@Composable
fun AudioSelectedScreen(
    state: VideoWorkspaceState,
    draft: AudioDraft,
    onAction: (VideoWorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
) {
    val l = state.language
    var fadesSelected by rememberSaveable { mutableStateOf(false) }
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
                        "range",
                        l.videoText("Range", "نطاق", "范围"),
                        HearthIconName.Range,
                        {},
                        enabled = false,
                    ),
                    HearthAction(
                        "gain",
                        l.videoText("Volume", "الصوت", "音量"),
                        HearthIconName.Volume,
                        { fadesSelected = false },
                        enabled = !state.busy,
                        selected = !fadesSelected,
                    ),
                    HearthAction(
                        "fades",
                        l.videoText("Fades", "التلاشي", "淡入淡出"),
                        HearthIconName.Fade,
                        { fadesSelected = true },
                        enabled = !state.busy,
                        selected = fadesSelected,
                    ),
                    HearthAction(
                        "mute",
                        l.videoText("Mute", "كتم", "静音"),
                        HearthIconName.Mute,
                        {},
                        enabled = false,
                    ),
                    HearthAction(
                        "delete",
                        l.videoText("Delete", "حذف", "删除"),
                        HearthIconName.Delete,
                        {
                            state.audioClip?.let {
                                onAction(VideoWorkspaceAction.RemoveAudioClip(it.clipId))
                            }
                        },
                        enabled = state.audioClip != null && !state.busy,
                    ),
                )
            )
        },
    ) {
        VideoFormDone(
            state,
            l.videoText("Audio track settings", "إعدادات مسار الصوت", "音轨设置"),
            HearthMediaKind.Audio,
            onAction,
        )
        val clip = state.audioClip
        if (clip != null) {
            Text(clip.title, style = HearthType.headline, color = HearthColors.textPrimary)
            Text(
                l.audioClipSummary(clip),
                style = HearthType.body,
                color = HearthColors.textSecondary,
            )
            Text(
                l.videoText("Saved on the A1 track.", "محفوظ على مسار A1.", "已保存在 A1 音轨。"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            VideoDraftNotice(
                l,
                l.videoText(
                    "Volume and fades below are drafts; they are not saved or rendered yet.",
                    "مستوى الصوت والتلاشي أدناه مسودات؛ لا تُحفظ ولا تُعالج بعد.",
                    "下方的音量和淡入淡出仅为草稿，尚未保存或渲染。",
                ),
            )
        } else
            VideoDraftNotice(
                l,
                l.videoText(
                    "No separate audio track. These settings are a draft.",
                    "لا يوجد مسار صوت منفصل. هذه الإعدادات مسودة.",
                    "尚无独立音轨。这些设置仅为草稿。",
                ),
            )
        if (fadesSelected)
            AudioFadeControls(l, draft, !state.busy) {
                onAction(VideoWorkspaceAction.AudioChanged(it))
            }
        else
            AudioVolumeControls(l, draft, !state.busy) {
                onAction(VideoWorkspaceAction.AudioChanged(it))
            }
        HearthButton(
            l.videoText("Apply audio settings", "تطبيق إعدادات الصوت", "应用音频设置"),
            {},
            Modifier.fillMaxWidth(),
            icon = HearthIconName.Check,
            enabled = false,
            compact = true,
        )
    }
}
