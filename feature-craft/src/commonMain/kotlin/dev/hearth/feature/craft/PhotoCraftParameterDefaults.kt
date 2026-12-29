package dev.hearth.feature.craft

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Presentation hints only for source-verified defaults missing from PhotoCraft's command
 * description. The native engine still owns the default and the operation. Source: pinned
 * photocraft engine filters.rs and filters_ext.rs.
 */
internal fun photoCraftParameterDefault(command: String, key: String): JsonElement? =
    when (command to key) {
        "filter.blur.radialBlur" to "method" -> JsonPrimitive("spin")
        "filter.blur.smartBlur" to "quality" -> JsonPrimitive("high")
        "filter.blur.smartBlur" to "mode" -> JsonPrimitive("normal")
        "filter.blur.lensBlur" to "shape" -> JsonPrimitive("hexagon")
        "filter.blur.lensBlur" to "depthMap" -> JsonPrimitive("none")
        "filter.blur.lensBlur" to "distribution" -> JsonPrimitive("uniform")
        else -> null
    }
