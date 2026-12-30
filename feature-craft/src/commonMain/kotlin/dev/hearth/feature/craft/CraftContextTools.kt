package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.hearth.core.ui.*

/** The same capability registry backs the compact rail and the full, searchable picker. */
internal fun craftToolsForPanel(state: CraftWorkspaceState): List<CraftTool> =
    state.tools.filter { tool ->
        when (state.panel) {
            CraftPanel.ADJUST ->
                if (state.photo)
                    tool.id.startsWith("image.adjustments.") || tool.category == "Filter"
                else
                    tool.id.startsWith("effect.") ||
                        tool.id.contains("filter", true) ||
                        tool.id.contains("transition", true)
            CraftPanel.CROP ->
                tool.id in
                    setOf(
                        "image.crop",
                        "image.imageSize",
                        "image.canvasSize",
                        "edit.transform",
                        "edit.transform.warp",
                        "image.rotateCanvas",
                        PHOTO_ROTATE_CANVAS,
                        "image.perspectiveCrop",
                        "image.imageRotation.flipCanvasHorizontal",
                        "image.imageRotation.flipCanvasVertical",
                        "image.imageRotation.90cw",
                        "image.imageRotation.90ccw",
                        "image.imageRotation.180",
                    )
            CraftPanel.PAINT ->
                tool.id.startsWith("paint.") ||
                    tool.id.startsWith("shape.") ||
                    tool.id.startsWith("path.") ||
                    (state.photo && tool.id == "edit.fill") ||
                    tool.category in setOf("Brush", "Brushes", "Patterns", "Vector")
            CraftPanel.SELECT ->
                tool.id.startsWith("select.") ||
                    tool.id == "layer.removeBackground" ||
                    tool.id == "edit.contentAwareFill" ||
                    tool.id == "brush.defineFromSelection"
            CraftPanel.AUDIO ->
                tool.id.contains("audio", true) ||
                    tool.id.startsWith("mixer.") ||
                    tool.id.startsWith("tts.") ||
                    tool.id.contains("volume", true) ||
                    tool.id.contains("gain", true)
            CraftPanel.TEXT ->
                if (state.photo) tool.category == "Type" || tool.id.startsWith("layer.new.type") || tool.id.startsWith("type.")
                else
                    tool.category == "Graphics and Titles" ||
                        tool.id.startsWith("captions.") ||
                        tool.id.startsWith("transcript.")
            CraftPanel.LAYERS -> tool.category == "Layer" || (state.photo && tool.id.startsWith("layer."))
            CraftPanel.TIMELINE -> tool.category in setOf("Clip", "Sequence", "Markers")
            CraftPanel.TOOLS -> true
            CraftPanel.EXPORT -> false
        }
    }

@Composable
internal fun CraftContextTools(state: CraftWorkspaceState, onAction: (CraftAction) -> Unit) {
    val tools = remember(state.tools, state.panel, state.photo) { craftToolsForPanel(state) }
    if (state.photo && state.panel == CraftPanel.SELECT) PhotoCraftSelectionActions(state, onAction)
    if (!state.photo && state.panel == CraftPanel.TEXT) {
        CraftVideoTitleControl(state, state.videoTitleContext, state.videoTitleDraft,
            compatible = state.draftCount == 0 || (state.draftCount == 1 && state.videoTitleDraft != null),
            onDraft = { onAction(CraftAction.SetVideoTitle(it)) })
        CraftMoreToolsButton(state, tools, onAction)
        return
    }
    CraftCompactToolChooser(state, tools, onAction)
}

/** Compact on-demand access to the panel's engine commands without dumping raw chips inline. */
@Composable
internal fun CraftMoreToolsButton(
    state: CraftWorkspaceState,
    tools: List<CraftTool>,
    onAction: (CraftAction) -> Unit,
    label: String? = null,
) {
    val actionable = remember(tools) { tools.filter { it.enabled } }
    if (actionable.isEmpty() && tools.isEmpty()) return
    var showAll by rememberSaveable(state.panel) { mutableStateOf(false) }
    HearthButton(
        label ?: state.text("More tools", "أدوات إضافية", "更多工具"),
        { showAll = true },
        variant = HearthButtonVariant.Quiet,
        enabled = !state.busy,
        compact = true,
    )
    if (showAll) {
        CraftToolPicker(state, tools, { showAll = false }) { id ->
            onAction(CraftAction.SelectTool(id))
            showAll = false
        }
    }
}

/** A small horizontal rail for quick choices; the complete list lives in a searchable dialog. */
@Composable
internal fun CraftCompactToolChooser(
    state: CraftWorkspaceState,
    tools: List<CraftTool>,
    onAction: (CraftAction) -> Unit,
) {
    var showAll by rememberSaveable(state.panel) { mutableStateOf(false) }
    val selected = tools.firstOrNull { it.id == state.selectedTool }
    val curated = remember(tools, selected, state.stagedTools) {
        craftCuratedTools(tools.filter { it.enabled || it.id in state.stagedTools || it.id == selected?.id }, selected?.id, state.stagedTools, limit = 6)
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HearthChoiceChip(
            state.text("Browse", "تصفح", "浏览"),
            false,
            { showAll = true },
            enabled = !state.busy,
        )
        curated.forEach { tool ->
            HearthChoiceChip(
                tool.title.removeSuffix("…") +
                    if (tool.id in state.stagedTools)
                        " · " + state.text("Edited", "معدّل", "已编辑")
                    else "",
                tool.id == state.selectedTool,
                { onAction(CraftAction.SelectTool(tool.id)) },
                enabled = !state.busy,
            )
        }
    }
    if (showAll)
        CraftToolPicker(state, tools, { showAll = false }) { id ->
            onAction(CraftAction.SelectTool(id))
            showAll = false
        }
}

