package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

/** Always-visible Apply/Cancel boundary outside the scrollable layer inspector. */
@Composable
internal fun PhotoLayerDraftBar(
    state: PhotoState,
    draft: PhotoLayerDraft,
    invalid: Boolean,
    stale: Boolean,
    saving: Boolean,
    notice: String?,
    onRetry: () -> Unit,
    onChoice: (apply: Boolean) -> Unit,
) {
    if (!draft.dirty && !invalid) {
        notice?.let {
            Text(
                it,
                color = HearthColors.textSecondary,
                style = HearthType.caption,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        return
    }
    val status =
        when {
            stale ->
                state.text(
                    "Photo changed · cancel and review again",
                    "تغيّرت الصورة · ألغِ المعاينة وراجع مجددًا",
                    "照片已更改 · 请取消后重新预览",
                )
            invalid -> state.text("Correct the fields or cancel", "صحّح الحقول أو ألغِ", "请修正输入或取消")
            saving || state.busy -> state.text("Saving…", "جارٍ الحفظ…", "正在保存…")
            state.previewPending ->
                state.text("Rendering preview…", "جارٍ عرض المعاينة…", "正在生成预览…")
            state.previewError != null -> state.previewError
            draft.kind == LayerDraftKind.STROKE ->
                state.text(
                    "Stroke preview · Apply or Cancel before drawing again",
                    "معاينة ضربة الفرشاة · طبّق أو ألغِ قبل الرسم مجددًا",
                    "笔画预览 · 再次绘制前请应用或取消",
                )
            else -> state.text("Preview · not saved", "معاينة · لم تُحفظ", "预览 · 未保存")
        }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            status,
            color =
                if (stale || invalid || state.previewError != null) HearthColors.danger
                else HearthColors.textSecondary,
            style = HearthType.caption,
        )
        if (state.previewError != null && !invalid && !stale)
            HearthButton(
                state.text("Retry preview", "إعادة المعاينة", "重新预览"),
                onRetry,
                variant = HearthButtonVariant.Quiet,
                compact = true,
                enabled = !saving && !state.busy,
            )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthButton(
                state.text("Cancel", "إلغاء", "取消"),
                { onChoice(false) },
                Modifier.weight(1f).hearthTag("photo.layer.draft.cancel"),
                variant = HearthButtonVariant.Secondary,
                compact = true,
                enabled = !saving && !state.busy,
            )
            HearthButton(
                state.text("Apply", "تطبيق", "应用"),
                { onChoice(true) },
                Modifier.weight(1f).hearthTag("photo.layer.draft.apply"),
                compact = true,
                enabled =
                    draft.dirty &&
                        !invalid &&
                        !stale &&
                        !saving &&
                        !state.busy &&
                        !state.previewPending &&
                        state.previewError == null &&
                        state.previewImage != null,
            )
        }
    }
}
