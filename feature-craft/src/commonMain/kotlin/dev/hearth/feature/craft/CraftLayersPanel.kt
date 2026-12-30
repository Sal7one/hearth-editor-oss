package dev.hearth.feature.craft

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*
import kotlin.math.roundToInt

private fun layerLabelAccent(labelColor: String): Color? = when (labelColor.lowercase()) {
    "red" -> Color(0xFFFF5A5F)
    "orange" -> Color(0xFFFF9500)
    "yellow" -> Color(0xFFFFD60A)
    "green" -> Color(0xFF34C759)
    "seafoam" -> Color(0xFF4FD1C5)
    "blue" -> Color(0xFF4E8CFF)
    "indigo" -> Color(0xFF6366F1)
    "magenta" -> Color(0xFFEC4899)
    "fuchsia" -> Color(0xFFD946EF)
    "violet" -> Color(0xFFA855F7)
    "gray" -> Color(0xFF8E8E93)
    else -> null
}

private fun layerTypeAccent(type: String): Color = when {
    type.equals("Type", true) -> Color(0xFFF5B041)
    type.equals("Shape", true) -> Color(0xFF4E8CFF)
    type.equals("Adjustment", true) -> Color(0xFFA855F7)
    type.equals("Filter", true) -> Color(0xFF38BDF8)
    type.equals("Group", true) -> Color(0xFF4FD1C5)
    type.equals("Smart Object", true) -> Color(0xFF34C759)
    else -> HearthColors.ember
}

private val layerTagSwatches = listOf(
    "none" to Color.Transparent,
    "red" to Color(0xFFFF5A5F),
    "orange" to Color(0xFFFF9500),
    "yellow" to Color(0xFFFFD60A),
    "green" to Color(0xFF34C759),
    "blue" to Color(0xFF4E8CFF),
    "violet" to Color(0xFFA855F7),
    "gray" to Color(0xFF8E8E93),
)

