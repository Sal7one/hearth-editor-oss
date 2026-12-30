package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/*
 * Selection & Background Studio backed natively by PhotoCraft Rust:
 * 1-tap Remove Background (`layer.removeBackground`), 1-tap Select Subject (`select.subject`),
 * Select All (`select.all`), Magic Wand (`select.magicWand`), Freehand Lasso (`select.lasso`),
 * Magnetic Lasso (`select.magneticLasso`), Object Select (`select.object`), Rectangle/Ellipse
 * Marquee (`select.rect`), Feather/Invert/Expand/Contract/Smooth/Border/Deselect, Layer via
 * Copy/Cut (`layer.new.layerViaCopy`, `layer.new.layerViaCut`), Mask from Selection
 * (`layer.layerMask.revealSelection`), Content-Aware Fill (`edit.contentAwareFill`), and Define
 * Custom Brush from Selection (`brush.defineFromSelection`).
 */

private data class SelectToolSpec(val id: String, val en: String, val ar: String, val zh: String, val ellipse: Boolean = false)

private val selectToolSpecs = listOf(
    SelectToolSpec("select.magicWand", "Magic Wand", "عصا سحرية", "魔棒"),
    SelectToolSpec(PHOTO_SELECTION_BRUSH, "Brush", "فرشاة", "画笔"),
    SelectToolSpec("select.lasso", "Lasso", "تحديد حر", "套索"),
    SelectToolSpec("select.magneticLasso", "Magnetic", "مغناطيسي", "磁性套索"),
    SelectToolSpec("select.object", "Object", "تحديد كائن", "对象选择"),
    SelectToolSpec("select.rect", "Rect", "مستطيل", "矩形"),
    SelectToolSpec("select.ellipse", "Ellipse", "بيضاوي", "椭圆", ellipse = true),
)

internal fun photoSelectionPanelSupports(id: String): Boolean = selectToolSpecs.any { it.id == id }

