package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import dev.hearth.editor.core.PhotoBlendMode
import dev.hearth.editor.core.PhotoLayer
import dev.hearth.editor.core.PhotoLayerKind
import kotlin.math.roundToInt

private enum class LayerSection {
    LAYER,
    FILTERS,
    TRANSFORM,
}

private fun PhotoState.sectionLabel(section: LayerSection): String =
    when (section) {
        LayerSection.LAYER -> text("Layer", "الطبقة", "图层")
        LayerSection.FILTERS -> text("Filters", "المرشحات", "滤镜")
        LayerSection.TRANSFORM -> text("Transform", "التحويل", "变换")
    }

/** Controls change only the temporary document; the fixed Apply/Cancel row owns saving. */
@Composable
internal fun PhotoLayerControls(
    state: PhotoState,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    val layer = session.selected
    var sectionName by
        rememberSaveable(state.project.id) { mutableStateOf(LayerSection.LAYER.name) }
    val section = LayerSection.entries.firstOrNull { it.name == sectionName } ?: LayerSection.LAYER
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (layer == null) {
            Text(
                state.text(
                    "Add an image, text or paint layer to edit it here.",
                    "أضف طبقة صورة أو نص أو رسم لتحريرها هنا.",
                    "添加图片、文字或绘制图层后可在此编辑。",
                ),
                style = HearthType.caption,
                color = HearthColors.textTertiary,
            )
            return@Column
        }
        Text(
            state.text("Selected: ", "المحددة: ", "已选：") + state.layerName(layer),
            style = HearthType.label,
            color = HearthColors.textPrimary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LayerSection.entries.forEach { option ->
                HearthChoiceChip(
                    state.sectionLabel(option),
                    section == option,
                    {
                        if (section != option) {
                            session.discardPreview()
                            sectionName = option.name
                        }
                    },
                    Modifier.hearthTag("photo.layer.section.${option.name.lowercase()}"),
                )
            }
        }
        if (session.tool == LayerTool.BRUSH || session.tool == LayerTool.ERASE)
            PhotoBrushControls(state, layer, session)
        when (section) {
            LayerSection.LAYER -> PhotoLayerBasics(state, layer, session, onAction)
            LayerSection.FILTERS -> PhotoLayerFilterControls(state, layer, session, onAction)
            LayerSection.TRANSFORM -> PhotoLayerTransformControls(state, layer, onAction)
        }
    }
}

@Composable
private fun PhotoLayerBasics(
    state: PhotoState,
    layer: PhotoLayer,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    // Blend choices are live previews. Apply later commits the absolute selected mode.
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PhotoBlendMode.entries.forEach { mode ->
            HearthChoiceChip(
                state.blendLabel(mode),
                layer.blend == mode,
                { blendCommand(layer, mode)?.let { onAction(PhotoAction.ChangeLayer(it)) } },
                Modifier.hearthTag("photo.layer.blend.${mode.name.lowercase()}"),
                enabled = !state.busy,
            )
        }
    }
    PhotoLayerOpacity(state, layer, onAction)
    PhotoLayerMaskRow(state, layer, session, onAction)
    if (layer.kind != PhotoLayerKind.PAINT) PhotoLayerPosition(state, layer, session, onAction)
    if (layer.kind == PhotoLayerKind.TEXT) PhotoLayerTextControls(state, layer, session, onAction)
    PhotoLayerArrangeControls(state, layer, session, onAction)
    HearthButton(
        state.text("Duplicate layer", "نسخ الطبقة", "复制图层"),
        { onAction(PhotoAction.ChangeLayer(duplicateCommand(layer))) },
        Modifier.hearthTag("photo.layer.duplicate"),
        icon = HearthIconName.Copy,
        variant = HearthButtonVariant.Secondary,
        enabled = !state.busy && !session.draftDirty && state.duplicateBlockedReason() == null,
        compact = true,
    )
    state.duplicateBlockedReason()?.let {
        Text(it, style = HearthType.caption, color = HearthColors.textTertiary)
    }
}

/** The slider is a draft; only Apply commits one `photo.layer.opacity` journal command. */
@Composable
private fun PhotoLayerOpacity(
    state: PhotoState,
    layer: PhotoLayer,
    onAction: (PhotoAction) -> Unit,
) {
    HearthRulerSlider(
        layer.opacityPercent.toFloat(),
        {
            opacityCommand(layer, it.roundToInt())?.let { command ->
                onAction(PhotoAction.ChangeLayer(command))
            }
        },
        state.text("Opacity", "العتامة", "不透明度"),
        "${layer.opacityPercent}%",
        Modifier.fillMaxWidth().hearthTag("photo.layer.opacity"),
        range = 0f..100f,
        step = 1f,
        enabled = !state.busy,
    )
}

