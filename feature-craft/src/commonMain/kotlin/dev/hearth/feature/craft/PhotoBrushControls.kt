package dev.hearth.feature.craft

import kotlin.math.roundToInt
import kotlinx.serialization.json.*

/** Resolve the shared paint.stroke command from the actual settings when Draw reopens. */
internal fun photoStrokePresetId(requested: String, params: JsonObject?): String {
    if (params == null) return requested
    val erase = params["erase"] == JsonPrimitive(true) || params["mode"] == JsonPrimitive("clear")
    return when {
        erase -> "eraser"
        requested == "eraser" -> "round"
        else -> requested
    }
}

internal fun photoLiquifyControl(mode: String, requested: String): String = when (requested) {
    "size", "density", "strength" -> requested
    "rate" -> if (mode in setOf("bloat", "pucker", "twirlCw", "twirlCcw")) requested else "size"
    else -> "size"
}

/** Require a real pixel on this canvas. A stale point after a resize needs to be picked again. */
internal fun photoRetouchSource(params: JsonObject?, width: Int, height: Int): Pair<Float, Float>? {
    val src = params?.get("source") as? JsonArray ?: return null
    if (src.size != 2 || "offset" in params) return null
    fun coordinate(value: JsonElement, length: Int) = (value as? JsonPrimitive)?.takeUnless { it.isString }
        ?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 && it < length }?.toFloat()
    return (coordinate(src[0], width) ?: return null) to (coordinate(src[1], height) ?: return null)
}

/** Resolve each dimension independently so a tap on the last half-pixel stays in bounds. */
internal fun photoPickRetouchSource(params: JsonObject, x: Float, y: Float, width: Int, height: Int): JsonObject? {
    if (!x.isFinite() || !y.isFinite() || x < 0 || y < 0 || x >= width || y >= height) return null
    return buildJsonObject {
        params.forEach { (name, value) -> if (name != "offset" && name != "source") put(name, value) }
        putJsonArray("source") {
            add(x.roundToInt().coerceAtMost(width - 1))
            add(y.roundToInt().coerceAtMost(height - 1))
        }
    }
}
