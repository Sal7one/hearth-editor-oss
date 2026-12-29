package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.hearth.core.ai.models.LocalPreviewVerdict
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

/** The coordinator owns both previews. A model preference never applies an edit. */
@Composable
internal fun LocalPreviewReview(
    report: LocalPreviewReport?,
    language: AppLanguage,
    photo: Boolean,
    onCompare: () -> Unit,
    onRefine: (stronger: Boolean) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    Column(
        Modifier.fillMaxWidth().hearthTag("workshop.local.review"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (report != null) {
            val verdict = when (report.verdict) {
                LocalPreviewVerdict.AFTER -> tr(
                    "The edit looks closer to your request.",
                    "يبدو التعديل أقرب إلى طلبك.",
                    "编辑后的效果看起来更符合你的要求。",
                )
                LocalPreviewVerdict.BEFORE -> tr(
                    "The original looks closer to your request.",
                    "يبدو الأصل أقرب إلى طلبك.",
                    "原始画面看起来更符合你的要求。",
                )
                LocalPreviewVerdict.UNCERTAIN -> tr(
                    "No clear preference. Check both previews.",
                    "لم يتضح أيهما أفضل. راجع المعاينتين.",
                    "没有明显偏好，请检查两张预览。",
                )
                null -> tr(
                    "Couldn’t compare the previews. Try again or review them yourself.",
                    "تعذّرت المقارنة. أعد المحاولة أو راجع المعاينتين بنفسك.",
                    "无法比较预览。请重试或自行检查。",
                )
            }
            Text(
                "${report.backend.label} · $verdict",
                Modifier.hearthTag("workshop.local.verdict").semantics { liveRegion = LiveRegionMode.Polite },
                style = HearthType.label,
                color = if (report.verdict == null) HearthColors.warning else HearthColors.textPrimary,
            )
            if (report.triedVariant) Text(
                if (report.changed) tr(
                    "A different strength worked better. Review the updated preview before applying.",
                    "أعطت شدة أخرى نتيجة أفضل. راجع المعاينة الجديدة قبل التطبيق.",
                    "另一种强度效果更好，请先检查更新的预览再应用。",
                ) else tr(
                    "Tried a different strength and kept the previous preview.",
                    "جرّب النموذج شدة أخرى وأبقى المعاينة السابقة.",
                    "已尝试其他强度，并保留了之前的预览。",
                ),
                style = HearthType.caption, color = HearthColors.textSecondary,
            )
        }
        if (!photo) Text(
            tr(
                "One frame only. Check timing and audio separately.",
                "تقتصر المقارنة على إطار واحد. راجع التوقيت والصوت بشكل منفصل.",
                "仅比较一帧。请另行检查时序和音频。",
            ),
            style = HearthType.caption, color = HearthColors.textSecondary,
        )
        HearthButton(
            if (report?.verdict == null) tr("Compare on device", "قارن على الجهاز", "在设备上比较")
            else tr("Compare again on device", "أعد المقارنة على الجهاز", "在设备上重新比较"),
            onCompare,
            Modifier.fillMaxWidth().hearthTag("workshop.local.compare"),
            variant = HearthButtonVariant.Quiet,
            compact = true,
        )
        if (report?.canRefine == true) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthButton(
                    tr("Try gentler", "جرّب شدة أقل", "尝试减弱"),
                    { onRefine(false) },
                    Modifier.weight(1f).hearthTag("workshop.local.gentler"),
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
                HearthButton(
                    tr("Try stronger", "جرّب شدة أعلى", "尝试增强"),
                    { onRefine(true) },
                    Modifier.weight(1f).hearthTag("workshop.local.stronger"),
                    variant = HearthButtonVariant.Secondary,
                    compact = true,
                )
            }
        }
    }
}
