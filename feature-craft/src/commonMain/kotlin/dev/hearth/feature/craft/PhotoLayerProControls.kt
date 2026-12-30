package dev.hearth.feature.craft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.HearthBadge
import dev.hearth.core.ui.HearthChoiceChip
import dev.hearth.core.ui.HearthColors
import dev.hearth.core.ui.HearthIcon
import dev.hearth.core.ui.HearthIconButton
import dev.hearth.core.ui.HearthIconName
import dev.hearth.core.ui.HearthShapes
import dev.hearth.core.ui.HearthTextField
import dev.hearth.core.ui.HearthType
import dev.hearth.core.ui.hearthConfirm
import dev.hearth.core.ui.hearthTag

/** Verified PhotoCraft native Rust command IDs from `photocraft-commands.json`. */
internal const val PHOTO_CMD_CONVERT_TO_SMART_OBJECT = "layer.smartObjects.convertToSmartObject"
internal const val PHOTO_CMD_SMART_OBJECT_TO_LAYERS = "layer.smartObjects.convertToLayers"
internal const val PHOTO_CMD_LOCK_LAYERS = "layer.lockLayers"
internal const val PHOTO_CMD_GROUP_LAYERS = "layer.groupLayers"
internal const val PHOTO_CMD_UNGROUP_LAYERS = "layer.ungroupLayers"
internal const val PHOTO_CMD_LAYER_VIA_COPY = "layer.new.layerViaCopy"
internal const val PHOTO_CMD_IMAGE_REVEAL_ALL = "image.revealAll"

/** Filter categories for multi-layer photo compositions (LayerGen splits, SVG/Shape/Text stacks). */
internal enum class PhotoLayerTypeFilter {
    ALL,
    PIXEL,
    SHAPE,
    TEXT,
    SMART,
    ADJUSTMENT,
    FILTER,
    GROUP,
}

/** Aggregate telemetry for the active PhotoCraft layer stack. */
internal data class PhotoLayerStackStats(
    val total: Int,
    val visible: Int,
    val hidden: Int,
    val groups: Int,
    val locked: Int,
)

/** Resolved quick-action chip descriptor for [PhotoLayerProQuickChips]. */
internal data class PhotoLayerQuickChipSpec(
    val commandId: String,
    val labelEn: String,
    val labelAr: String,
    val labelZh: String,
    val selected: Boolean = false,
    val useLayerCommand: Boolean = false,
    val tag: String,
)

internal fun matchesPhotoLayerType(type: String, filter: PhotoLayerTypeFilter): Boolean {
    val normalized = type.trim().lowercase()
    return when (filter) {
        PhotoLayerTypeFilter.ALL -> true
        PhotoLayerTypeFilter.PIXEL -> normalized == "pixel" || normalized == "raster"
        PhotoLayerTypeFilter.SHAPE -> normalized == "shape"
        PhotoLayerTypeFilter.TEXT -> normalized == "type" || normalized == "text"
        PhotoLayerTypeFilter.SMART ->
            normalized == "smart object" || normalized == "smartobject" || normalized == "smart"
        PhotoLayerTypeFilter.ADJUSTMENT -> normalized == "adjustment"
        PhotoLayerTypeFilter.FILTER -> normalized == "filter"
        PhotoLayerTypeFilter.GROUP -> normalized == "group"
    }
}

internal fun matchesPhotoLayerFilter(
    layer: CraftLayer,
    filter: PhotoLayerTypeFilter,
    query: String,
): Boolean {
    if (!matchesPhotoLayerType(layer.type, filter)) return false
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return true
    return layer.name.contains(trimmed, ignoreCase = true)
}

/** Hide descendants of collapsed groups while keeping every layer in authoritative state. */
private fun visibleLayerStack(layers: List<CraftLayer>): List<CraftLayer> {
    val result = ArrayList<CraftLayer>(layers.size)
    var collapsedDepth: Int? = null
    for (layer in layers) {
        val cut = collapsedDepth
        if (cut != null) {
            if (layer.depth > cut) continue else collapsedDepth = null
        }
        result.add(layer)
        if (layer.type.equals("Group", true) && !layer.expanded) {
            collapsedDepth = layer.depth
        }
    }
    return result
}

