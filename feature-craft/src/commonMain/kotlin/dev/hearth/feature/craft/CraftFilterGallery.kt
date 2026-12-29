package dev.hearth.feature.craft

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

private val popularFilterOrder = listOf(
    "filter.blur.gaussianBlur",
    "filter.sharpen.unsharpMask",
    "filter.sharpen.smartSharpen",
    "filter.noise.addNoise",
    "filter.stylize.oilPaint",
    "filter.blurGallery.tiltShift",
    "filter.blurGallery.irisBlur",
    "filter.blur.motionBlur",
    "filter.blur.radialBlur",
    "filter.blur.surfaceBlur",
    "filter.render.lensFlare",
    "filter.stylize.emboss",
    "filter.pixelate.mosaic",
    "filter.pixelate.crystallize",
    "filter.pixelate.colorHalftone",
    "filter.other.highPass",
    "filter.distort.twirl",
    "filter.distort.ripple",
    "filter.stylize.findEdges",
)

/** Horizontal category pills + lazy thumbnail strip so the photo stays large while browsing effects. */
@Composable
internal fun CraftFilterGallery(state: CraftWorkspaceState, selected: String?, onAction: (CraftAction) -> Unit) {
    val catalog = remember(state.tools) {
        state.tools.filter { (it.id.startsWith("filter.") || it.category == "Filter") && it.id != "filter.lastFilter" }
    }
    val popularLabel = state.text("Popular", "شائع", "常用")
    val groups = remember(catalog, popularLabel) {
        val usable = catalog.filter { it.enabled && it.previewable }.distinctBy { it.id }
        val byId = usable.associateBy { it.id }
        val popular = popularFilterOrder.mapNotNull { byId[it] }
        val grouped = linkedMapOf<String, List<CraftTool>>()
        if (popular.isNotEmpty()) grouped[popularLabel] = popular
        usable.groupBy(::filterGroup).forEach { (k, v) -> grouped[k] = v }
        grouped
    }
    var group by rememberSaveable(state.projectId) { mutableStateOf<String?>(null) }
    var search by rememberSaveable(state.projectId) { mutableStateOf(false) }
    val currentGroup = group?.takeIf { it in groups } ?: groups.keys.firstOrNull()
    val filters = groups[currentGroup].orEmpty()
    val listState = rememberLazyListState()
    LaunchedEffect(currentGroup) {
        if (filters.isNotEmpty()) listState.scrollToItem(0)
    }
    val currentAction by rememberUpdatedState(onAction)
    // Only ask Rust to render thumbnails near the visible viewport instead of queuing the whole category.
    val visibleIds by remember(filters, selected, search) {
        derivedStateOf {
            if (selected != null || search || filters.isEmpty()) emptyList()
            else {
                val visible = listState.layoutInfo.visibleItemsInfo
                val start = (visible.firstOrNull()?.index ?: 0).coerceIn(0, filters.lastIndex)
                val end = ((visible.lastOrNull()?.index ?: 5) + 4).coerceIn(start, filters.lastIndex)
                filters.subList(start, end + 1).map { it.id }
            }
        }
    }
    LaunchedEffect(state.projectId, state.revision, visibleIds) {
        currentAction(CraftAction.Thumbnails(visibleIds))
    }
    DisposableEffect(state.projectId) {
        onDispose { currentAction(CraftAction.Thumbnails(emptyList())) }
    }
    if (selected != null) {
        CraftCommandForm(state, onAction, showTitle = false)
        return
    }
    if (filters.isEmpty()) {
        Text(
            state.text("The photo engine offers no filters here.", "لا يوفر محرك الصور مرشحات هنا.", "照片引擎在此不提供滤镜。"),
            style = HearthType.body,
            color = HearthColors.textSecondary,
        )
        return
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HearthIconButton(
            HearthIconName.Search,
            state.text("Search all filters", "البحث في كل المرشحات", "搜索所有滤镜"),
            { search = true },
            enabled = !state.busy && catalog.isNotEmpty(),
        )
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            groups.keys.forEach { name ->
                HearthChoiceChip(
                    name,
                    currentGroup == name,
                    { group = name },
                    Modifier.hearthTag(hearthSafeTag("craft.filter.group", name)),
                )
            }
        }
    }
    if (search) {
        CraftToolPicker(state, catalog, { search = false }) { id ->
            onAction(CraftAction.SelectTool(id, previewFilter = true))
            search = false
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(filters, key = { it.id }) { tool ->
            FilterTile(state, tool, Modifier.width(82.dp), onAction)
        }
    }
}

@Composable
private fun FilterTile(state: CraftWorkspaceState, tool: CraftTool, modifier: Modifier, onAction: (CraftAction) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val staged = tool.id in state.stagedTools
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by hearthPressScale(pressed && !state.busy, pressedScale = 0.93f)
    val borderColor by animateColorAsState(
        if (staged) HearthColors.ember else HearthColors.line.copy(alpha = .5f),
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "filter border",
    )
    val labelColor by animateColorAsState(
        if (staged) HearthColors.ember else HearthColors.textSecondary,
        animationSpec = hearthMotionSpec(HearthMotion.standardMillis),
        label = "filter label",
    )
    val thumb = state.thumbnails[tool.id]
    val shimmerAlpha = if (thumb == null && !LocalHearthReducedMotion.current) {
        val pulse = rememberInfiniteTransition(label = "filter shimmer")
        val a by pulse.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.72f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "filter shimmer alpha",
        )
        a
    } else 0.55f
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                enabled = !state.busy,
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
            ) {
                haptic.hearthTick()
                onAction(CraftAction.SelectTool(tool.id, previewFilter = true))
            }
            .hearthTag(hearthSafeTag("craft.filter", tool.id)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(1f)
                .clip(HearthShapes.image)
                .background(HearthColors.surface3)
                .border(
                    if (staged) 2.dp else 1.dp,
                    borderColor,
                    HearthShapes.image,
                ),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let {
                Image(it, tool.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } ?: HearthIcon(
                HearthIconName.Filter,
                null,
                Modifier.size(20.dp).alpha(shimmerAlpha),
                tint = HearthColors.textTertiary,
            )
        }
        Text(
            tool.title.removeSuffix("…"),
            style = HearthType.clipLabel,
            color = labelColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "Filter / Blur / Gaussian Blur…" files under Blur; otherwise the second part of the id. */
private fun filterGroup(tool: CraftTool): String {
    val parts = tool.path.split(" / ").map { it.trim() }.filter { it.isNotEmpty() }
    return parts.getOrNull(1)?.removeSuffix("…")
        ?: tool.id.split('.').getOrNull(1)?.replaceFirstChar(Char::uppercase) ?: "Other"
}
