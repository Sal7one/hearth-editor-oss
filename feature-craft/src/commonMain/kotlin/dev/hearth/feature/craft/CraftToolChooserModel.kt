package dev.hearth.feature.craft

private val hiddenToolPrefixes = listOf(
    "image.analysis.",
    "view.",
    "window.",
    "guides.",
    "grid.",
    "slice.",
    "slices.",
    "note.",
    "notes.",
    "prefs.",
    "preferences.",
    "actions.",
    "batch.",
    "script.",
    "scripts.",
    "print.",
    "file.",
    "clipboard.",
    "edit.copy",
    "edit.cut",
    "edit.paste",
    "tools.set",
    "tools.eyedropper",
    "tools.hand",
    "tools.zoom",
    "palette.",
    "swatches.",
    "workspace.",
    "history.",
    "document.",
    "debug.",
    "ui.",
    "panel.",
    "menu.",
    "color.set",
    "color.swap",
    "color.reset",
    "brush.presets.",
    "brush.mixer.",
    "gradient.presets.",
    "pattern.presets.",
    "style.presets.",
    "channel.",
    "channels.",
    "variables.",
    "dataSets.",
    "generator.",
    "timeline.markers.",
)

private val hiddenToolExact = setOf(
    "brush.get",
    "filter.lastFilter",
    "edit.transform.warpGrid",
    "edit.transform.splitWarpCrosswise",
    "edit.transform.splitWarpHorizontally",
    "edit.transform.splitWarpVertically",
    "edit.transform.removeWarpSplit",
    "layer.layerStyle.replace",
    "layer.layerStyle.makeDefault",
    "layer.layerStyle.defaultFor",
    "layer.layerStyle.copyLayerStyle",
    "layer.layerStyle.pasteLayerStyle",
    "path.style.copyFill",
    "path.style.copyStroke",
    "path.style.pasteFill",
    "path.style.pasteStroke",
)

private val hiddenToolSuffixes = listOf(
    ".info",
    ".list",
    ".get",
    ".defaultFor",
    ".makeDefault",
    ".exists",
    ".status",
    ".inspect",
    ".query",
)

/**
 * Filters out desktop-only, query-only, clipboard, ruler/analysis, and raw-JSON utility commands
 * that do not visually edit or render on mobile so tool pickers stay focused on real tools.
 */
internal fun craftIsUsefulMobileTool(tool: CraftTool): Boolean {
    val id = tool.id
    if (id.startsWith("channel.load.slot") || id.startsWith("channel.target.slot") ||
        id == "channel.toggleColors" || id == "view.showActiveLayerOnly") return true
    if (id in hiddenToolExact) return false
    if (hiddenToolPrefixes.any { id.startsWith(it) }) return false
    if (hiddenToolSuffixes.any { id.endsWith(it) }) return false
    return true
}

/** Pinned edits remain visible when a registry contains more tools than fit in the compact rail. */
internal fun craftCuratedTools(
    tools: List<CraftTool>,
    selectedId: String?,
    stagedIds: Set<String>,
    limit: Int = 9,
): List<CraftTool> {
    if (limit <= 0) return emptyList()
    val useful = tools.filter { craftIsUsefulMobileTool(it) || it.id == selectedId || it.id in stagedIds }
    val selected = useful.firstOrNull { it.id == selectedId }
    return (listOfNotNull(selected) + useful.filter { it.id in stagedIds } +
            useful.filter { it.enabled } + useful)
        .distinctBy { it.id }
        .take(limit)
}

internal fun craftToolGroup(tool: CraftTool): String =
    tool.path.substringAfter(" / ", tool.category).substringBefore(" / ")

/** Filter the actual native registry; staging is only an indication of uncommitted preview work. */
internal fun craftPickerTools(
    tools: List<CraftTool>,
    group: String?,
    query: String,
    stagedIds: Set<String>,
    editedOnly: Boolean,
    includeDesktopUtility: Boolean = false,
): List<CraftTool> {
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return tools.filter { tool ->
        (includeDesktopUtility || craftIsUsefulMobileTool(tool) || tool.id in stagedIds) &&
            (group == null || craftToolGroup(tool) == group) &&
            (!editedOnly || tool.id in stagedIds) &&
            terms.all { term ->
                tool.title.contains(term, true) || tool.id.contains(term, true) || tool.path.contains(term, true)
            }
    }
}
