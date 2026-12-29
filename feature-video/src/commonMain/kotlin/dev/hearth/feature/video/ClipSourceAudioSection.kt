package dev.hearth.feature.video

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** Reusable source-audio inspector controls for a selected video clip. */
@Composable
internal fun ClipSourceAudioSection(
    language: AppLanguage,
    hasAudio: Boolean?,
    busy: Boolean,
    draft: AudioDraft,
    onDraftChange: (AudioDraft) -> Unit,
) {
    HearthFormSection(
        language.videoText("Source audio", "صوت المصدر", "源音频"),
        icon = HearthIconName.Audio,
        accent = HearthColors.audio,
    ) {
        SourceAudioStatus(language, hasAudio)
        HearthAdaptiveButtonGroup(
            listOf(
                HearthButtonAction(
                    "detach",
                    language.videoText("Detach audio", "فصل الصوت", "分离音频"),
                    {},
                    icon = HearthIconName.Audio,
                    variant = HearthButtonVariant.Primary,
                    enabled = false,
                ),
                HearthButtonAction(
                    "mute",
                    language.videoText("Mute", "كتم", "静音"),
                    {},
                    icon = HearthIconName.Mute,
                    enabled = false,
                ),
            )
        )
        // A draft gain for a different clip must not appear on a silent or unprobed source.
        if (hasAudio == true)
            VideoDraftNumberField(
                draft.gainDb,
                { onDraftChange(draft.copy(gainDb = it)) },
                language.videoText("Draft gain (dB)", "الكسب في المسودة (dB)", "草稿增益（dB）"),
                -60f..12f,
                language.videoText(
                    "Enter −60 to +12 dB",
                    "أدخل قيمة من −60 إلى +12 ديسيبل",
                    "请输入 −60 到 +12 dB",
                ),
                Modifier.fillMaxWidth(),
                enabled = !busy,
            )
    }
}