/** Search the complete document without mutating group expansion or the native selection. */
internal fun filterVisiblePhotoLayers(
    layers: List<CraftLayer>,
    filter: PhotoLayerTypeFilter,
    query: String,
): List<CraftLayer> {
    if (filter == PhotoLayerTypeFilter.ALL && query.isBlank()) return visibleLayerStack(layers)
    return layers.filter { matchesPhotoLayerFilter(it, filter, query) }
}

internal fun photoLayerFilterCounts(layers: List<CraftLayer>, query: String): Map<PhotoLayerTypeFilter, Int> {
    val candidates = if (query.isBlank()) layers else layers.filter {
        matchesPhotoLayerFilter(it, PhotoLayerTypeFilter.ALL, query)
    }
    return PhotoLayerTypeFilter.entries.associateWith { kind ->
        candidates.count { matchesPhotoLayerType(it.type, kind) }
    }
}

internal fun computePhotoLayerStackStats(layers: List<CraftLayer>): PhotoLayerStackStats {
    var visible = 0
    var hidden = 0
    var groups = 0
    var locked = 0
    for (layer in layers) {
        if (layer.visible) visible++ else hidden++
        if (matchesPhotoLayerType(layer.type, PhotoLayerTypeFilter.GROUP)) groups++
        if (layer.locked || layer.positionLocked || layer.isBackground) locked++
    }
    return PhotoLayerStackStats(
        total = layers.size,
        visible = visible,
        hidden = hidden,
        groups = groups,
        locked = locked,
    )
}

internal fun resolvePhotoLayerProQuickChips(
    activeLayer: CraftLayer?,
    enabledCmds: Set<String>,
    hasSelection: Boolean = false,
): List<PhotoLayerQuickChipSpec> = buildList {
    if (activeLayer != null) {
        val isSmart = matchesPhotoLayerType(activeLayer.type, PhotoLayerTypeFilter.SMART)
        val isGroup = matchesPhotoLayerType(activeLayer.type, PhotoLayerTypeFilter.GROUP)
        if (!isSmart && PHOTO_CMD_CONVERT_TO_SMART_OBJECT in enabledCmds) {
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_CONVERT_TO_SMART_OBJECT,
                    labelEn = "Smart Object",
                    labelAr = "كائن ذكي",
                    labelZh = "转为智能对象",
                    tag = "photo.layers.pro.smart_object",
                ),
            )
        } else if (isSmart && PHOTO_CMD_SMART_OBJECT_TO_LAYERS in enabledCmds) {
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_SMART_OBJECT_TO_LAYERS,
                    labelEn = "Unpack Smart",
                    labelAr = "فك الكائن الذكي",
                    labelZh = "拆分为图层",
                    tag = "photo.layers.pro.unpack_smart",
                ),
            )
        }
        if (!activeLayer.isBackground && PHOTO_CMD_LOCK_LAYERS in enabledCmds) {
            val isLocked = activeLayer.locked || activeLayer.positionLocked
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_LOCK_LAYERS,
                    labelEn = if (isLocked) "Unlock Layer" else "Lock Layer",
                    labelAr = if (isLocked) "فك قفل الطبقة" else "قفل الطبقة",
                    labelZh = if (isLocked) "解锁图层" else "锁定图层",
                    selected = isLocked,
                    tag = "photo.layers.pro.lock",
                ),
            )
        }
        if (isGroup && PHOTO_CMD_UNGROUP_LAYERS in enabledCmds) {
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_UNGROUP_LAYERS,
                    labelEn = "Ungroup",
                    labelAr = "فك المجموعة",
                    labelZh = "取消编组",
                    tag = "photo.layers.pro.ungroup",
                ),
            )
        } else if (!isGroup && !activeLayer.isBackground && PHOTO_CMD_GROUP_LAYERS in enabledCmds) {
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_GROUP_LAYERS,
                    labelEn = "Group",
                    labelAr = "تجميع",
                    labelZh = "编组",
                    tag = "photo.layers.pro.group",
                ),
            )
        }
        if (hasSelection && PHOTO_CMD_LAYER_VIA_COPY in enabledCmds) {
            add(
                PhotoLayerQuickChipSpec(
                    commandId = PHOTO_CMD_LAYER_VIA_COPY,
                    labelEn = "Via Copy",
                    labelAr = "طبقة بالنسخ",
                    labelZh = "拷贝到新图层",
                    tag = "photo.layers.pro.via_copy",
                ),
            )
        }
    }
    if (PHOTO_CMD_IMAGE_REVEAL_ALL in enabledCmds) {
        add(
            PhotoLayerQuickChipSpec(
                commandId = PHOTO_CMD_IMAGE_REVEAL_ALL,
                labelEn = "Reveal All",
                labelAr = "إظهار الكل",
                labelZh = "显示全部",
                useLayerCommand = true,
                tag = "photo.layers.pro.reveal_all",
            ),
        )
    }
}

