package dev.hearth.feature.video

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** Metadata state, never a claim that Hearth has detached or changed source audio. */
@Composable
internal fun SourceAudioStatus(language: AppLanguage, hasAudio: Boolean?) {
    val title =
        when (hasAudio) {
            true -> language.videoText("Embedded audio detected", "تم رصد صوت مضمن", "检测到内嵌音频")
            false -> language.videoText("No source audio", "لا يوجد صوت في المصدر", "源文件没有音频")
            null -> language.videoText("Audio status unknown", "حالة الصوت غير معروفة", "音频状态未知")
        }
    val detail =
        when (hasAudio) {
            true ->
                language.videoText(
                    "Original audio stays attached to this clip.",
                    "يبقى الصوت الأصلي مرتبطًا بهذا المقطع.",
                    "原始音频保持附加在此片段上。",
                )
            false ->
                language.videoText(
                    "This source has no audio track to edit.",
                    "لا يحتوي هذا المصدر على مسار صوت لتعديله.",
                    "此源文件没有可编辑的音轨。",
                )
            null ->
                language.videoText(
                    "Audio information is unavailable for this source.",
                    "معلومات الصوت غير متاحة لهذا المصدر.",
                    "无法获取此源文件的音频信息。",
                )
        }
    val icon =
        when (hasAudio) {
            true -> HearthIconName.Audio
            false -> HearthIconName.Mute
            null -> HearthIconName.Info
        }
    val accent = if (hasAudio == true) HearthColors.audio else HearthColors.textSecondary
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = HearthShapes.field,
        color = HearthColors.surface1,
        border = BorderStroke(1.dp, HearthColors.line),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HearthIcon(icon, null, Modifier.size(20.dp), accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = HearthType.label, color = HearthColors.textPrimary)
                Text(detail, style = HearthType.caption, color = HearthColors.textSecondary)
            }
        }
    }
}
