package dev.hearth.feature.craft

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hearth.core.ui.*

/** Each tab or tool shortcut maps to the corresponding engine panel. */
internal enum class CraftDockItem(val panel: CraftPanel, val icon: HearthIconName) {
    EDIT(CraftPanel.ADJUST, HearthIconName.Adjust),
    PRESETS(CraftPanel.ADJUST, HearthIconName.Sparkles),
    LIGHT(CraftPanel.ADJUST, HearthIconName.Exposure),
    COLOR(CraftPanel.ADJUST, HearthIconName.Adjust),
    FILTERS(CraftPanel.ADJUST, HearthIconName.Filter),
    CROP(CraftPanel.CROP, HearthIconName.Crop),
    DRAW(CraftPanel.PAINT, HearthIconName.Brush),
    HEAL(CraftPanel.PAINT, HearthIconName.Heal),
    SHAPES(CraftPanel.PAINT, HearthIconName.Shapes),
    VECTORIZE(CraftPanel.TOOLS, HearthIconName.Vectorize),
    LIQUIFY(CraftPanel.ADJUST, HearthIconName.Liquify),
    SELECT(CraftPanel.SELECT, HearthIconName.Select),
    TEXT(CraftPanel.TEXT, HearthIconName.Text),
    LAYERS(CraftPanel.LAYERS, HearthIconName.Layers),
    CLIP(CraftPanel.TIMELINE, HearthIconName.Video),
    AUDIO(CraftPanel.AUDIO, HearthIconName.Audio),
    EFFECTS(CraftPanel.ADJUST, HearthIconName.Filter),
    ALL(CraftPanel.TOOLS, HearthIconName.Search),
}

internal val craftPhotoDock = listOf(
    CraftDockItem.EDIT,
    CraftDockItem.PRESETS,
    CraftDockItem.DRAW,
    CraftDockItem.HEAL,
    CraftDockItem.TEXT,
    CraftDockItem.SHAPES,
    CraftDockItem.VECTORIZE,
    CraftDockItem.CROP,
    CraftDockItem.SELECT,
    CraftDockItem.LIQUIFY,
    CraftDockItem.FILTERS,
    CraftDockItem.LAYERS,
    CraftDockItem.ALL,
)

internal val craftPhotoQuickTools = listOf(
    CraftDockItem.EDIT, CraftDockItem.DRAW, CraftDockItem.HEAL, CraftDockItem.TEXT, CraftDockItem.CROP, CraftDockItem.FILTERS,
)

internal val craftVideoDock = listOf(
    CraftDockItem.CLIP, CraftDockItem.LAYERS, CraftDockItem.EFFECTS, CraftDockItem.AUDIO, CraftDockItem.TEXT,
)

internal fun CraftWorkspaceState.dockName(item: CraftDockItem): String = when (item) {
    CraftDockItem.EDIT -> text("Adjust", "ضبط", "调整")
    CraftDockItem.PRESETS -> text("Presets", "قوالب", "预设")
    CraftDockItem.LIGHT -> text("Light", "الإضاءة", "光线")
    CraftDockItem.COLOR -> text("Color", "الألوان", "色彩")
    CraftDockItem.FILTERS -> text("Filters", "مرشحات", "滤镜")
    CraftDockItem.CROP -> text("Crop", "قص", "裁剪")
    CraftDockItem.DRAW -> text("Draw", "رسم", "绘画")
    CraftDockItem.HEAL -> text("Heal", "معالجة", "修复")
    CraftDockItem.SHAPES -> text("Shapes", "أشكال", "形状")
    CraftDockItem.VECTORIZE -> text("Vectorize", "تحويل SVG", "矢量化")
    CraftDockItem.LIQUIFY -> text("Liquify", "تسييل", "液化")
    CraftDockItem.SELECT -> text("Select", "تحديد", "选区")
    CraftDockItem.TEXT -> if (photo) text("Text", "نص", "文字") else text("Titles", "العناوين", "标题")
    CraftDockItem.LAYERS -> if (photo) text("Layers", "طبقات", "图层") else text("Media", "وسائط", "媒体")
    CraftDockItem.CLIP -> text("Cut", "المونتاج", "剪辑")
    CraftDockItem.AUDIO -> text("Sound", "الصوت", "声音")
    CraftDockItem.EFFECTS -> text("Look", "المظهر", "画面")
    CraftDockItem.ALL -> text("Tools", "أدوات", "工具")
}

