package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

@Composable
internal fun PhotoAdjustmentPanel(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    draft: PhotoAdjustmentDraft,
    onDraft: (PhotoAdjustmentDraft) -> Unit,
) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.text("Adjust", "ضبط", "调整"),
                style = HearthType.headline,
                color = HearthColors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                photoEditCount(state.project.photoEdits.size, state.language),
                style = HearthType.numeric,
                color = HearthColors.textTertiary,
            )
        }
        val savedBlackAndWhite = state.project.blackAndWhiteEnabled()
        val blackAndWhite = draft.blackAndWhite ?: savedBlackAndWhite
        Text(
            state.text("Color filter", "مرشح اللون", "色彩滤镜"),
            style = HearthType.label,
            color = HearthColors.textSecondary,
        )
        HearthChoiceRow {
            PhotoFilterOption(
                state.text("None · original color", "بلا مرشح · اللون الأصلي", "无 · 原始颜色"),
                selected = !blackAndWhite,
                busy = state.busy,
            ) {
                onDraft(draft.withColor(false, savedBlackAndWhite))
            }
            PhotoFilterOption(
                state.text("Black & white", "أبيض وأسود", "黑白"),
                selected = blackAndWhite,
                busy = state.busy,
            ) {
                onDraft(draft.withColor(true, savedBlackAndWhite))
            }
        }
        Text(
            state.text(
                "New adjustments start at zero. Preview combines all your settings. Apply saves them together; Cancel restores your saved photo.",
                "تبدأ التعديلات الجديدة من الصفر. المعاينة تجمع كل إعداداتك. التطبيق يحفظها معًا والإلغاء يعيد صورتك المحفوظة.",
                "新调整从零开始。预览组合全部设置，应用一起保存，取消恢复已保存的照片。",
            ),
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
        PhotoToneControls(state, onAction, draft, onDraft)
    }
}