@Composable
internal fun CraftToolPicker(
    state: CraftWorkspaceState,
    tools: List<CraftTool>,
    dismiss: () -> Unit,
    select: (String) -> Unit,
) {
    var query by rememberSaveable(state.panel) { mutableStateOf("") }
    var group by rememberSaveable(state.panel) { mutableStateOf<String?>(null) }
    var editedOnly by rememberSaveable(state.panel) { mutableStateOf(false) }
    var showUnavailable by rememberSaveable(state.panel) { mutableStateOf(false) }
    var showDesktopUtility by rememberSaveable(state.panel) { mutableStateOf(false) }
    val usefulPool = remember(tools, showDesktopUtility, state.stagedTools, state.selectedTool) {
        if (showDesktopUtility) tools
        else tools.filter { craftIsUsefulMobileTool(it) || it.id in state.stagedTools || it.id == state.selectedTool }
    }
    val visiblePool = remember(usefulPool, showUnavailable, state.stagedTools, state.selectedTool) {
        if (showUnavailable) usefulPool
        else usefulPool.filter { it.enabled || it.id in state.stagedTools || it.id == state.selectedTool }
    }
    val unavailableCount = remember(usefulPool, state.stagedTools, state.selectedTool) {
        usefulPool.count { !it.enabled && it.id !in state.stagedTools && it.id != state.selectedTool }
    }
    val editedCount = remember(visiblePool, state.stagedTools) {
        visiblePool.count { it.id in state.stagedTools }
    }
    val groups =
        remember(visiblePool) {
            visiblePool
                .map(::craftToolGroup)
                .distinct()
                .sorted()
        }
    LaunchedEffect(groups) {
        group?.let { if (it !in groups) group = null }
    }
    val filtered =
        remember(visiblePool, group, query, state.stagedTools, editedOnly, showDesktopUtility) {
            craftPickerTools(visiblePool, group, query, state.stagedTools, editedOnly, includeDesktopUtility = showDesktopUtility)
                .sortedByDescending { it.id in state.stagedTools }
        }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier.fillMaxWidth(.94f)
                .fillMaxHeight(.84f)
                .background(HearthColors.surface1, HearthShapes.card)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    state.text("Tools", "الأدوات", "工具"),
                    style = HearthType.title,
                    color = HearthColors.textPrimary,
                )
                HearthIconButton(HearthIconName.Close, state.text("Close", "إغلاق", "关闭"), dismiss)
            }
            HearthTextField(
                query,
                { query = it },
                state.text("Search tools", "البحث عن أدوات", "搜索工具"),
                Modifier.fillMaxWidth(),
            )
            val hiddenUtilityCount = remember(tools, state.stagedTools, state.selectedTool) {
                tools.count { !craftIsUsefulMobileTool(it) && it.id !in state.stagedTools && it.id != state.selectedTool }
            }
            if (editedCount > 0 || editedOnly || unavailableCount > 0 || hiddenUtilityCount > 0 || showDesktopUtility) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (editedCount > 0 || editedOnly)
                        HearthChoiceChip(
                            state.text("Edited", "معدّل", "已编辑") + " ($editedCount)",
                            editedOnly,
                            { editedOnly = !editedOnly },
                        )
                    if (unavailableCount > 0)
                        HearthChoiceChip(
                            state.text("Show unavailable", "إظهار غير المتاح", "显示不可用") + " ($unavailableCount)",
                            showUnavailable,
                            { showUnavailable = !showUnavailable },
                        )
                    if (hiddenUtilityCount > 0 || showDesktopUtility)
                        HearthChoiceChip(
                            state.text("All engine cmds", "كل أوامر المحرك", "全部引擎命令"),
                            showDesktopUtility,
                            { showDesktopUtility = !showDesktopUtility },
                        )
                }
            }
            if (groups.size > 1)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HearthChoiceChip(
                        state.text("All", "الكل", "全部"),
                        group == null,
                        { group = null },
                    )
                    groups.forEach { label ->
                        HearthChoiceChip(label, group == label, { group = label })
                    }
                }
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                items(filtered, key = { it.id }) { tool ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CraftToolRow(
                            tool,
                            tool.id == state.selectedTool,
                            state.text(
                                "Not available for the current selection",
                                "غير متاح للتحديد الحالي",
                                "不适用于当前选择",
                            ),
                        ) {
                            select(tool.id)
                        }
                        if (tool.id in state.stagedTools)
                            Text(
                                state.text("In preview · not applied", "في المعاينة · لم يُطبّق", "预览中 · 尚未应用"),
                                modifier = Modifier.padding(start = 14.dp),
                                style = HearthType.caption,
                                color = HearthColors.ember,
                            )
                    }
                }
                if (filtered.isEmpty())
                    item {
                        Text(
                            if (editedOnly)
                                state.text("No edited tools match.", "لا توجد أدوات معدّلة مطابقة.", "没有匹配的已编辑工具。")
                            else state.text("No tools found.", "لا توجد أدوات.", "未找到工具。"),
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                    }
            }
        }
    }
}
