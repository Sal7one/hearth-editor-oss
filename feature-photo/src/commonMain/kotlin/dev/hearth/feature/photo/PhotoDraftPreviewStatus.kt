package dev.hearth.feature.photo

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.hearth.core.ui.*

/**
 * Pending frames stay visible; only a finished preview may enable Apply. The host rechecks the
 * exact candidate.
 */
internal fun photoDraftPreviewReady(state: PhotoState): Boolean =
    state.previewImage != null && !state.previewPending && state.previewError == null

@Composable
internal fun PhotoDraftPreviewStatus(
    state: PhotoState,
    dirty: Boolean,
    onRetry: (() -> Unit)? = null,
) {
    if (!dirty) return
    Text(
        when {
            state.previewError != null -> state.previewError
            state.previewPending ->
                state.text("Updating preview…", "جارٍ تحديث المعاينة…", "正在更新预览…")
            state.previewImage != null ->
                state.text("Preview ready · not saved", "المعاينة جاهزة · لم تُحفظ", "预览已就绪 · 未保存")
            else ->
                state.text(
                    "Enter valid changes to preview them.",
                    "أدخل تغييرات صالحة لمعاينتها.",
                    "输入有效更改以预览。",
                )
        },
        style = HearthType.caption,
        color = if (state.previewError != null) HearthColors.ember else HearthColors.textTertiary,
    )
    if (state.previewError != null && onRetry != null)
        HearthButton(
            state.text("Retry preview", "إعادة المعاينة", "重新预览"),
            onRetry,
            variant = HearthButtonVariant.Quiet,
            compact = true,
            enabled = !state.busy,
        )
}