@Composable
internal fun PhotoSelectionPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
) {
    val allToolIds = remember(state.tools) { state.tools.map { it.id }.toSet() }
    val available = remember(state.tools) { state.tools.filter { it.enabled }.map { it.id }.toSet() }
    var activeMode by rememberSaveable(state.projectId) {
        mutableStateOf(state.selectedTool?.takeIf(::photoSelectionPanelSupports) ?: "select.magicWand")
    }
    var featherPx by rememberSaveable(state.projectId) { mutableStateOf(6f) }
    val enabled = !state.busy && state.canvasGeometryStable

    LaunchedEffect(state.projectId, activeMode) {
        val cmd = if (activeMode == "select.ellipse") "select.rect" else activeMode
        if (state.selectedTool != cmd && cmd in available) {
            onAction(CraftAction.SelectTool(cmd))
        }
        // Only configure shape mode (`ellipse`); never carry stale x/y/width/height that would stage a phantom selection.
        if (activeMode == "select.ellipse") {
            onAction(CraftAction.Parameters("select.rect", """{"ellipse":true}"""))
        } else if (activeMode == "select.rect") {
            onAction(CraftAction.Parameters("select.rect", """{"ellipse":false}"""))
        }
    }

    val hasSel = "select.deselect" !in state.stagedTools && (
        state.photoSelectionBounds != null ||
            state.photoSelectionContext?.hasSelection == true ||
            state.stagedTools.any { it.startsWith("select.") && it != "select.deselect" }
        )

    // 0. Animated Active Selection status strip with pixel bounds (clean button, no checkmark)
    AnimatedVisibility(
        visible = hasSel,
        enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val bounds = state.photoSelectionBounds
        val boundsLabel =
            if (bounds != null && bounds.width > 0 && bounds.height > 0)
                state.text(
                    "Selection · ${bounds.width} × ${bounds.height} px",
                    "تحديد نشط · ${bounds.width} × ${bounds.height} بكسل",
                    "当前选区 · ${bounds.width} × ${bounds.height} px",
                )
            else
                state.text("Selection active", "تحديد نشط", "选区已激活")
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(HearthColors.ember.copy(alpha = 0.12f))
                .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                boundsLabel,
                style = HearthType.caption,
                color = HearthColors.ember,
                modifier = Modifier.weight(1f),
            )
            HearthButton(
                state.text("Clear ✕", "إلغاء ✕", "清除 ✕"),
                { onAction(CraftAction.ClearSelection) },
                variant = HearthButtonVariant.Secondary,
                enabled = !state.busy,
                compact = true,
            )
        }
    }

    // 1. One-tap smart background & subject actions (Content-Aware Fill requires an active selection)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if ("layer.removeBackground" in available) {
            HearthButton(
                state.text("Remove BG", "إزالة الخلفية", "移除背景"),
                { onAction(CraftAction.Gesture("layer.removeBackground", "{}")) },
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
                compact = true,
            )
        }
        if ("select.subject" in available) {
            HearthButton(
                state.text("Select Subject", "تحديد العنصر", "选择主体"),
                { onAction(CraftAction.Gesture("select.subject", "{}")) },
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
                compact = true,
            )
        }
        if (!hasSel && "select.all" in available) {
            HearthButton(
                state.text("Select All", "تحديد الكل", "全选"),
                { onAction(CraftAction.Gesture("select.all", "{}")) },
                Modifier.hearthTag("craft.select.all"),
                variant = HearthButtonVariant.Secondary,
                enabled = enabled,
                compact = true,
            )
        }
        if (hasSel && "edit.contentAwareFill" in allToolIds) {
            HearthButton(
                state.text("Content-Aware Fill", "تعبئة ذكية", "内容识别填充"),
                { onAction(CraftAction.Gesture("edit.contentAwareFill", "{}")) },
                variant = HearthButtonVariant.Primary,
                enabled = enabled && hasSel,
                compact = true,
            )
        }
        HearthButton(
            if (hasSel) state.text("Vectorize Selection", "تحويل التحديد لـ SVG", "矢量化选区")
            else state.text("Sticker SVG", "ملصق SVG", "贴纸 SVG"),
            {
                onAction(
                    CraftAction.OpenVectorizeStudio(
                        scope = if (hasSel) CraftVectorizeScope.SELECTION else CraftVectorizeScope.CUTOUT,
                        mode = CraftVectorizeMode.LOGO,
                        autoStart = state.svgStudio.configured,
                    )
                )
            },
            variant = HearthButtonVariant.Secondary,
            icon = HearthIconName.Vectorize,
            enabled = enabled && !state.svgStudio.running,
            compact = true,
        )
    }

    // 2. Interactive selection tool strip
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        selectToolSpecs.filter { (if (it.ellipse) "select.rect" else it.id) in available }.forEach { spec ->
            HearthChoiceChip(
                state.text(spec.en, spec.ar, spec.zh),
                activeMode == spec.id,
                { activeMode = spec.id },
                Modifier.hearthTag(hearthSafeTag("craft.select.mode", spec.id)),
                enabled = enabled,
            )
        }
    }

    if (activeMode == PHOTO_SELECTION_BRUSH && PHOTO_SELECTION_BRUSH in available) {
        PhotoSelectionBrushControls(state, enabled, onAction)
    }

    // 3. Magic Wand tolerance + Contiguous toggle
    AnimatedVisibility(
        visible = activeMode == "select.magicWand",
        enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val cur = state.parameters["select.magicWand"]?.let(::parseCraftParameters)
        val tol = ((cur?.get("tolerance") as? JsonPrimitive)?.doubleOrNull ?: 32.0).toFloat().coerceIn(0f, 255f)
        val contig = (cur?.get("contiguous") as? JsonPrimitive)?.booleanOrNull ?: true
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(
                    state.text("Contiguous", "متصل", "连续"),
                    contig,
                    {
                        val next = buildJsonObject { put("tolerance", tol.roundToInt()); put("contiguous", !contig); put("antiAlias", true) }
                        onAction(CraftAction.Parameters("select.magicWand", next.toString()))
                    },
                    enabled = enabled,
                )
            }
            HearthRulerSlider(
                tol,
                { v ->
                    val next = buildJsonObject { put("tolerance", v.roundToInt()); put("contiguous", contig); put("antiAlias", true) }
                    onAction(CraftAction.Parameters("select.magicWand", next.toString()))
                },
                state.text("Wand tolerance", "تسامح العصا السحرية", "魔棒容差"),
                "${tol.roundToInt()}",
                range = 0f..255f,
                step = 1f,
                enabled = enabled,
            )
        }
    }

    // 4. Modify & use active selection (Feather, Invert, Expand, Contract, Smooth, Border, Layer via Copy/Cut, Mask Selection, Make Brush, Deselect)
    AnimatedVisibility(
        visible = hasSel,
        enter = fadeIn(hearthMotionSpec(HearthMotion.standardMillis)) + expandVertically(hearthMotionSpec(HearthMotion.standardMillis)),
        exit = fadeOut(hearthMotionSpec(HearthMotion.quickMillis)) + shrinkVertically(hearthMotionSpec(HearthMotion.quickMillis)),
    ) {
        val canCopyLayer = "layer.new.layerViaCopy" in available
        val canCutLayer = "layer.new.layerViaCut" in available
        val canMaskSelection = "layer.layerMask.revealSelection" in allToolIds
        val hasBrushDefine = "brush.defineFromSelection" in allToolIds
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HearthRulerSlider(
                featherPx,
                { featherPx = it },
                state.text("Feather radius", "نعومة الحافة", "羽化半径"),
                "${featherPx.roundToInt()} px",
                range = 1f..60f,
                step = 1f,
                enabled = enabled,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChoiceChip(
                    state.text("Feather ${featherPx.roundToInt()}px", "تنعيم ${featherPx.roundToInt()}px", "羽化"),
                    false,
                    { onAction(CraftAction.Gesture("select.modify.feather", """{"radius":${featherPx.roundToInt()}}""")) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Invert", "عكس", "反选"),
                    false,
                    { onAction(CraftAction.Gesture("select.inverse", "{}")) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Expand", "توسيع", "扩展"),
                    false,
                    { onAction(CraftAction.Gesture("select.modify.expand", """{"radius":8}""")) },
                    enabled = enabled,
                )
                HearthChoiceChip(
                    state.text("Contract", "تقليص", "收缩"),
                    false,
                    { onAction(CraftAction.Gesture("select.modify.contract", """{"radius":8}""")) },
                    enabled = enabled,
                )
                if ("select.modify.smooth" in allToolIds) {
                    HearthChoiceChip(
                        state.text("Smooth", "تمليس", "平滑"),
                        false,
                        { onAction(CraftAction.Gesture("select.modify.smooth", """{"radius":4}""")) },
                        Modifier.hearthTag("craft.select.smooth"),
                        enabled = enabled,
                    )
                }
                if ("select.modify.border" in allToolIds) {
                    HearthChoiceChip(
                        state.text("Border", "إطار", "边界"),
                        false,
                        { onAction(CraftAction.Gesture("select.modify.border", """{"radius":6}""")) },
                        Modifier.hearthTag("craft.select.border"),
                        enabled = enabled,
                    )
                }
                HearthChoiceChip(
                    state.text("Deselect", "إلغاء التحديد", "取消选择"),
                    false,
                    { onAction(CraftAction.ClearSelection) },
                    enabled = !state.busy,
                )
            }
            if (canCopyLayer || canCutLayer || canMaskSelection || hasBrushDefine) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canCopyLayer) {
                        HearthChoiceChip(
                            state.text("Layer via Copy", "طبقة بالنسخ", "拷贝到新图层"),
                            false,
                            { onAction(CraftAction.Gesture("layer.new.layerViaCopy", "{}")) },
                            Modifier.hearthTag("craft.select.layer_via_copy"),
                            enabled = enabled,
                        )
                    }
                    if (canCutLayer) {
                        HearthChoiceChip(
                            state.text("Layer via Cut", "طبقة بالقص", "剪切到新图层"),
                            false,
                            { onAction(CraftAction.Gesture("layer.new.layerViaCut", "{}")) },
                            Modifier.hearthTag("craft.select.layer_via_cut"),
                            enabled = enabled,
                        )
                    }
                    if (canMaskSelection) {
                        HearthChoiceChip(
                            state.text("Mask Selection", "قناع التحديد", "选区蒙版"),
                            false,
                            { onAction(CraftAction.Gesture("layer.layerMask.revealSelection", "{}")) },
                            Modifier.hearthTag("craft.select.mask_selection"),
                            enabled = enabled,
                        )
                    }
                    if (hasBrushDefine) {
                        HearthChoiceChip(
                            state.text("Make Brush", "حفظ كفرشاة", "定义画笔"),
                            false,
                            { onAction(CraftAction.Gesture("brush.defineFromSelection", """{"name":"Selection Stamp"}""")) },
                            enabled = enabled && "brush.defineFromSelection" in available,
                        )
                    }
                }
            }
        }
    }
}
