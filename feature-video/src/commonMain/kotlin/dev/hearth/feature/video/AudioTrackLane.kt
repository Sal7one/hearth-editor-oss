package dev.hearth.feature.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** Seconds with two decimals, isolated so RTL layouts keep the digits in order. */
internal fun audioSeconds(us: Long): String {
    val centis = (us + 5_000) / 10_000
    return hearthLtrIsolate("${centis / 100}.${(centis % 100).toString().padStart(2, '0')} s")
}

internal fun AppLanguage.audioClipSummary(clip: TimelineAudioClip): String {
    val start = audioSeconds(clip.startUs)
    val length = audioSeconds(clip.durationUs)
    return videoText(
        "Starts at $start · $length long",
        "يبدأ عند $start · المدة $length",
        "开始于 $start · 时长 $length",
    )
}

/**
 * The A1 lane under the source timeline. A saved clip opens V02; without one, the lane offers a
 * local audio file when the host supports it. Nothing is drawn for a clip that does not exist.
 */
@Composable
internal fun AudioTrackLane(state: VideoWorkspaceState, onAction: (VideoWorkspaceAction) -> Unit) {
    val l = state.language
    val clip = state.audioClip
    if (clip == null && !state.audioImportAvailable) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("A1", style = HearthType.label, color = HearthColors.textSecondary)
        if (clip != null) {
            val summary = l.audioClipSummary(clip)
            HearthCard(
                Modifier.weight(1f).semantics {
                    contentDescription =
                        l.videoText(
                            "Audio clip ${clip.title}. $summary",
                            "مقطع صوتي ${clip.title}. $summary",
                            "音频片段 ${clip.title}。$summary",
                        )
                },
                onClick = { onAction(VideoWorkspaceAction.Page(VideoPage.AUDIO_SELECTED)) },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HearthIcon(HearthIconName.Audio, null, tint = HearthColors.audio)
                        Text(
                            clip.title,
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(summary, style = HearthType.caption, color = HearthColors.textSecondary)
                    if (clip.outsideOutput)
                        Text(
                            l.videoText(
                                "Starts after the trimmed video ends, so it will not be heard.",
                                "يبدأ بعد نهاية الفيديو المقصوص، لذلك لن يُسمع.",
                                "开始于裁剪后视频结束之后，因此不会被听到。",
                            ),
                            style = HearthType.caption,
                            color = HearthColors.warning,
                        )
                }
            }
        } else {
            HearthButton(
                l.videoText("Add audio file", "إضافة ملف صوتي", "添加音频文件"),
                { onAction(VideoWorkspaceAction.AddAudioFile) },
                Modifier.weight(1f),
                icon = HearthIconName.Audio,
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
                compact = true,
            )
        }
    }
}