@Composable
private fun PhotoLayerMaskRow(
    state: PhotoState,
    layer: PhotoLayer,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthButton(
            if (layer.masked) state.text("Remove mask", "إزالة القناع", "移除蒙版")
            else state.text("Add mask", "إضافة قناع", "添加蒙版"),
            {
                if (layer.masked) session.setMaskEditing(false)
                onAction(PhotoAction.ChangeLayer(maskCommand(layer)))
            },
            Modifier.hearthTag("photo.layer.mask.toggle"),
            icon = if (layer.masked) HearthIconName.Remove else HearthIconName.Mask,
            variant = HearthButtonVariant.Secondary,
            enabled = !state.busy,
            compact = true,
        )
        if (layer.masked)
            HearthChoiceChip(
                state.text("Brush edits the mask", "الفرشاة تحرر القناع", "画笔编辑蒙版"),
                session.maskEditing,
                { session.setMaskEditing(!session.maskEditing) },
                Modifier.hearthTag("photo.layer.mask.edit"),
                enabled = !state.busy,
            )
    }
}

/** Exact position fields; Apply commits one `photo.layer.move`. Drag with Move does the same. */
@Composable
private fun PhotoLayerPosition(
    state: PhotoState,
    layer: PhotoLayer,
    session: LayerSession,
    onAction: (PhotoAction) -> Unit,
) {
    var x by rememberSaveable(layer.id, session.generation) { mutableStateOf(layer.x.toString()) }
    var y by rememberSaveable(layer.id, session.generation) { mutableStateOf(layer.y.toString()) }
    LaunchedEffect(layer.x, layer.y) {
        if (x.toIntOrNull() != layer.x) x = layer.x.toString()
        if (y.toIntOrNull() != layer.y) y = layer.y.toString()
    }
    val toX = x.trim().toIntOrNull()
    val toY = y.trim().toIntOrNull()
    val invalid = state.text("Whole pixels only", "بكسلات صحيحة فقط", "仅限整数像素")
    fun preview(newX: String, newY: String) {
        val px = newX.trim().toIntOrNull()
        val py = newY.trim().toIntOrNull()
        val valid =
            px != null &&
                py != null &&
                px in
                    -dev.hearth.editor.core.PhotoLayers.MAX_OFFSET..dev.hearth.editor.core
                            .PhotoLayers
                            .MAX_OFFSET &&
                py in
                    -dev.hearth.editor.core.PhotoLayers.MAX_OFFSET..dev.hearth.editor.core
                            .PhotoLayers
                            .MAX_OFFSET
        session.reportInvalid(!valid)
        if (valid) moveCommand(layer, px!!, py!!)?.let { onAction(PhotoAction.ChangeLayer(it)) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HearthValueField(
            x,
            {
                x = it
                preview(it, y)
            },
            "X (px)",
            Modifier.weight(1f),
            enabled = !state.busy,
            error =
                invalid.takeIf {
                    toX == null ||
                        toX !in
                            -dev.hearth.editor.core.PhotoLayers.MAX_OFFSET..dev.hearth.editor.core
                                    .PhotoLayers
                                    .MAX_OFFSET
                },
        )
        HearthValueField(
            y,
            {
                y = it
                preview(x, it)
            },
            "Y (px)",
            Modifier.weight(1f),
            enabled = !state.busy,
            error =
                invalid.takeIf {
                    toY == null ||
                        toY !in
                            -dev.hearth.editor.core.PhotoLayers.MAX_OFFSET..dev.hearth.editor.core
                                    .PhotoLayers
                                    .MAX_OFFSET
                },
        )
    }
}

/**
 * A draft status line with its Apply button; [pending] null means the draft equals the saved value.
 */
@Composable
internal fun DraftApplyRow(state: PhotoState, pending: String?, tag: String, apply: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            pending ?: state.text("Saved", "محفوظ", "已保存"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        HearthButton(
            state.text("Apply", "تطبيق", "应用"),
            apply,
            Modifier.hearthTag(tag),
            variant = HearthButtonVariant.Secondary,
            enabled = pending != null && !state.busy,
            compact = true,
        )
    }
}
