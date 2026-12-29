package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerTransform
import kotlin.math.roundToInt

/*
 * The three layer-panel sections the controls sheet switches between. Each control builds exactly
 * one journal command from the saved layer record it was shown, so a stale screen is refused by the
 * document instead of changing different state. Added while integrating the alpha.5 layer slice;
 * the command builders themselves live in PhotoLayerCommands.kt, PhotoLayerTransformCommands.kt and
 * PhotoFilterCatalog.kt and carry their own tests.
 */

/** Selecting a filter only selects its control. The layer retains all saved and draft amounts. */
@Composable
internal fun PhotoLayerFilterControls(
    state: PhotoState,
    layer: PhotoLayer,
    @Suppress("UNUSED_PARAMETER") session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    var kindName by
        rememberSaveable(state.project.id, layer.id) {
            mutableStateOf(LAYER_FILTER_KINDS.first().name)
        }
    val kind = photoFilterKindOrDefault(kindName)
    val draft = layer.filterAmount(kind) ?: 0
    val range = kind.sliderRange
    val amountText = filterValueText(kind, draft)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LAYER_FILTER_KINDS.forEach { option ->
            HearthChoiceChip(
                state.filterChipLabel(layer, option),
                option == kind,
                {
                    kindName = option.name
                },
                Modifier.hearthTag("photo.layer.filter.${option.name.lowercase()}"),
                enabled = !state.busy,
            )
        }
    }
    HearthRulerSlider(
        draft.toFloat(),
        {
            filterCommand(layer, kind, it.roundToInt())?.let { c ->
                onAction(PhotoAction.ChangeLayer(c))
            }
        },
        state.filterLabel(kind),
        amountText,
        Modifier.fillMaxWidth().hearthTag("photo.layer.filter.slider"),
        range = range.first.toFloat()..range.last.toFloat(),
        step = kind.sliderStep.toFloat(),
        enabled = !state.busy,
    )
    state.filterCaption(kind)?.let {
        Text(it, style = HearthType.caption, color = HearthColors.textTertiary)
    }
    HearthButton(
        state.text("Remove selected filter", "إزالة المرشح المحدد", "移除所选滤镜"),
        { filterResetCommand(layer, kind)?.let { onAction(PhotoAction.ChangeLayer(it)) } },
        Modifier.hearthTag("photo.layer.filter.remove"),
        variant = HearthButtonVariant.Quiet,
        enabled = !state.busy && layer.filterAmount(kind) != null,
        compact = true,
    )
    if (layer.filters.isNotEmpty()) {
        Text(
            state.filterCountText(layer.filters.size),
            style = HearthType.numeric,
            color = HearthColors.textTertiary,
        )
    }
}

/**
 * Transform section: flips, quarter turns, a bounded scale slider and Reset, or why it is blocked.
 */
@Composable
internal fun PhotoLayerTransformControls(
    state: PhotoState,
    layer: PhotoLayer,
    onAction: (PhotoAction) -> Unit,
) {
    val editor = state.transformEditor(layer)
    editor.block?.let {
        Text(
            state.transformBlockText(it),
            style = HearthType.caption,
            color = HearthColors.textTertiary,
        )
    }
    val draftScale = layer.transform.scalePercent
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HearthChoiceChip(
            state.text("Flip ↔", "انعكاس ↔", "左右翻转"),
            layer.transform.flipHorizontal,
            { editor.flip(horizontal = true)?.let { c -> onAction(PhotoAction.ChangeLayer(c)) } },
            Modifier.hearthTag("photo.layer.transform.flip_h"),
            enabled = !state.busy && editor.flip(horizontal = true) != null,
        )
        HearthChoiceChip(
            state.text("Flip ↕", "انعكاس ↕", "上下翻转"),
            layer.transform.flipVertical,
            { editor.flip(horizontal = false)?.let { c -> onAction(PhotoAction.ChangeLayer(c)) } },
            Modifier.hearthTag("photo.layer.transform.flip_v"),
            enabled = !state.busy && editor.flip(horizontal = false) != null,
        )
        HearthChoiceChip(
            state.text("Turn ⟳", "تدوير ⟳", "旋转 ⟳"),
            false,
            { editor.rotate(clockwise = true)?.let { c -> onAction(PhotoAction.ChangeLayer(c)) } },
            Modifier.hearthTag("photo.layer.transform.rotate"),
            enabled = !state.busy && editor.rotate(clockwise = true) != null,
        )
        HearthChoiceChip(
            state.text("Reset", "إعادة ضبط", "重置"),
            layer.transform.isIdentity,
            { editor.reset()?.let { c -> onAction(PhotoAction.ChangeLayer(c)) } },
            Modifier.hearthTag("photo.layer.transform.reset"),
            enabled = !state.busy && editor.reset() != null,
        )
    }
    val scaleRange =
        PhotoLayerTransform.MIN_SCALE_PERCENT..(editor.maxScale
                ?: PhotoLayerTransform.MAX_SCALE_PERCENT)
    HearthRulerSlider(
        draftScale.toFloat(),
        {
            editor.scale(it.roundToInt().coerceIn(scaleRange.first, scaleRange.last))?.let { c ->
                onAction(PhotoAction.ChangeLayer(c))
            }
        },
        state.text("Scale", "الحجم", "缩放"),
        "$draftScale%",
        Modifier.fillMaxWidth().hearthTag("photo.layer.transform.scale"),
        range = scaleRange.first.toFloat()..scaleRange.last.toFloat(),
        step = 1f,
        enabled = !state.busy && editor.block == null,
    )
}

/** Arrange section: the four stack moves; each enabled button commits one reorder command. */
@Composable
internal fun PhotoLayerArrangeControls(
    state: PhotoState,
    layer: PhotoLayer,
    @Suppress("UNUSED_PARAMETER") session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ArrangeMove.entries.forEach { move ->
            HearthChoiceChip(
                state.arrangeLabel(move),
                false,
                {
                    state.arrangeCommand(layer, move)?.let {
                        onAction(PhotoAction.ChangeLayer(it))
                    }
                },
                Modifier.hearthTag("photo.layer.arrange.${move.name.lowercase()}"),
                enabled = !state.busy && state.arrangeCommand(layer, move) != null,
            )
        }
    }
}

private fun PhotoState.arrangeLabel(move: ArrangeMove): String =
    when (move) {
        ArrangeMove.FRONT -> text("Front", "الأمام", "最前")
        ArrangeMove.FORWARD -> text("Forward", "للأمام", "上移")
        ArrangeMove.BACKWARD -> text("Backward", "للخلف", "下移")
        ArrangeMove.BACK -> text("Back", "الخلف", "最后")
    }
