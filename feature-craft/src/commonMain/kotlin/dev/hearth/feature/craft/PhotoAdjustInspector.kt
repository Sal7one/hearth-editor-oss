package dev.hearth.feature.craft

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

internal enum class PhotoAdjustLayout { DIALS, TABS, GROUPS }

// Measure the full column, including the space the draft controls will occupy.
// A first edit must never hide the slider that is currently under the finger.
internal fun photoSideAdjustLayout(width: Dp, height: Dp, fontScale: Float): PhotoAdjustLayout =
    if (height >= 605.dp && !stackInspectorSlider(width - 28.dp, fontScale)) PhotoAdjustLayout.GROUPS
    else PhotoAdjustLayout.TABS

/** Keep the mode switch visible while moving between light, colour and the longer grading forms. */
@Composable
internal fun PhotoAdjustInspector(
    state: CraftWorkspaceState,
    modifier: Modifier,
    layout: PhotoAdjustLayout,
    choices: List<PhotoEverydaySlider>,
    proTools: List<Pair<String, String>>,
    activeProTool: String?,
    showColorFirst: Boolean,
    blocked: Boolean,
    hasAdjustments: Boolean,
    onReset: () -> Unit,
    autoOn: Boolean,
    canAuto: Boolean,
    monochrome: CraftTool?,
    monochromeOn: Boolean,
    onMonochrome: () -> Unit,
    selectionInfo: @Composable () -> Unit,
    onAction: (CraftAction) -> Unit,
) {
    var colorSelected by rememberSaveable(state.projectId, showColorFirst) { mutableStateOf(showColorFirst) }
    val groups = remember(choices, canAuto, monochrome != null) {
        val (light, color) = choices.partition {
            it.command == PHOTO_ADJUST_EXPOSURE || it.command == PHOTO_ADJUST_BRIGHTNESS_CONTRAST ||
                it.command == PHOTO_ADJUST_SHADOWS_HIGHLIGHTS
        }
        listOf(true to light, false to color).filter { (isLight, sliders) ->
            sliders.isNotEmpty() || if (isLight) canAuto else monochrome != null
        }
    }
    val scroll = remember(state.projectId, activeProTool, colorSelected) { ScrollState(0) }
    Column(modifier.background(HearthColors.surface1).hearthTag("craft.tool_panel")) {
        InspectorModes(state, proTools, activeProTool, blocked, hasAdjustments, onReset, onAction)
        Box(Modifier.fillMaxWidth().height(1.dp).background(HearthColors.line))
        val switchGroups = layout == PhotoAdjustLayout.TABS && groups.size == 2
        val visible = when {
            switchGroups -> groups.filter { (light, _) -> light != colorSelected }
            showColorFirst -> groups.reversed()
            else -> groups
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                .padding(horizontal = 14.dp, vertical = if (switchGroups && activeProTool == null) 2.dp else 6.dp)
                .hearthTag("craft.adjust.inspector"),
        ) {
            selectionInfo()
            if (activeProTool != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CraftCommandForm(state, onAction, showTitle = false)
                }
            } else visible.forEachIndexed { index, (light, items) ->
                if (index > 0) {
                    Box(Modifier.padding(vertical = 5.dp).fillMaxWidth().height(1.dp).background(HearthColors.line))
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (switchGroups) {
                        Row(Modifier.weight(1f).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                            for (mode in listOf(CraftDockItem.LIGHT, CraftDockItem.COLOR)) {
                                val isColor = mode == CraftDockItem.COLOR
                                val chosen = isColor == colorSelected
                                Box(
                                    Modifier.weight(1f, fill = false).heightIn(min = 40.dp)
                                        .selectable(chosen, role = Role.Tab) { colorSelected = isColor }
                                        .hearthTag("craft.adjust.group.${mode.name.lowercase()}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        state.dockName(mode),
                                        Modifier.background(if (chosen) HearthColors.surface4 else HearthColors.surface1, HearthShapes.clip)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        style = HearthType.label,
                                        color = if (chosen) HearthColors.textPrimary else HearthColors.textTertiary,
                                    )
                                }
                            }
                        }
                    } else {
                        HearthIcon(
                            if (light) HearthIconName.Exposure else HearthIconName.Filter,
                            null, Modifier.size(18.dp), if (light) HearthColors.photo else HearthColors.ember,
                        )
                        Text(
                            state.dockName(if (light) CraftDockItem.LIGHT else CraftDockItem.COLOR),
                            Modifier.weight(1f), style = HearthType.headline, color = HearthColors.textPrimary,
                        )
                    }
                    if (light && canAuto) {
                        InspectorToggle(
                            state.text("Auto", "تلقائي", "自动"), HearthIconName.Sparkles,
                            "craft.adjust.auto", autoOn, !state.busy && !blocked,
                        ) { onAction(PhotoLaneAAction.Auto(!autoOn)) }
                    } else if (!light && monochrome != null) {
                        InspectorToggle(
                            state.text("B&W", "رمادي", "黑白"), HearthIconName.Contrast,
                            "craft.adjust.bw", monochromeOn,
                            !state.busy && !blocked && monochrome.previewable && monochrome.enabled,
                            onMonochrome,
                        )
                    }
                }
                items.forEach { slider ->
                    key(slider.key) {
                        PhotoEverydaySliderRow(state, slider, blocked, onAction, inspector = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorToggle(
    text: String,
    icon: HearthIconName,
    tag: String,
    active: Boolean,
    enabled: Boolean,
    action: () -> Unit,
) {
    val tint = when {
        !enabled -> HearthColors.textTertiary
        active -> HearthColors.onEmber
        else -> HearthColors.textPrimary
    }
    Box(
        Modifier.heightIn(min = 40.dp).semantics { selected = active }.hearthTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(if (active) HearthColors.ember else HearthColors.surface3, HearthShapes.pill)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HearthIcon(icon, null, Modifier.size(15.dp), tint)
            Text(text, color = tint, style = HearthType.label)
        }
    }
}

/** Measure actual localized names. Keep the current mode visible and move whole tabs into More. */
@Composable
private fun InspectorModes(
    state: CraftWorkspaceState,
    tools: List<Pair<String, String>>,
    active: String?,
    blocked: Boolean,
    hasAdjustments: Boolean,
    onReset: () -> Unit,
    onAction: (CraftAction) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val tabs = listOf("" to state.text("Sliders", "المؤشرات", "滑块")) + tools
    val current = active.orEmpty()
    val measure = rememberTextMeasurer()
    val style = HearthType.label
    val density = LocalDensity.current
    val widths = remember(tabs, measure, style, density) {
        tabs.map { (_, label) -> with(density) { (measure.measure(label, style).size.width.toDp() + 20.dp).coerceAtLeast(48.dp) } }
    }
    fun select(id: String) {
        menu = false
        onAction(CraftAction.SelectTool(if (id == current) "" else id))
    }
    fun tag(id: String) = if (id.isEmpty()) "craft.adjust.pro.sliders" else hearthSafeTag("craft.adjust.pro", id)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val resetSpace = 44.dp
        val tabSpace = maxWidth - resetSpace
        val room = if (widths.fold(0.dp) { sum, width -> sum + width } > tabSpace) tabSpace - 44.dp else tabSpace
        val selectedIndex = tabs.indexOfFirst { it.first == current }.coerceAtLeast(0)
        var remaining = room - widths[selectedIndex]
        val visible = tabs.indices.filter { i ->
            when {
                i == selectedIndex -> true
                widths[i] > remaining -> false
                else -> { remaining -= widths[i]; true }
            }
        }
        val hidden = tabs.indices.filterNot { it in visible }
        Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) {
                for (i in visible) {
                    val (id, label) = tabs[i]
                    val selected = current == id
                    Box(
                        Modifier.weight(widths[i].value).heightIn(min = 44.dp)
                            .selectable(selected, !state.busy && (!blocked || id.isEmpty()), Role.Tab) { select(id) }
                            .hearthTag(tag(id)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label, Modifier.padding(vertical = 10.dp),
                            style = style, color = if (selected) HearthColors.ember else HearthColors.textSecondary,
                        )
                        if (selected) {
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth(.85f).height(2.dp).background(HearthColors.ember))
                        } else if (id in state.stagedTools) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.dp).background(HearthColors.ember, HearthShapes.pill))
                        }
                    }
                }
            }
            if (hidden.isNotEmpty()) {
                Box {
                    HearthIconButton(
                        HearthIconName.More, state.text("More adjustments", "المزيد من التعديلات", "更多调整"),
                        { menu = true }, Modifier.size(44.dp).hearthTag("craft.adjust.pro.more"), enabled = !state.busy,
                    )
                    DropdownMenu(
                        expanded = menu && !state.busy, onDismissRequest = { menu = false },
                        containerColor = HearthColors.surface2,
                    ) {
                        for (i in hidden) {
                            val (id, label) = tabs[i]
                            DropdownMenuItem(
                                text = {
                                    Text(if (id in state.stagedTools) "$label ·" else label,
                                        style = HearthType.body, color = HearthColors.textPrimary)
                                },
                                enabled = !blocked || id.isEmpty(),
                                modifier = Modifier.hearthTag(tag(id)),
                                onClick = { select(id) },
                            )
                        }
                    }
                }
            }
            HearthIconButton(
                HearthIconName.Refresh, state.text("Reset adjustments", "إعادة ضبط التعديلات", "重置调整"),
                onReset, Modifier.size(resetSpace).hearthTag("craft.adjust.reset.all"),
                enabled = hasAdjustments && !state.busy && !blocked,
            )
        }
    }
}