@Composable
internal fun CraftLayersPanel(
    state: CraftWorkspaceState,
    onAction: (CraftAction) -> Unit,
    draggingLayer: Boolean = false,
    onDraggingLayerChange: (Boolean) -> Unit = {},
    onOpenTool: (CraftDockItem) -> Unit = {},
    onOpenCanvasSize: () -> Unit = {},
    onTransformBoxActiveChange: (Boolean) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    var section by rememberSaveable(state.projectId) { mutableStateOf("style") }
    var showAllCommands by rememberSaveable(state.projectId) { mutableStateOf(false) }
    var layerSearchQuery by rememberSaveable(state.projectId) { mutableStateOf("") }
    var layerTypeFilterName by rememberSaveable(state.projectId) { mutableStateOf(PhotoLayerTypeFilter.ALL.name) }
    val layerTypeFilter = remember(layerTypeFilterName) {
        PhotoLayerTypeFilter.entries.firstOrNull { it.name == layerTypeFilterName } ?: PhotoLayerTypeFilter.ALL
    }
    val canDragPosition = section == "arrange" && state.photoLayerTranslateContext != null &&
        (state.stagedTools.isEmpty() || state.stagedTools == setOf("layer.translate"))
    LaunchedEffect(canDragPosition) {
        onDraggingLayerChange(canDragPosition)
    }
    LaunchedEffect(section) {
        if (section != "arrange") onTransformBoxActiveChange(false)
    }
    val layerTools = remember(state.tools, state.panel, state.photo) { craftToolsForPanel(state) }
    val enabledCmds = remember(state.tools) { state.tools.filter { it.enabled }.map { it.id }.toSet() }
    val activeLayer = remember(state.layers) { state.layers.activePhotoLayer() ?: state.layers.firstOrNull { it.selected } }
    val filtering = layerTypeFilter != PhotoLayerTypeFilter.ALL || layerSearchQuery.isNotBlank()
    val shownLayers = remember(state.layers, layerTypeFilter, layerSearchQuery) {
        filterVisiblePhotoLayers(state.layers, layerTypeFilter, layerSearchQuery)
    }
    val noDrafts = !state.busy && state.draftCount == 0
    val activeExtraLayerTool = state.selectedTool?.takeIf { id ->
        id !in setOf("layer.setProps", "layer.translate", "layer.renameLayer", "layer.duplicate", "layer.delete") &&
            layerTools.any { it.id == id }
    }

    if (activeExtraLayerTool != null) {
        CraftCommandForm(state, onAction, showTitle = true, onClose = { onAction(CraftAction.SelectTool("")) })
        return
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            state.text("Layers", "الطبقات", "图层") +
                if (state.layers.isNotEmpty()) " (${state.layers.size})" else "",
            Modifier.weight(1f),
            style = HearthType.headline,
            color = HearthColors.textPrimary,
        )
        if ("hearth.place" in state.stagedTools) {
            HearthButton(
                state.text("Remove", "إزالة", "移除"),
                { onAction(CraftAction.RemoveDraft("hearth.place")) },
                enabled = !state.busy,
                variant = HearthButtonVariant.Quiet,
                compact = true,
            )
        } else {
            HearthButton(
                state.text("Add image", "إضافة", "添加图片"),
                { onAction(CraftAction.AddMedia) },
                icon = HearthIconName.Add,
                enabled = !state.busy && "type.create" !in state.stagedTools && "layer.setProps" !in state.stagedTools &&
                    "paint.gradient" !in state.stagedTools && "edit.fill" !in state.stagedTools && "layer.renameLayer" !in state.stagedTools && "layer.duplicate" !in state.stagedTools && "layer.delete" !in state.stagedTools && "layer.translate" !in state.stagedTools && state.stagedTools.none { it in photoMaskCommands || it == PHOTO_MASK_EDIT },
                variant = HearthButtonVariant.Secondary,
                compact = true,
            )
        }
    }

    if (state.photo && state.layers.isNotEmpty()) PhotoLiveLayerActions(state, layerTools, onAction)

    if (state.layers.isEmpty()) {
        Text(
            state.text("No layers", "لا توجد طبقات", "没有图层"),
            style = HearthType.caption,
            color = HearthColors.textSecondary,
        )
    } else {
        if (state.photo && (state.layers.size >= 4 || filtering || state.layers.any { !it.expanded && it.type.equals("Group", true) })) {
            PhotoLayerFilterBar(
                state = state,
                query = layerSearchQuery,
                onQueryChange = { layerSearchQuery = it },
                filter = layerTypeFilter,
                onFilterChange = { layerTypeFilterName = it.name },
                onShowAllVisible = if (noDrafts) ({ onAction(CraftAction.ShowAllLayers) }) else null,
            )
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (shownLayers.isEmpty()) {
                Text(
                    state.text("No layers match this filter.", "لا توجد طبقات مطابقة للبحث.", "没有匹配的图层。"),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
            }
            shownLayers.forEach { layer ->
                key(layer.id) {
                    CraftLayerRow(
                        state = state,
                        layer = layer,
                        noDrafts = noDrafts,
                        canReorder = !filtering && state.layers.size > 1 && noDrafts,
                        canBringForward = "layer.arrange.bringForward" in enabledCmds,
                        canSendBackward = "layer.arrange.sendBackward" in enabledCmds,
                        canInstantVisibility = state.photo && noDrafts && "layer.setProps" in enabledCmds && layer.id.toULongOrNull() != null,
                        canExpandGroup = !filtering && state.photo && noDrafts && "layer.setExpanded" in enabledCmds && layer.type.equals("Group", true) && layer.id.toULongOrNull() != null,
                        onAction = onAction,
                    )
                }
            }
        }
    }

    if (state.photo && state.layers.isNotEmpty()) {
        if (activeLayer != null && shownLayers.none { it.id == activeLayer.id }) {
            Text(
                state.text(
                    "Editing outside this list · ${activeLayer.name}",
                    "تعديل طبقة خارج القائمة · ${activeLayer.name}",
                    "正在编辑列表外的图层 · ${activeLayer.name}",
                ),
                style = HearthType.label,
                color = HearthColors.warning,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val activeIdNum = activeLayer?.id?.toULongOrNull()
        if (state.svgStudio.activeLayerIsSvg) {
            val canContinueLayer =
                state.svgStudio.activeLayerCanContinue ||
                    (state.svgStudio.activeLayerHasCheckpoint && !state.svgStudio.activeLayerTraceComplete)
            Row(
                Modifier.fillMaxWidth()
                    .clip(HearthShapes.field)
                    .background(HearthColors.ember.copy(alpha = 0.12f))
                    .border(1.dp, HearthColors.ember.copy(alpha = 0.45f), HearthShapes.field)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HearthIcon(HearthIconName.Vectorize, null, Modifier.size(16.dp), tint = HearthColors.ember)
                Text(
                    if (canContinueLayer) {
                        state.text(
                            "SVG Layer · Paused (${state.svgStudio.activeLayerElements} els)",
                            "طبقة SVG · متوقفة (${state.svgStudio.activeLayerElements} عنصر)",
                            "SVG 图层 · 已暂停（${state.svgStudio.activeLayerElements} 元素）",
                        )
                    } else {
                        state.text(
                            "SVG Smart Layer · ${state.svgStudio.activeLayerPalette.size} colors",
                            "طبقة SVG ذكية · ${state.svgStudio.activeLayerPalette.size} ألوان",
                            "SVG 智能图层 · ${state.svgStudio.activeLayerPalette.size} 种颜色",
                        )
                    },
                    style = HearthType.caption,
                    color = HearthColors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (canContinueLayer) {
                    HearthButton(
                        state.text("Continue", "استكمال", "继续"),
                        { onAction(CraftAction.ContinueSavedSvgLayer(state.svgStudio.activeLayerId)) },
                        enabled = noDrafts && !state.svgStudio.running,
                        compact = true,
                    )
                }
                    HearthButton(
                    state.text(
                        if (canContinueLayer) "Edit" else "Edit Palette",
                        if (canContinueLayer) "تعديل" else "تعديل الألوان",
                        if (canContinueLayer) "编辑" else "编辑调色板",
                    ),
                    { onAction(CraftAction.OpenVectorizeStudio()) },
                    variant = HearthButtonVariant.Secondary,
                    enabled = noDrafts && !state.svgStudio.running,
                    compact = true,
                )
            }
        } else if (activeLayer != null && !activeLayer.locked) {
            val resumeTarget: Triple<String, String, CraftDockItem>? =
                when {
                    activeLayer.type.equals("Shape", ignoreCase = true) ->
                        Triple(
                            state.text("Shape Layer · ${activeLayer.name}", "طبقة شكل · ${activeLayer.name}", "形状图层 · ${activeLayer.name}"),
                            state.text("Edit Shape", "تعديل الشكل", "编辑形状"),
                            CraftDockItem.SHAPES,
                        )
                    activeLayer.type.equals("Type", ignoreCase = true) ->
                        Triple(
                            state.text("Text Layer · ${activeLayer.name}", "طبقة نص · ${activeLayer.name}", "文字图层 · ${activeLayer.name}"),
                            state.text("Edit Text", "تعديل النص", "编辑文字"),
                            CraftDockItem.TEXT,
                        )
                    (activeLayer.type.equals("Pixel", ignoreCase = true) || activeLayer.type.equals("Raster", ignoreCase = true)) &&
                        !activeLayer.name.equals("Background", ignoreCase = true) &&
                        state.layers.size > 1 ->
                        Triple(
                            state.text("Paint / Sketch Layer · ${activeLayer.name}", "طبقة رسم · ${activeLayer.name}", "绘画图层 · ${activeLayer.name}"),
                            state.text("Continue Draw", "استكمال الرسم", "继续绘画"),
                            CraftDockItem.DRAW,
                        )
                    else -> null
                }
            if (resumeTarget != null) {
                Row(
                    Modifier.fillMaxWidth()
                        .clip(HearthShapes.field)
                        .background(HearthColors.surface2)
                        .border(1.dp, HearthColors.line.copy(alpha = 0.7f), HearthShapes.field)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        resumeTarget.first,
                        style = HearthType.caption,
                        color = HearthColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    HearthButton(
                        resumeTarget.second,
                        { onOpenTool(resumeTarget.third) },
                        variant = HearthButtonVariant.Secondary,
                        enabled = !state.busy && !state.svgStudio.running,
                        compact = true,
                    )
                }
            }
        }
        // Instant, undoable layer actions (only shown/enabled when valid for current layer state)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if ("layer.new.layerFromBackground" in enabledCmds) {
                HearthChoiceChip(
                    state.text("Unlock BG", "فك قفل الخلفية", "解锁背景"),
                    false,
                    { onAction(CraftAction.LayerCommand("layer.new.layerFromBackground", "{}")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.removeBackground" in enabledCmds) {
                HearthChoiceChip(
                    state.text("Remove BG", "إزالة الخلفية", "移除背景"),
                    false,
                    { onAction(CraftAction.LayerCommand("layer.removeBackground", """{"refine":true}""")) },
                    enabled = noDrafts,
                )
            }
            if ("image.trim" in enabledCmds) {
                val hasLockedBg = "layer.new.layerFromBackground" in enabledCmds || state.layers.any { it.isBackground }
                HearthChoiceChip(
                    if (hasLockedBg) state.text("Trim Border", "قص الحواف", "修剪边缘")
                    else state.text("Trim Alpha", "قص الفراغ", "修剪透明区"),
                    false,
                    {
                        val mode = if (hasLockedBg) "topLeft" else "transparent"
                        onAction(CraftAction.LayerCommand("image.trim", """{"basedOn":"$mode","top":true,"bottom":true,"left":true,"right":true}"""))
                    },
                    enabled = noDrafts,
                )
            }
            HearthChoiceChip(
                state.text("Split Layers (AI)", "فصل الطبقات AI", "AI 智能分层"),
                section == "layergen",
                { section = "layergen" },
                enabled = !state.busy,
            )
            HearthChoiceChip(
                state.text("Vectorize Layer", "تحويل الطبقة لـ SVG", "矢量化图层"),
                false,
                {
                    onAction(
                        CraftAction.OpenVectorizeStudio(
                            scope = CraftVectorizeScope.LAYER,
                            mode = CraftVectorizeMode.LOGO,
                            autoStart = false,
                        )
                    )
                },
                enabled = noDrafts && !state.svgStudio.running,
            )
            if ("layer.new.layer" in enabledCmds) {
                HearthChoiceChip(
                    state.text("+ Layer", "+ طبقة", "+ 图层"),
                    false,
                    { onAction(CraftAction.Run("layer.new.layer")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.new.group" in enabledCmds) {
                HearthChoiceChip(
                    state.text("+ Group", "+ مجموعة", "+ 图层组"),
                    false,
                    { onAction(CraftAction.Run("layer.new.group")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.showOnly" in enabledCmds && activeIdNum != null && state.layers.size > 1) {
                val soloActive = activeLayer.visible && state.layers.count { it.visible } == 1
                HearthChoiceChip(
                    if (soloActive) state.text("Unsolo", "إظهار الكل", "取消独显")
                    else state.text("Solo", "عزل الطبقة", "独显"),
                    soloActive,
                    {
                        haptic.hearthConfirm()
                        onAction(CraftAction.LayerCommand("layer.showOnly", """{"layer":$activeIdNum}"""))
                    },
                    enabled = noDrafts,
                )
            }
            if ("layer.toggleLockTransparency" in enabledCmds && activeLayer?.locked != true && activeLayer?.type.equals("Pixel", true)) {
                HearthChoiceChip(
                    state.text("Alpha Lock", "قفل الشفافية", "锁定透明"),
                    false,
                    { onAction(CraftAction.LayerCommand("layer.toggleLockTransparency", "{}")) },
                    enabled = noDrafts,
                )
            }
            val blendTarget = state.photoLayerBlendTarget
            if ("layer.duplicate" in enabledCmds && blendTarget != null && photoLayerDuplicateCanStage(state)) {
                val dupStaged = "layer.duplicate" in state.stagedTools
                HearthChoiceChip(
                    state.text("Duplicate", "تكرار", "复制"),
                    dupStaged,
                    {
                        if (dupStaged) onAction(CraftAction.RemoveDraft("layer.duplicate"))
                        else photoLayerDuplicateParameters(blendTarget)?.let {
                            onAction(CraftAction.Parameters("layer.duplicate", it.toString()))
                        }
                    },
                    enabled = !state.busy,
                )
            }
            if ("layer.delete" in enabledCmds && blendTarget != null && photoLayerDeleteCanStage(state)) {
                val delStaged = "layer.delete" in state.stagedTools
                HearthChoiceChip(
                    state.text("Delete", "حذف", "删除"),
                    delStaged,
                    {
                        if (delStaged) onAction(CraftAction.RemoveDraft("layer.delete"))
                        else photoLayerDeleteParameters(blendTarget)?.let {
                            onAction(CraftAction.Parameters("layer.delete", it.toString()))
                        }
                    },
                    enabled = !state.busy,
                )
            }
            if ("layer.rasterize.layer" in enabledCmds &&
                activeLayer?.type in setOf("Type", "Shape", "Smart Object", "Fill")
            ) {
                HearthChoiceChip(
                    state.text("Rasterize", "تحويل لبكسل", "栅格化"),
                    false,
                    { onAction(CraftAction.Run("layer.rasterize.layer")) },
                    enabled = noDrafts,
                )
            }
            if (activeLayer?.clipped == true && "layer.releaseClippingMask" in enabledCmds) {
                HearthChoiceChip(
                    state.text("Unclip", "فك القص", "释放剪贴"),
                    false,
                    { onAction(CraftAction.Run("layer.releaseClippingMask")) },
                    enabled = noDrafts,
                )
            } else if ("layer.createClippingMask" in enabledCmds && state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Clip Mask", "قناع قص", "剪贴蒙版"),
                    false,
                    { onAction(CraftAction.Run("layer.createClippingMask")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.mergeDown" in enabledCmds && state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Merge Down", "دمج لأسفل", "向下合并"),
                    false,
                    { onAction(CraftAction.Run("layer.mergeDown")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.stampVisible" in enabledCmds && state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Stamp Visible", "طبع المرئي", "盖印可见"),
                    false,
                    { onAction(CraftAction.LayerCommand("layer.stampVisible", "{}")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.mergeVisible" in enabledCmds && state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Merge Visible", "دمج المرئي", "合并可见"),
                    false,
                    { onAction(CraftAction.LayerCommand("layer.mergeVisible", "{}")) },
                    enabled = noDrafts,
                )
            }
            if ("layer.flattenImage" in enabledCmds && state.layers.size > 1) {
                HearthChoiceChip(
                    state.text("Flatten", "تسطيح", "拼合图像"),
                    false,
                    { onAction(CraftAction.Run("layer.flattenImage")) },
                    enabled = noDrafts,
                )
            }
        }
        PhotoLayerProQuickChips(
            state = state,
            activeLayer = activeLayer,
            enabledCmds = enabledCmds,
            noDrafts = noDrafts,
            onAction = onAction,
        )
        if (state.draftCount > 0) {
            Text(
                state.text(
                    "Apply or cancel staged edits to switch or reorder layers.",
                    "طبّق التعديلات المعلّقة أو ألغِها للتبديل بين الطبقات أو إعادة ترتيبها.",
                    "应用或取消暂存更改后即可切换或调整图层顺序。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthChoiceChip(
                state.text("Opacity & Blend", "العتامة والدمج", "不透明度与混合"),
                section == "style",
                { section = "style" },
            )
            HearthChoiceChip(
                state.text("Position", "الموضع والحجم", "位置与变换"),
                section == "arrange",
                { section = "arrange" },
            )
            HearthChoiceChip(
                state.text("Split AI", "فصل AI", "AI 分层"),
                section == "layergen",
                { section = "layergen" },
            )
            HearthChoiceChip(
                state.text("FX · Outline/Shadow", "تأثيرات الطبقة", "图层样式 FX"),
                section == "fx",
                { section = "fx" },
            )
            HearthChoiceChip(
                state.text("Mask", "القناع", "蒙版"),
                section == "mask",
                { section = "mask" },
            )
            HearthChoiceChip(
                state.text("+ Adj Layer", "+ طبقة ضبط", "+ 调整图层"),
                section == "adj",
                { section = "adj" },
            )
        }
        val sectionFadeIn = hearthMotionSpec<Float>(HearthMotion.standardMillis)
        val sectionFadeOut = hearthMotionSpec<Float>(HearthMotion.quickMillis)
        AnimatedContent(
            targetState = section,
            transitionSpec = {
                fadeIn(sectionFadeIn) togetherWith fadeOut(sectionFadeOut)
            },
            label = "layer section",
        ) { currentSection ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (currentSection) {
                    "style" -> {
                        PhotoCraftLayerProperties(state, state.photoLayerTarget, onAction, state.photoLayerBlendTarget)
                        PhotoCraftLayerBlend(state, state.photoLayerBlendTarget, onAction)
                        if ("layer.setLabelColor" in enabledCmds && activeLayer != null) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    state.text("Tag", "لون", "标签"),
                                    style = HearthType.caption,
                                    color = HearthColors.textSecondary,
                                )
                                layerTagSwatches.forEach { (id, color) ->
                                    val chosen = activeLayer.labelColor.equals(id, ignoreCase = true)
                                    val dotFill = if (id == "none") HearthColors.surface3 else color
                                    Box(
                                        Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(dotFill)
                                            .border(
                                                if (chosen) 2.dp else 1.dp,
                                                if (chosen) HearthColors.textPrimary else HearthColors.line,
                                                CircleShape,
                                            )
                                            .clickable(enabled = noDrafts, role = Role.Button) {
                                                haptic.hearthTick()
                                                onAction(CraftAction.LayerCommand("layer.setLabelColor", """{"color":"$id"}"""))
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (id == "none") {
                                            Text("✕", style = HearthType.clipLabel, color = HearthColors.textTertiary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "fx" -> {
                        PhotoLayerStyleFxControls(state, enabled = !state.busy, onAction = onAction)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if ("layer.layerStyle.copyLayerStyle" in enabledCmds && activeLayer?.hasEffects == true) {
                                HearthChoiceChip(
                                    state.text("Copy FX", "نسخ FX", "复制样式"),
                                    false,
                                    { onAction(CraftAction.LayerCommand("layer.layerStyle.copyLayerStyle", "{}")) },
                                    enabled = noDrafts,
                                )
                            }
                            if ("layer.layerStyle.pasteLayerStyle" in enabledCmds) {
                                HearthChoiceChip(
                                    state.text("Paste FX", "لصق FX", "粘贴样式"),
                                    false,
                                    { onAction(CraftAction.LayerCommand("layer.layerStyle.pasteLayerStyle", "{}")) },
                                    enabled = noDrafts,
                                )
                            }
                            if (activeLayer?.hasEffects == true || state.secondaryDrafts.isNotEmpty()) {
                                HearthButton(
                                    state.text("Clear layer FX", "مسح تأثيرات الطبقة", "清除图层样式"),
                                    { onAction(CraftAction.Gesture("layer.layerStyle.clear", "{}")) },
                                    variant = HearthButtonVariant.Quiet,
                                    enabled = !state.busy,
                                    compact = true,
                                )
                            }
                        }
                    }
                    "layergen" -> {
                        PhotoLayerGenPanel(
                            state = state,
                            onAction = onAction,
                            onOpenPosition = { section = "arrange" },
                        )
                    }
                    "arrange" -> {
                        if (!filtering && state.layers.size > 1 && ("layer.arrange.bringToFront" in enabledCmds || "layer.arrange.sendToBack" in enabledCmds)) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if ("layer.arrange.bringToFront" in enabledCmds) {
                                    HearthChoiceChip(
                                        state.text("⤒ Top", "⤒ للأعلى", "⤒ 置顶"),
                                        false,
                                        { onAction(CraftAction.LayerCommand("layer.arrange.bringToFront", "{}")) },
                                        enabled = noDrafts,
                                    )
                                }
                                if ("layer.arrange.sendToBack" in enabledCmds) {
                                    HearthChoiceChip(
                                        state.text("⤓ Bottom", "⤓ للأسفل", "⤓ 置底"),
                                        false,
                                        { onAction(CraftAction.LayerCommand("layer.arrange.sendToBack", "{}")) },
                                        enabled = noDrafts,
                                    )
                                }
                            }
                        }
                        PhotoCraftLayerTranslate(
                            state, state.photoLayerTranslateContext, onAction,
                            draggingLayer = draggingLayer,
                            onDraggingLayerChange = onDraggingLayerChange,
                            onOpenCanvasSize = onOpenCanvasSize,
                            onTransformBoxActiveChange = onTransformBoxActiveChange,
                        )
                        PhotoCraftLayerRename(state, onAction)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { PhotoCraftLayerDuplicate(state, onAction) }
                            Box(Modifier.weight(1f)) { PhotoCraftLayerDelete(state, onAction) }
                        }
                    }
                    "mask" -> {
                        PhotoCraftLayerMask(state, onAction)
                        val hasSelection = state.photoSelectionBounds != null || state.photoSelectionContext?.hasSelection == true
                        val maskQuickActions = buildList {
                            if (hasSelection && "layer.layerMask.revealSelection" in enabledCmds) {
                                add("layer.layerMask.revealSelection" to state.text("Mask Selection", "قناع التحديد", "显示选区蒙版"))
                            }
                            if (hasSelection && "layer.layerMask.hideSelection" in enabledCmds) {
                                add("layer.layerMask.hideSelection" to state.text("Hide Selection", "إخفاء التحديد", "隐藏选区蒙版"))
                            }
                            if (activeLayer?.hasMask == true && "layer.toggleMaskOverlay" in enabledCmds) {
                                add("layer.toggleMaskOverlay" to state.text("Mask Overlay", "عرض القناع", "蒙版叠加"))
                            }
                            if (activeLayer?.hasMask == true && "layer.layerMask.apply" in enabledCmds) {
                                add("layer.layerMask.apply" to state.text("Apply Mask", "تطبيق القناع", "应用蒙版"))
                            }
                            if (activeLayer?.hasMask == true && "layer.layerMask.delete" in enabledCmds) {
                                add("layer.layerMask.delete" to state.text("Delete Mask", "حذف القناع", "删除蒙版"))
                            }
                        }
                        if (maskQuickActions.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                maskQuickActions.forEach { (cmd, label) ->
                                    HearthChoiceChip(
                                        label,
                                        false,
                                        { onAction(CraftAction.LayerCommand(cmd, "{}")) },
                                        enabled = noDrafts,
                                    )
                                }
                            }
                        }
                        PhotoCraftMaskProperties(state, onAction)
                    }
                    "adj" -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "layer.newAdjustmentLayer.exposure" to state.text("Exposure", "التعريض", "曝光"),
                                "layer.newAdjustmentLayer.curves" to state.text("Curves", "المنحنيات", "曲线"),
                                "layer.newAdjustmentLayer.hueSaturation" to state.text("HSL", "الألوان HSL", "色相/饱和度"),
                                "layer.newAdjustmentLayer.vibrance" to state.text("Vibrance", "الحيوية", "自然饱和度"),
                                "layer.newAdjustmentLayer.blackWhite" to state.text("B&W", "أبيض وأسود", "黑白"),
                                "layer.newAdjustmentLayer.gradientMap" to state.text("Gradient Map", "خريطة تدرج", "渐变映射"),
                                "layer.newAdjustmentLayer.levels" to state.text("Levels", "المستويات", "色阶"),
                                "layer.newAdjustmentLayer.colorBalance" to state.text("Color Balance", "توازن الألوان", "色彩平衡"),
                                "layer.newAdjustmentLayer.photoFilter" to state.text("Photo Filter", "فلتر لوني", "照片滤镜"),
                            ).filter { (cmd, _) -> cmd in enabledCmds }.forEach { (cmd, label) ->
                                HearthChoiceChip(label, false, { onAction(CraftAction.Run(cmd)) }, enabled = noDrafts)
                            }
                        }
                    }
                }
            }
        }
    }
    if (layerTools.isNotEmpty()) {
        HearthButton(
            state.text("More layer actions", "إجراءات طبقات إضافية", "更多图层操作"),
            { showAllCommands = true },
            variant = HearthButtonVariant.Quiet,
            enabled = !state.busy,
            compact = true,
        )
    }
    if (showAllCommands) {
        CraftToolPicker(state, layerTools, { showAllCommands = false }) { id ->
            onAction(CraftAction.SelectTool(id))
            showAllCommands = false
        }
    }
}

@Composable
private fun CraftLayerRow(
    state: CraftWorkspaceState,
    layer: CraftLayer,
    noDrafts: Boolean,
    canReorder: Boolean,
    canBringForward: Boolean,
    canSendBackward: Boolean,
    canInstantVisibility: Boolean,
    canExpandGroup: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val isSelected = layer.selected
    val indent = (layer.depth.coerceIn(0, 4) * 14).dp
    val pct = (layer.opacity * 100.0).roundToInt()
    val tagAccent = remember(layer.labelColor) { layerLabelAccent(layer.labelColor) }
    val typeAccent = remember(layer.type) { layerTypeAccent(layer.type) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed && noDrafts, pressedScale = 0.985f)
    val rowAlpha by animateFloatAsState(
        targetValue = if (layer.visible) 1f else 0.50f,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "layer alpha",
    )
    val bgColor by animateColorAsState(
        when {
            isSelected -> HearthColors.ember.copy(alpha = .15f)
            pressed -> HearthColors.surface3
            else -> HearthColors.surface2
        },
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "layer bg",
    )
    val borderColor by animateColorAsState(
        if (isSelected) HearthColors.ember else HearthColors.line.copy(alpha = .55f),
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "layer border",
    )
    val opacityFraction by animateFloatAsState(
        targetValue = layer.opacity.toFloat().coerceIn(0f, 1f),
        animationSpec = hearthGentleSpring(),
        label = "layer opacity bar",
    )
    val metaParts = buildList {
        if (layer.type.isNotBlank()) add(layer.type)
        if (pct < 100) add("$pct%")
        if (!layer.blend.equals("Normal", ignoreCase = true) && layer.blend.isNotBlank()) add(layer.blend)
        if (layer.clipped) add(state.text("Clipped", "مقصوص", "剪贴"))
        if (layer.hasMask) add(state.text("Mask", "قناع", "蒙版"))
        if (layer.hasEffects) add("FX")
        if (layer.isBackground) add(state.text("Locked BG", "خلفية مقفلة", "锁定背景"))
        else if (layer.locked) add(state.text("Locked", "مقفل", "锁定"))
        else if (layer.positionLocked) add(state.text("Pos Locked", "موضع مقفل", "锁定位置"))
        if (!layer.visible) add(state.text("Hidden", "مخفي", "隐藏"))
    }
    val icon = when {
        layer.type.equals("Type", true) -> HearthIconName.Text
        layer.type.equals("Shape", true) -> HearthIconName.Shapes
        layer.type.equals("Adjustment", true) -> HearthIconName.Adjust
        layer.type.equals("Filter", true) -> HearthIconName.Filter
        else -> HearthIconName.Layers
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(rowAlpha),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (layer.depth > 0) {
            Box(
                Modifier
                    .padding(end = 6.dp)
                    .width(2.dp)
                    .height(34.dp)
                    .clip(HearthShapes.pill)
                    .background(HearthColors.line.copy(alpha = 0.65f)),
            )
        }
        Column(
            Modifier
                .weight(1f)
                .clip(HearthShapes.image)
                .background(bgColor)
                .border(if (isSelected) 1.5.dp else 1.dp, borderColor, HearthShapes.image)
                .semantics { this.selected = isSelected }
                .clickable(
                    enabled = noDrafts,
                    role = Role.Button,
                    interactionSource = interaction,
                    indication = null,
                ) {
                    haptic.hearthTick()
                    onAction(CraftAction.SelectLayer(layer.id))
                },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = if (tagAccent != null) 0.dp else 10.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tagAccent != null) {
                    Box(
                        Modifier
                            .padding(start = 4.dp)
                            .width(4.dp)
                            .height(32.dp)
                            .clip(HearthShapes.pill)
                            .background(tagAccent),
                    )
                }
                if (canExpandGroup) {
                    Text(
                        if (layer.expanded) "▾" else "▸",
                        style = HearthType.label,
                        color = HearthColors.textSecondary,
                        modifier = Modifier
                            .clip(HearthShapes.clip)
                            .clickable(role = Role.Button) {
                                haptic.hearthTick()
                                onAction(
                                    CraftAction.LayerCommand(
                                        "layer.setExpanded",
                                        """{"layer":${layer.id},"expanded":${!layer.expanded}}""",
                                    ),
                                )
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                if (layer.clipped) {
                    Text("↳", style = HearthType.label, color = HearthColors.ember)
                }
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(HearthShapes.clip)
                        .background(typeAccent.copy(alpha = if (isSelected) .24f else .14f))
                        .border(1.dp, typeAccent.copy(alpha = if (isSelected) .55f else .28f), HearthShapes.clip),
                    contentAlignment = Alignment.Center,
                ) {
                    HearthIcon(
                        icon,
                        null,
                        Modifier.size(16.dp),
                        tint = typeAccent,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        layer.name,
                        style = HearthType.label,
                        color = HearthColors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (metaParts.isNotEmpty()) {
                        Text(
                            metaParts.joinToString(" · "),
                            style = HearthType.clipLabel,
                            color = if (isSelected) HearthColors.textSecondary else HearthColors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (canInstantVisibility) {
                    HearthIconButton(
                        if (layer.visible) HearthIconName.Visible else HearthIconName.Hidden,
                        if (layer.visible) state.text("Hide ${layer.name}", "إخفاء ${layer.name}", "隐藏${layer.name}")
                        else state.text("Show ${layer.name}", "إظهار ${layer.name}", "显示${layer.name}"),
                        {
                            onAction(
                                CraftAction.LayerCommand(
                                    "layer.setProps",
                                    """{"layer":${layer.id},"visible":${!layer.visible}}""",
                                ),
                            )
                        },
                        Modifier.size(32.dp),
                        selected = !layer.visible,
                    )
                }
                if (isSelected && canReorder) {
                    if (canBringForward) {
                        HearthIconButton(
                            HearthIconName.NudgeUp,
                            state.text("Move layer up", "رفع الطبقة", "上移图层"),
                            { onAction(CraftAction.Run("layer.arrange.bringForward")) },
                            Modifier.size(32.dp),
                        )
                    }
                    if (canSendBackward) {
                        HearthIconButton(
                            HearthIconName.NudgeDown,
                            state.text("Move layer down", "خفض الطبقة", "下移图层"),
                            { onAction(CraftAction.Run("layer.arrange.sendBackward")) },
                            Modifier.size(32.dp),
                        )
                    }
                } else if (isSelected && !canInstantVisibility) {
                    HearthIcon(HearthIconName.Check, null, Modifier.size(16.dp), tint = HearthColors.ember)
                }
            }
            if (pct < 100) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(HearthColors.surface3)) {
                    Box(
                        Modifier
                            .fillMaxWidth(opacityFraction)
                            .fillMaxHeight()
                            .background(if (isSelected) HearthColors.ember else typeAccent.copy(alpha = 0.6f)),
                    )
                }
            }
        }
    }
}
