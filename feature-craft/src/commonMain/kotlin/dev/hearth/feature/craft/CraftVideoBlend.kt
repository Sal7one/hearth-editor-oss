package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** Indices are FilmCraft's BLEND_MODES order; omit stochastic Dissolve. */
enum class CraftVideoBlendMode(val nativeIndex: Int) {
    NORMAL(0), MULTIPLY(3), SCREEN(8), OVERLAY(12), DIFFERENCE(19),
}

/** Existing intrinsic effect must be enabled, unique, and expose a known static choice. */
fun craftVideoBlendSnapshot(effects: JsonArray?): Int? {
    val opacity = effects?.mapNotNull { it as? JsonObject }?.filter {
        (it["effect"] as? JsonPrimitive)?.takeIf { value -> value.isString }?.content == "opacity"
    }?.singleOrNull() ?: return null
    if ((opacity["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull != true) return null
    val parameter = ((opacity["params"] as? JsonObject)?.get("blend") as? JsonObject) ?: return null
    if ((parameter["keyframes"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull != 0) return null
    val raw = (parameter["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return Regex("""^Choice\((\d+)\)$""").matchEntire(raw)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..26 }
}