internal fun buildPhotoLayerProAction(spec: PhotoLayerQuickChipSpec): CraftAction =
    if (spec.useLayerCommand) CraftAction.LayerCommand(spec.commandId, "{}")
    else CraftAction.Run(spec.commandId)

private fun CraftWorkspaceState.filterChipLabel(
    filter: PhotoLayerTypeFilter,
    count: Int,
): String {
    val base = when (filter) {
        PhotoLayerTypeFilter.ALL -> text("All", "الكل", "全部")
        PhotoLayerTypeFilter.PIXEL -> text("Pixel", "بكسل", "像素")
        PhotoLayerTypeFilter.SHAPE -> text("Shape", "شكل", "形状")
        PhotoLayerTypeFilter.TEXT -> text("Text", "نص", "文字")
        PhotoLayerTypeFilter.SMART -> text("Smart", "ذكي", "智能")
        PhotoLayerTypeFilter.ADJUSTMENT -> text("Adj", "ضبط", "调整")
        PhotoLayerTypeFilter.FILTER -> text("Filter", "مرشح", "滤镜")
        PhotoLayerTypeFilter.GROUP -> text("Group", "مجموعة", "组")
    }
    return "$base ($count)"
}

/**
 * Compact search bar, layer-kind filter chips, and stack visibility/lock telemetry pill row
 * for navigating dense multi-layer compositions (6–32 layer LayerGen splits & vector stacks).
 */
