package dev.hearth.feature.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import dev.hearth.core.ui.*

private data class PhotoTool(val name: String, val icon: HearthIconName)

private val tools =
    listOf(
        PhotoTool("Crop", HearthIconName.Crop),
        PhotoTool("Adjust", HearthIconName.Adjust),
        PhotoTool("Resize", HearthIconName.Resize),
        PhotoTool("Layers", HearthIconName.Layers),
        PhotoTool("Compare", HearthIconName.Compare),
    )

/** Kept above long forms so discovery stays reachable without scrolling past the inspector. */
@Composable
internal fun PhotoToolsTrigger(
    state: PhotoState,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    HearthButton(
        state.text("Browse & search tools", "تصفح الأدوات وابحث", "浏览与搜索工具"),
        onClick,
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .focusRequester(focusRequester)
            .hearthTag("photo.tools.open"),
        icon = HearthIconName.Search,
        variant = HearthButtonVariant.Quiet,
        compact = true,
        enabled = enabled,
    )
}

@Composable
internal fun PhotoToolRail(
    state: PhotoState,
    selected: String,
    compactPane: Boolean = false,
    resizeDraftDirty: Boolean = false,
    adjustmentDraftDirty: Boolean = false,
    onSelect: (String) -> Unit,
) {
    fun label(tool: PhotoTool): String =
        when (tool.name) {
            "Crop" -> state.text("Crop", "قص", "裁剪")
            "Adjust" -> state.text("Adjust", "ضبط", "调整")
            "Resize" -> state.text("Resize", "الحجم", "尺寸")
            "Compare" -> state.text("Compare", "مقارنة", "对比")
            else -> state.text("Layers", "الطبقات", "图层")
        }
    if (compactPane) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            tools.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    pair.forEach { tool ->
                        HearthToolItem(
                            tool.icon,
                            label(tool),
                            { onSelect(tool.name) },
                            Modifier.weight(1f),
                            selected = selected == tool.name,
                            enabled =
                                !state.busy &&
                                    (!resizeDraftDirty || tool.name == "Resize") &&
                                    (!adjustmentDraftDirty || tool.name == "Adjust"),
                        )
                    }
                }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            tools.forEach { tool ->
                HearthToolItem(
                    tool.icon,
                    label(tool),
                    { onSelect(tool.name) },
                    Modifier.widthIn(min = 80.dp),
                    selected = selected == tool.name,
                    enabled =
                        !state.busy &&
                            (!resizeDraftDirty || tool.name == "Resize") &&
                            (!adjustmentDraftDirty || tool.name == "Adjust"),
                )
            }
        }
    }
}
