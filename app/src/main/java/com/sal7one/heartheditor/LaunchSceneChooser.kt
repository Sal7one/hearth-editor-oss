package com.sal7one.heartheditor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LaunchSceneChooser(
    review: CraftLaunchReview, language: AppLanguage, enabled: Boolean, onScene: (Int) -> Unit,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            tr("Review all five scenes", "راجع المشاهد الخمسة", "查看五幕") +
                " · " + videoAssistantFrameTime(review.cues.last().end),
            style = HearthType.label, color = HearthColors.textPrimary,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            review.cues.forEachIndexed { i, cue ->
                HearthChoiceChip("${i+1} · ${videoAssistantFrameTime(cue.start)}", i == review.focus,
                    { onScene(i) }, Modifier.hearthTag("brag.scene.$i"), enabled = enabled)
            }
        }
        Text(review.story.beats[review.focus], style = HearthType.title, color = HearthColors.ember)
        Text(tr("Share copy · select to copy", "نص المشاركة · حدده للنسخ", "分享文案 · 选择复制"),
            style = HearthType.caption, color = HearthColors.textSecondary)
        SelectionContainer {
            Text(review.story.beats.joinToString(" · "), style = HearthType.body, color = HearthColors.textPrimary)
        }
        Text(tr("Apply adds five titles on a new track. Discard to revise the script.",
            "يضيف التطبيق خمسة عناوين على مسار جديد. ألغِ المعاينة لتعديل النص.",
            "应用将在新轨道添加五个标题。放弃预览可修改文案。"),
            style = HearthType.caption, color = HearthColors.textSecondary)
    }
}