@Composable
internal fun CraftToolDock(
    state: CraftWorkspaceState,
    items: List<CraftDockItem>,
    open: CraftDockItem?,
    onOpen: (CraftDockItem) -> Unit,
    modifier: Modifier = Modifier,
    quickTools: Boolean = false,
) {
    val haptic = LocalHapticFeedback.current
    Column(modifier.fillMaxWidth().background(if (quickTools) HearthColors.surface2 else HearthColors.surface1)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(HearthColors.line.copy(alpha = .45f)))
        BoxWithConstraints(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val expandedPhoto = state.photo && !quickTools && items == craftPhotoDock && maxWidth >= 600.dp
            val density = LocalDensity.current
            val inset = 6.dp
            val gap = 2.dp
            val labelStyle = if (expandedPhoto) HearthType.clipLabel.copy(fontSize = 11.sp) else HearthType.clipLabel
            // Measure the localized labels in the same font and scale as Text. Allow a little
            // space around each label, and keep short labels at least a full touch target wide.
            val photoWidthsPx = if (expandedPhoto) {
                val measurer = rememberTextMeasurer(cacheSize = items.size)
                with(density) {
                    items.map { item ->
                        val label = measurer.measure(state.dockName(item), labelStyle, softWrap = false, maxLines = 1)
                        maxOf(48.dp.roundToPx(), label.size.width + 2 * 4.dp.roundToPx())
                    }
                }
            } else null
            val requiredWidth = if (photoWidthsPx != null) {
                with(density) {
                    (photoWidthsPx.sum() + 2 * inset.roundToPx() + (items.size - 1) * gap.roundToPx()).toDp()
                }
            } else (items.size * 56).dp
            val fits = maxWidth >= requiredWidth && (expandedPhoto || density.fontScale <= 1.45f)
            val rowLimit = maxOf(requiredWidth, (items.size * 124).dp)
            Row(
                Modifier.then(if (fits) Modifier.widthIn(max = rowLimit) else Modifier)
                    .fillMaxWidth()
                    .then(if (fits) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                    .padding(horizontal = inset, vertical = 4.dp)
                    .selectableGroup()
                    .hearthTag(if (quickTools) "craft.quick_tools" else "craft.dock"),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            ) {
                items.forEachIndexed { index, item ->
                    val selected = item == open
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val color by animateColorAsState(
                        when {
                            state.busy -> HearthColors.textTertiary
                            selected -> HearthColors.ember
                            else -> HearthColors.textSecondary
                        },
                        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
                        label = "dock tint",
                    )
                    val bgColor by animateColorAsState(
                        when {
                            selected -> HearthColors.ember.copy(alpha = if (pressed) .22f else .14f)
                            pressed -> HearthColors.surface2
                            else -> Color.Transparent
                        },
                        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
                        label = "dock bg",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = when {
                            pressed && !state.busy -> 0.88f
                            selected -> 1.09f
                            else -> 1f
                        },
                        animationSpec = hearthSnappySpring(visibilityThreshold = 0.005f),
                        label = "dock icon scale",
                    )
                    val indicatorWidth by animateDpAsState(
                        targetValue = if (selected) 18.dp else 0.dp,
                        animationSpec = hearthSnappySpring(),
                        label = "dock indicator",
                    )
                    // Share spare width proportionally. A scrolling row needs fixed widths.
                    val widthPx = photoWidthsPx?.get(index)
                    val slot = when {
                        fits -> Modifier.weight(widthPx?.toFloat() ?: 1f)
                        widthPx != null -> Modifier.width(with(density) { widthPx.toDp() })
                        else -> Modifier.width(64.dp)
                    }
                    Column(
                        slot
                            .clip(HearthShapes.image)
                            .background(bgColor)
                            .selectable(
                                selected,
                                enabled = !state.busy,
                                role = if (quickTools || item == CraftDockItem.ALL) Role.Button else Role.Tab,
                                interactionSource = interaction,
                                indication = null,
                            ) {
                                haptic.hearthTick()
                                onOpen(item)
                            }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 2.dp, vertical = 4.dp)
                            .hearthTag("craft.dock.${item.name.lowercase()}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        Box(
                            Modifier
                                .width(indicatorWidth)
                                .height(2.5.dp)
                                .clip(HearthShapes.pill)
                                .background(HearthColors.ember),
                        )
                        HearthIcon(
                            item.icon,
                            null,
                            Modifier
                                .size(if (expandedPhoto) 20.dp else 19.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                            tint = color,
                        )
                        Text(
                            state.dockName(item), style = labelStyle, color = color,
                            textAlign = TextAlign.Center, maxLines = 1, softWrap = !expandedPhoto,
                            overflow = if (expandedPhoto) TextOverflow.Clip else TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** An open tool: content-hugging compact tray by default, with smooth size transitions and an optional slim header. */
@Composable
internal fun CraftToolPanel(
    state: CraftWorkspaceState,
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** When this changes the controls scroll back to the top, e.g. to show a newly chosen tool's settings. */
    scrollKey: Any? = null,
    backLabel: String? = null,
    showHeader: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = remember(scrollKey) { ScrollState(0) }
    Column(
        modifier
            .background(HearthColors.surface1)
            .animateContentSize(animationSpec = hearthGentleSpring())
            .hearthTag("craft.tool_panel"),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(HearthColors.line.copy(alpha = .45f)))
        if (showHeader || backLabel != null) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (backLabel != null) {
                    HearthIconButton(HearthIconName.Back, backLabel, onClose, Modifier.hearthTag("craft.tool_panel.close"))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    title,
                    Modifier.weight(1f),
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (backLabel == null)
                    HearthIconButton(
                        HearthIconName.Close,
                        state.text("Close $title", "إغلاق $title", "关闭$title"),
                        onClose,
                        Modifier.hearthTag("craft.tool_panel.close"),
                    )
            }
        }
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = 14.dp, vertical = if (showHeader || backLabel != null) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}
