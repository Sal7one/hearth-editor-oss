package dev.hearth.feature.video

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/**
 * The V1 lane: saved clips in output order plus the actions that execute on them. Every action here
 * commits through the project journal; nothing is a draft. Split needs the playhead strictly inside
 * a saved video clip.
 */
@Composable
internal fun SequenceLane(state: VideoWorkspaceState, onAction: (VideoWorkspaceAction) -> Unit) {
    val l = state.language
    val clips = state.sequenceClips
    if (clips.isEmpty()) return
    val selected = clips.indexOfFirst { it.clipId == state.selectedClipId }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("V1", style = HearthType.label, color = HearthColors.textSecondary)
            clips.forEachIndexed { index, clip ->
                val kind =
                    if (clip.still) l.videoText("Photo", "صورة", "照片")
                    else l.videoText("Video", "فيديو", "视频")
                val link =
                    when {
                        clip.photoChanged ->
                            " · " + l.videoText("photo changed", "تغيرت الصورة", "照片已更改")
                        clip.linked -> " · " + l.videoText("linked", "مرتبطة", "已关联")
                        else -> ""
                    }
                HearthChip(
                    "${index + 1} · $kind · ${clip.title.take(32)} · ${audioSeconds(clip.durationUs)}$link",
                    clip.clipId == state.selectedClipId,
                    { onAction(VideoWorkspaceAction.SelectClip(clip.clipId)) },
                    modifier =
                        Modifier.semantics {
                            contentDescription =
                                "$kind ${index + 1}: ${clip.title}. ${audioSeconds(clip.startUs)} · ${audioSeconds(clip.durationUs)}$link"
                        },
                    icon = if (clip.still) HearthIconName.Photo else HearthIconName.Video,
                    enabled = !state.busy,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthButton(
                l.videoText("Split", "تقسيم", "分割"),
                { onAction(VideoWorkspaceAction.SplitAtPlayhead) },
                icon = HearthIconName.Split,
                variant = HearthButtonVariant.Secondary,
                enabled = state.canSplit && !state.busy,
                compact = true,
            )
            if (state.videoImportAvailable)
                HearthButton(
                    l.videoText("Add video", "إضافة فيديو", "添加视频"),
                    { onAction(VideoWorkspaceAction.AddVideoFile) },
                    icon = HearthIconName.Video,
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.busy,
                    compact = true,
                )
            if (state.stillImportAvailable)
                HearthButton(
                    l.videoText("Add photo", "إضافة صورة", "添加照片"),
                    { onAction(VideoWorkspaceAction.AddStillPhoto) },
                    icon = HearthIconName.Photo,
                    variant = HearthButtonVariant.Secondary,
                    enabled = !state.busy,
                    compact = true,
                )
            if (selected >= 0) {
                val clip = clips[selected]
                if (clip.photoChanged)
                    HearthButton(
                        l.videoText("Update from photo", "تحديث من الصورة", "从照片更新"),
                        { onAction(VideoWorkspaceAction.UpdateLinkedStill(clip.clipId)) },
                        icon = HearthIconName.Refresh,
                        variant = HearthButtonVariant.Secondary,
                        enabled = !state.busy,
                        compact = true,
                    )
                HearthIconButton(
                    HearthIconName.Back,
                    l.videoText("Move clip earlier", "نقل المقطع إلى الأمام", "将片段前移"),
                    { onAction(VideoWorkspaceAction.MoveClip(clip.clipId, selected - 1)) },
                    enabled = selected > 0 && !state.busy,
                )
                HearthIconButton(
                    HearthIconName.Forward,
                    l.videoText("Move clip later", "نقل المقطع إلى الخلف", "将片段后移"),
                    { onAction(VideoWorkspaceAction.MoveClip(clip.clipId, selected + 1)) },
                    enabled = selected < clips.lastIndex && !state.busy,
                )
                HearthIconButton(
                    HearthIconName.Delete,
                    l.videoText("Remove clip", "إزالة المقطع", "移除片段"),
                    { onAction(VideoWorkspaceAction.RemoveClip(clip.clipId)) },
                    enabled = clips.size > 1 && !state.busy,
                )
            }
        }
        if (state.sequenceMode) {
            val total = clips.last().let { it.startUs + it.durationUs }
            Text(
                l.videoText(
                    "${clips.size} clips · ${audioSeconds(total)} · saved",
                    "${clips.size} مقاطع · ${audioSeconds(total)} · محفوظ",
                    "${clips.size} 个片段 · ${audioSeconds(total)} · 已保存",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
    }
}