@Composable
internal fun PhotoLayerFilterBar(
    state: CraftWorkspaceState,
    query: String,
    onQueryChange: (String) -> Unit,
    filter: PhotoLayerTypeFilter,
    onFilterChange: (PhotoLayerTypeFilter) -> Unit,
    onShowAllVisible: (() -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val stats = remember(state.layers) { computePhotoLayerStackStats(state.layers) }
    val typeCounts = remember(state.layers, query) { photoLayerFilterCounts(state.layers, query) }
    val isFiltered = filter != PhotoLayerTypeFilter.ALL || query.isNotBlank()
    val matchedCount = typeCounts.getValue(filter)

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HearthTextField(
                value = query,
                onValueChange = onQueryChange,
                label = state.text("Filter layers…", "تصفية الطبقات…", "筛选图层…"),
                modifier = Modifier
                    .weight(1f)
                    .hearthTag("photo.layers.filter.search"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            if (isFiltered || query.isNotEmpty()) {
                HearthIconButton(
                    icon = HearthIconName.Close,
                    label = state.text("Clear search and filters", "مسح البحث والفلاتر", "清除搜索和筛选"),
                    onClick = { onQueryChange(""); onFilterChange(PhotoLayerTypeFilter.ALL) },
                    modifier = Modifier.hearthTag("photo.layers.filter.clear"),
                )
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PhotoLayerTypeFilter.entries.forEach { entry ->
                val count = typeCounts[entry] ?: 0
                HearthChoiceChip(
                    label = state.filterChipLabel(entry, count),
                    selected = filter == entry,
                    onClick = { onFilterChange(entry) },
                    modifier = Modifier.hearthTag("photo.layers.filter.${entry.name.lowercase()}"),
                )
            }
        }

        if (stats.hidden > 0 || stats.locked > 0 || stats.groups > 0 || isFiltered) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (stats.hidden > 0) {
                    if (onShowAllVisible != null) {
                        val canShowAll = !state.busy
                        Row(
                            Modifier
                                .clip(HearthShapes.pill)
                                .background(HearthColors.ember.copy(alpha = 0.14f))
                                .border(
                                    1.dp,
                                    HearthColors.ember.copy(alpha = 0.45f),
                                    HearthShapes.pill,
                                )
                                .alpha(if (canShowAll) 1f else 0.5f)
                                .clickable(enabled = canShowAll, role = Role.Button) {
                                    haptic.hearthConfirm()
                                    onShowAllVisible()
                                }
                                .hearthTag("photo.layers.filter.show_all")
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HearthIcon(
                                HearthIconName.Hidden,
                                null,
                                Modifier.size(14.dp),
                                tint = HearthColors.ember,
                            )
                            Text(
                                state.text(
                                    "${stats.hidden} hidden · Show all",
                                    "${stats.hidden} مخفية · إظهار الكل",
                                    "已隐藏 ${stats.hidden} 层 · 全部显示",
                                ),
                                style = HearthType.clipLabel,
                                color = HearthColors.ember,
                            )
                        }
                    } else {
                        HearthBadge(
                            label = state.text(
                                "${stats.hidden} hidden",
                                "${stats.hidden} مخفية",
                                "已隐藏 ${stats.hidden} 层",
                            ),
                            icon = HearthIconName.Hidden,
                            tint = HearthColors.textSecondary,
                        )
                    }
                }
                if (isFiltered) {
                    HearthBadge(
                        label = "$matchedCount / ${stats.total}",
                        icon = HearthIconName.Filter,
                        tint = if (matchedCount == 0) HearthColors.warning else HearthColors.ember,
                    )
                }
                if (stats.groups > 0) {
                    HearthBadge(
                        label = if (stats.groups == 1) {
                            state.text("1 group", "مجموعة واحدة", "1 组")
                        } else {
                            state.text(
                                "${stats.groups} groups",
                                "${stats.groups} مجموعات",
                                "${stats.groups} 组",
                            )
                        },
                        icon = HearthIconName.Folder,
                        tint = HearthColors.textSecondary,
                    )
                }
                if (stats.locked > 0) {
                    HearthBadge(
                        label = state.text(
                            "${stats.locked} locked",
                            "${stats.locked} مقفلة",
                            "${stats.locked} 已锁定",
                        ),
                        icon = HearthIconName.Lock,
                        tint = HearthColors.textSecondary,
                    )
                }
            }
        }
    }
}

/**
 * Context-sensitive Smart Object, Layer Lock, Group/Ungroup, Layer via Copy, and Reveal All
 * quick chips. Only renders chips whose verified native PhotoCraft command ID is in [enabledCmds].
 */
@Composable
internal fun PhotoLayerProQuickChips(
    state: CraftWorkspaceState,
    activeLayer: CraftLayer?,
    enabledCmds: Set<String>,
    noDrafts: Boolean,
    onAction: (CraftAction) -> Unit,
) {
    val hasSelection =
        state.photoSelectionBounds != null || state.photoSelectionContext?.hasSelection == true
    val chips = remember(activeLayer, enabledCmds, hasSelection) {
        resolvePhotoLayerProQuickChips(
            activeLayer = activeLayer,
            enabledCmds = enabledCmds,
            hasSelection = hasSelection,
        )
    }
    if (chips.isEmpty()) return

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chips.forEach { spec ->
            HearthChoiceChip(
                label = state.text(spec.labelEn, spec.labelAr, spec.labelZh),
                selected = spec.selected,
                onClick = { onAction(buildPhotoLayerProAction(spec)) },
                modifier = Modifier.hearthTag(spec.tag),
                enabled = noDrafts,
            )
        }
    }
}
