package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoFilterKind
import kotlin.math.roundToInt

/** Each control edits its part of the combined temporary preview; only Apply writes it. */
@Composable
internal fun PhotoToneControls(
    state: PhotoState,
    onAction: (PhotoAction) -> Unit,
    draft: PhotoAdjustmentDraft,
    onDraft: (PhotoAdjustmentDraft) -> Unit,
) {
    val kind = draft.kind
    val range = kind.sliderRange
    val amount = draft.amount
    val command = draft.command(state.project, state.documentRevision)
    var exact by remember { mutableStateOf(false) }
    val enabled = !state.busy
    val text = amount?.let { filterValueText(kind, it) } ?: draft.text
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BASE_ADJUST_KINDS.forEach { option ->
            HearthChoiceChip(
                draft
                    .amountFor(option)
                    ?.takeIf { it != 0 }
                    ?.let {
                        "${state.filterLabel(option)} · ${filterValueText(option, it)}"
                    } ?: state.filterLabel(option),
                option == kind,
                { onDraft(draft.select(option)) },
                Modifier.hearthTag("photo.tone.${option.name.lowercase()}"),
                enabled = enabled,
            )
        }
    }
    HearthRulerSlider(
        (amount ?: 0).toFloat(),
        { onDraft(draft.withAmount(it.roundToInt().coerceIn(range.first, range.last))) },
        state.filterLabel(kind),
        text,
        Modifier.fillMaxWidth().hearthTag("photo.tone.slider"),
        range = range.first.toFloat()..range.last.toFloat(),
        step = kind.sliderStep.toFloat(),
        enabled = enabled,
        onEditValue = { exact = !exact },
    )
    if (exact || amount == null)
        HearthTextField(
            draft.text,
            {
                if (it.length <= PhotoAdjustmentDraft.MAX_INPUT_LENGTH) onDraft(draft.withText(it))
            },
            if (kind == PhotoFilterKind.EXPOSURE)
                state.text("Exact exposure · EV", "التعريض الدقيق · EV", "精确曝光 · EV")
            else state.filterLabel(kind),
            Modifier.fillMaxWidth().hearthTag("photo.tone.exact"),
            enabled = enabled,
            numeric = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            error =
                if (amount == null)
                    state.text(
                        "Enter a value within the supported range.",
                        "أدخل قيمة ضمن النطاق المدعوم.",
                        "输入支持范围内的数值。",
                    )
                else null,
            supportingText =
                if (kind == PhotoFilterKind.EXPOSURE) "−2.00 … +2.00 EV"
                else "${range.first} … ${range.last}",
        )
    state.filterCaption(kind)?.let {
        Text(it, style = HearthType.caption, color = HearthColors.textTertiary)
    }
    Text(
        when {
            state.busy -> state.text("Saving changes…", "جارٍ حفظ التغييرات…", "正在保存更改…")
            !draft.valid ->
                state.text("Invalid draft · not saved", "مسودة غير صالحة · لم تُحفظ", "无效草稿 · 未保存")
            draft.dirty -> state.text("Preview · not saved", "معاينة · لم تُحفظ", "预览 · 未保存")
            else ->
                state.text(
                    "Saved photo · choose an adjustment",
                    "الصورة المحفوظة · اختر تعديلًا",
                    "已保存照片 · 选择调整",
                )
        },
        style = HearthType.caption,
        color = if (draft.dirty) HearthColors.ember else HearthColors.textTertiary,
        modifier = Modifier.hearthTag("photo.tone.status"),
    )
    if (draft.invalidKinds.isNotEmpty())
        Text(
            state.text("Check values: ", "تحقق من القيم: ", "检查数值：") +
                draft.invalidKinds.joinToString { state.filterLabel(it) },
            style = HearthType.caption,
            color = HearthColors.ember,
            modifier = Modifier.hearthTag("photo.tone.invalid"),
        )
    PhotoDraftPreviewStatus(state, draft.dirty) {
        onAction(PhotoAction.PreviewDocument(draft.preview(state.project, state.documentRevision)))
    }
    HearthAdaptiveButtonGroup(
        listOf(
            HearthButtonAction(
                "photo.tone.reset_selected",
                state.text("Reset selected", "إعادة ضبط المحدد", "重置所选"),
                { onDraft(draft.resetSelected()) },
                variant = HearthButtonVariant.Quiet,
                enabled = enabled && amount != 0,
            ),
            HearthButtonAction(
                "photo.tone.reset",
                state.text("Cancel", "إلغاء", "取消"),
                {
                    onDraft(draft.reset())
                    onAction(PhotoAction.PreviewDocument(null))
                    onAction(PhotoAction.DraftChanged(false))
                },
                variant = HearthButtonVariant.Quiet,
                enabled = enabled && draft.dirty,
            ),
            HearthButtonAction(
                "photo.tone.apply",
                state.text("Apply changes", "تطبيق التغييرات", "应用更改"),
                {
                    if (enabled && command != null && photoDraftPreviewReady(state)) {
                        onAction(PhotoAction.ApplyBaseDraft(command))
                    }
                },
                variant = HearthButtonVariant.Primary,
                enabled = enabled && command != null && photoDraftPreviewReady(state),
            ),
        )
    )
    if (draft.dirty)
        Text(
            state.text(
                "Your settings stay when you switch filters. Preview combines them; Apply saves all changes together. Cancel discards all of them.",
                "تبقى إعداداتك عند تبديل المرشحات. المعاينة تجمعها، والتطبيق يحفظ كل التغييرات معًا. الإلغاء يلغيها جميعًا.",
                "切换滤镜会保留设置。预览会组合所有效果；应用一起保存全部更改，取消放弃全部更改。",
            ),
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
}
