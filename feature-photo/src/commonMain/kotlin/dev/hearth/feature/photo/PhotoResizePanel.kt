package dev.hearth.feature.photo

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.DocumentCommand

@Composable
internal fun PhotoResizePanel(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    draft: ResizeDraft,
    onDraft: (ResizeDraft) -> Unit,
    widthValid: Boolean,
    onWidthValid: (Boolean) -> Unit,
    heightValid: Boolean,
    onHeightValid: (Boolean) -> Unit,
    onReset: () -> Unit,
) {
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            state.text("Resize", "تغيير الحجم", "调整大小"),
            style = HearthType.headline,
            color = HearthColors.textPrimary,
        )
        Text(
            "${state.width} × ${state.height} px",
            style = HearthType.numeric,
            color = HearthColors.textSecondary,
        )
        BoxWithConstraints {
            val columns = cropFieldColumns(maxWidth.value, fontScale)
            if (columns == 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResizeWidthField(
                        state,
                        draft,
                        onDraft,
                        onWidthValid,
                        Modifier.fillMaxWidth(),
                    )
                    ResizeHeightField(
                        state,
                        draft,
                        onDraft,
                        onHeightValid,
                        Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResizeWidthField(
                        state,
                        draft,
                        onDraft,
                        onWidthValid,
                        Modifier.weight(1f),
                    )
                    ResizeHeightField(
                        state,
                        draft,
                        onDraft,
                        onHeightValid,
                        Modifier.weight(1f),
                    )
                }
            }
        }
        HearthButton(
            if (draft.keepAspect) state.text("Aspect ratio locked", "نسبة الأبعاد مقفلة", "锁定宽高比")
            else state.text("Aspect ratio unlocked", "نسبة الأبعاد مفتوحة", "解锁宽高比"),
            { onDraft(draft.copy(keepAspect = !draft.keepAspect)) },
            variant = HearthButtonVariant.Quiet,
            enabled = !state.busy,
            compact = true,
        )
        if (
            widthValid &&
                heightValid &&
                !draft.valid &&
                (draft.width != state.width || draft.height != state.height)
        ) {
            Text(
                state.text(
                    "Maximum 12 MP and 16,384 px per side.",
                    "الحد الأقصى 12 ميغابكسل و16384 بكسل لكل ضلع.",
                    "最多 1200 万像素，每边不超过 16384 像素。",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
        }
        Text(
            state.text(
                "Live preview · Apply saves the new size. Cancel restores the saved image; your original stays unchanged.",
                "معاينة مباشرة · التطبيق يحفظ الحجم الجديد. الإلغاء يعيد الصورة المحفوظة وتبقى الأصلية كما هي.",
                "实时预览 · 应用后保存新尺寸，取消可恢复已保存的图像；原图保留。",
            ),
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
        if (resizeDraftDirty(draft, widthValid, heightValid)) {
            Text(
                state.text(
                    "Apply or cancel before switching tools.",
                    "طبّق التعديل أو ألغِه قبل تبديل الأدوات.",
                    "切换工具前请应用或取消。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        PhotoDraftPreviewStatus(state, resizeDraftDirty(draft, widthValid, heightValid)) {
            if (widthValid && heightValid && draft.valid)
                onAction(
                    PhotoAction.PreviewDocument(
                        DocumentCommand.AddPhotoEdit(draft.edit()).applyTo(state.project)
                    )
                )
        }
        HearthButton(
            state.text("Cancel", "إلغاء", "取消"),
            onReset,
            variant = HearthButtonVariant.Quiet,
            enabled = !state.busy && resizeDraftDirty(draft, widthValid, heightValid),
            compact = true,
            modifier = Modifier.hearthTag("photo.resize.reset"),
        )
        HearthButton(
            state.text("Apply resize", "تطبيق تغيير الحجم", "应用调整大小"),
            {
                if (
                    !state.busy &&
                        widthValid &&
                        heightValid &&
                        draft.valid &&
                        photoDraftPreviewReady(state)
                )
                    onAction(PhotoAction.ApplyBaseDraft(DocumentCommand.AddPhotoEdit(draft.edit())))
            },
            icon = HearthIconName.Resize,
            enabled =
                !state.busy &&
                    widthValid &&
                    heightValid &&
                    draft.valid &&
                    photoDraftPreviewReady(state),
            modifier = Modifier.hearthTag("photo.resize.apply"),
        )
    }
}

@Composable
private fun ResizeWidthField(
    state: PhotoState,
    draft: ResizeDraft,
    onDraft: (ResizeDraft) -> Unit,
    onValid: (Boolean) -> Unit,
    modifier: Modifier,
) {
    HearthIntegerField(
        draft.width,
        1..16_384,
        state.text("Width", "العرض", "宽度"),
        { onDraft(draft.withWidth(it)) },
        modifier,
        "px",
        state.text("Enter a whole number", "أدخل عددًا صحيحًا", "输入整数"),
        state.text("Use 1–16,384 px", "استخدم 1–16384 بكسل", "范围为 1–16384 像素"),
        onValid,
        enabled = !state.busy,
    )
}

@Composable
private fun ResizeHeightField(
    state: PhotoState,
    draft: ResizeDraft,
    onDraft: (ResizeDraft) -> Unit,
    onValid: (Boolean) -> Unit,
    modifier: Modifier,
) {
    HearthIntegerField(
        draft.height,
        1..16_384,
        state.text("Height", "الارتفاع", "高度"),
        { onDraft(draft.withHeight(it)) },
        modifier,
        "px",
        state.text("Enter a whole number", "أدخل عددًا صحيحًا", "输入整数"),
        state.text("Use 1–16,384 px", "استخدم 1–16384 بكسل", "范围为 1–16384 像素"),
        onValid,
        enabled = !state.busy,
    )
}
