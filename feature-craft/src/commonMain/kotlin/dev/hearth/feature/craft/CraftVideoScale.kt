package dev.hearth.feature.craft

import kotlinx.serialization.json.*

internal const val CRAFT_VIDEO_SCALE_COMMAND = "effects.setParam"
internal const val CRAFT_VIDEO_SCALE_MAX = 10000f

data class CraftVideoScaleSnapshot(val percent: Float, val animated: Boolean, val uniform: Boolean)

/** FilmCraft Motion scale is a percentage: 100 is neutral; its native hard range is 0..10000. */
fun craftVideoScaleSnapshot(effects: JsonArray?): CraftVideoScaleSnapshot? {
    val motion = effects?.mapNotNull { it as? JsonObject }
        ?.filter { (it["effect"] as? JsonPrimitive)?.contentOrNull == "motion" }
        ?.singleOrNull() ?: return null
    val enabled = motion["enabled"] as? JsonPrimitive ?: return null
    if (enabled.isString || enabled.booleanOrNull != true) return null
    val params = motion["params"] as? JsonObject ?: return null
    val scale = params["scale"] as? JsonObject ?: return null
    val nativeValue = scale["value"] as? JsonPrimitive ?: return null
    if (!nativeValue.isString) return null
    val debug = nativeValue.contentOrNull ?: return null
    val match = Regex("""^Float\((-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)\)$""").matchEntire(debug)
        ?: return null
    val percent = match.groupValues[1].toFloatOrNull()
        ?.takeIf { it.isFinite() && it in 0f..CRAFT_VIDEO_SCALE_MAX } ?: return null
    val keyframes = scale["keyframes"] as? JsonPrimitive ?: return null
    if (keyframes.isString) return null
    val count = keyframes.intOrNull?.takeIf { it >= 0 } ?: return null

    // With non-uniform scale this parameter affects height alone. Never imply that it scales
    // the whole image, and never silently toggle the native uniform-scale setting.
    val uniformParameter = params["uniform_scale"] as? JsonObject ?: return null
    val uniformValue = uniformParameter["value"] as? JsonPrimitive ?: return null
    if (!uniformValue.isString) return null
    val uniform = when (uniformValue.contentOrNull) {
        "Bool(true)" -> true
        "Bool(false)" -> false
        else -> return null
    }
    val uniformKeyframes = uniformParameter["keyframes"] as? JsonPrimitive ?: return null
    if (uniformKeyframes.isString || uniformKeyframes.intOrNull != 0) return null
    return CraftVideoScaleSnapshot(percent, count > 0, uniform)
}

internal fun craftVideoScaleParameters(clipId: String, percent: Float): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (!percent.isFinite() || percent !in 0f..CRAFT_VIDEO_SCALE_MAX) return null
    return buildJsonObject {
        put("clip", id)
        put("effect", "motion")
        put("param", "scale")
        put("value", percent)
    }.toString()
}

/** A different effect, target or keyframe draft must never be silently replaced. */
internal fun craftVideoScaleDraft(raw: String?, clipId: String): Float? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val value = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        ?: return null
    if (value.keys != setOf("clip", "effect", "param", "value")) return null
    val target = value["clip"] as? JsonPrimitive ?: return null
    val effect = value["effect"] as? JsonPrimitive ?: return null
    val parameter = value["param"] as? JsonPrimitive ?: return null
    val amount = value["value"] as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id || !effect.isString ||
        effect.contentOrNull != "motion" || !parameter.isString ||
        parameter.contentOrNull != "scale" || amount.isString) return null
    return amount.floatOrNull?.takeIf { it.isFinite() && it in 0f..CRAFT_VIDEO_SCALE_MAX }
}
