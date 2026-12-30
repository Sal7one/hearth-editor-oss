package dev.hearth.feature.craft

/** Flattened inspector order, including inherited visibility. Hidden artwork requires explicit opt-in. */
fun selectExportableLayers(layers: List<CraftLayer>, visibleOnly: Boolean): List<CraftLayer> {
    val result = mutableListOf<CraftLayer>()
    var hiddenGroupDepth: Int? = null
    for (layer in layers) {
        val hidden = hiddenGroupDepth
        if (hidden != null && layer.depth > hidden) continue
        hiddenGroupDepth = null
        if (layer.type.equals("Group", ignoreCase = true)) {
            if (visibleOnly && !layer.visible) hiddenGroupDepth = layer.depth
            continue
        }
        if (visibleOnly && !layer.visible) continue
        // Both live adjustments and filters depend on the backdrop and have no standalone pixels.
        if (layer.type.equals("Adjustment", true) || layer.type.equals("Filter", true) || layer.id.toULongOrNull() == null) continue
        result += layer
    }
    return result
}