internal fun stackInspectorSlider(width: Dp, fontScale: Float): Boolean =
    width < (76 * fontScale).dp + (52 * fontScale).dp.coerceAtLeast(48.dp) + 146.dp

@Composable
internal fun PhotoInspectorSlider(
    state: CraftWorkspaceState,
    slider: PhotoEverydaySlider,
    label: String,
    value: Float,
    formatted: String,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onEntry: () -> Unit,
) {
    val changed = value != 0f
    val key = slider.key
    val style = HearthType.label
    val numeric = HearthType.numeric
    val scale = LocalDensity.current.fontScale
    val labelWidth = (76 * scale).dp
    val valueWidth = (52 * scale).dp.coerceAtLeast(48.dp)
    @Composable
    fun Value() {
        Box(
            Modifier.width(valueWidth).heightIn(min = 44.dp)
                .hearthTag("craft.adjust.value.$key")
                .clickable(enabled = enabled, role = Role.Button,
                    onClickLabel = state.text("Enter value", "إدخال قيمة", "输入数值"), onClick = onEntry),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                formatted,
                Modifier.fillMaxWidth().clip(HearthShapes.clipLabel)
                    .background(if (changed) HearthColors.ember.copy(alpha = .13f) else HearthColors.surface2)
                    .padding(vertical = 5.dp),
                style = numeric, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = if (changed) HearthColors.ember else HearthColors.textSecondary,
            )
        }
    }
    @Composable
    fun Reset() {
        if (changed && enabled) {
            HearthIconButton(
                HearthIconName.Refresh, state.text("Reset $label", "إعادة ضبط $label", "重置$label"),
                { onChange(0f) }, Modifier.size(36.dp).hearthTag("craft.adjust.reset.$key"),
            )
        } else Spacer(Modifier.width(36.dp))
    }
    @Composable
    fun Track(modifier: Modifier) {
        HearthRulerSlider(
            value, onChange, label, formatted, modifier.hearthTag("craft.adjust.$key"),
            range = slider.range, step = slider.step, enabled = enabled, showHeader = false, compactTrack = true,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().hearthTag("craft.adjust.tab.$key")) {
        val stacked = stackInspectorSlider(maxWidth, scale)
        val tint = if (enabled) HearthColors.textPrimary else HearthColors.textTertiary
        if (stacked) {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = style, color = tint)
                    Reset()
                    Value()
                }
                Track(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(labelWidth), style = style, color = tint)
                Track(Modifier.weight(1f))
                Value()
                Reset()
            }
        }
    }
}
