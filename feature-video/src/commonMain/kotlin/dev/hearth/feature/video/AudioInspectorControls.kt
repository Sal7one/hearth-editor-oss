package dev.hearth.feature.video

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

@Composable
internal fun AudioVolumeControls(
    language: AppLanguage,
    draft: AudioDraft,
    enabled: Boolean,
    onChange: (AudioDraft) -> Unit,
) {
    val validGain = draftNumberInRange(draft.gainDb, -60f..12f)
    HearthFormSection(
        language.videoText("Volume", "مستوى الصوت", "音量"),
        subtitle = language.videoText("Audio settings draft", "مسودة إعدادات الصوت", "音频设置草稿"),
        icon = HearthIconName.Volume,
        accent = HearthColors.audio,
    ) {
        HearthRulerSlider(
            draft.gainDb.toFloatOrNull()?.coerceIn(-60f, 12f) ?: 0f,
            { onChange(draft.copy(gainDb = ((it * 10).roundToInt() / 10.0).toString())) },
            language.videoText("Gain", "الكسب", "增益"),
            if (validGain) "${draft.gainDb} dB" else "— dB",
            range = -60f..12f,
            step = .5f,
            enabled = enabled && validGain,
        )
        VideoDraftNumberField(
            draft.gainDb,
            { onChange(draft.copy(gainDb = it)) },
            language.videoText("Gain (dB)", "الكسب (dB)", "增益（dB）"),
            -60f..12f,
            language.videoText(
                "Enter −60 to +12 dB",
                "أدخل قيمة من −60 إلى +12 ديسيبل",
                "请输入 −60 到 +12 dB",
            ),
            Modifier.fillMaxWidth(),
            enabled = enabled,
        )
        HearthToggle(
            language.videoText("Mute draft", "كتم في المسودة", "草稿静音"),
            draft.muted,
            { onChange(draft.copy(muted = it)) },
            enabled = enabled,
        )
    }
}

@Composable
internal fun AudioFadeControls(
    language: AppLanguage,
    draft: AudioDraft,
    enabled: Boolean,
    onChange: (AudioDraft) -> Unit,
) {
    HearthFormSection(
        language.videoText("Fades", "التلاشي", "淡入淡出"),
        subtitle = language.videoText("Times in seconds", "الأوقات بالثواني", "时间单位：秒"),
        icon = HearthIconName.Fade,
        accent = HearthColors.audio,
    ) {
        VideoDraftNumberField(
            draft.fadeInSeconds,
            { onChange(draft.copy(fadeInSeconds = it)) },
            language.videoText("Fade in", "تلاشي الدخول", "淡入"),
            0f..Float.MAX_VALUE,
            language.videoText(
                "Enter zero or a positive time",
                "أدخل صفرًا أو وقتًا موجبًا",
                "请输入零或正数时长",
            ),
            Modifier.fillMaxWidth(),
            enabled = enabled,
        )
        VideoDraftNumberField(
            draft.fadeOutSeconds,
            { onChange(draft.copy(fadeOutSeconds = it)) },
            language.videoText("Fade out", "تلاشي الخروج", "淡出"),
            0f..Float.MAX_VALUE,
            language.videoText(
                "Enter zero or a positive time",
                "أدخل صفرًا أو وقتًا موجبًا",
                "请输入零或正数时长",
            ),
            Modifier.fillMaxWidth(),
            enabled = enabled,
        )
    }
}
