package dev.hearth.feature.craft

import kotlinx.serialization.json.*

internal const val CRAFT_VIDEO_OPACITY_COMMAND = "effects.setParam"

data class CraftVideoOpacitySnapshot(val value: Float, val animated: Boolean)

/** Parse only the precise native inspection format we understand; unknown states stay disabled. */
fun craftVideoOpacitySnapshot(effects: JsonArray?): CraftVideoOpacitySnapshot? {
    val opacity = effects?.mapNotNull { it as? JsonObject }
        ?.filter { (it["effect"] as? JsonPrimitive)?.contentOrNull == "opacity" }
        ?.singleOrNull() ?: return null
    val enabled = opacity["enabled"] as? JsonPrimitive ?: return null
    if (enabled.isString || enabled.booleanOrNull != true) return null
    val params = opacity["params"] as? JsonObject ?: return null
    val parameter = params["opacity"] as? JsonObject ?: return null
    val nativeValue = parameter["value"] as? JsonPrimitive ?: return null
    if (!nativeValue.isString) return null
    val debug = nativeValue.contentOrNull ?: return null
    val match = Regex("""^Float\((-?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)\)$""").matchEntire(debug)
        ?: return null
    val value = match.groupValues[1].toFloatOrNull()?.takeIf { it.isFinite() && it in 0f..100f }
        ?: return null
    val keyframesValue = parameter["keyframes"] as? JsonPrimitive ?: return null
    if (keyframesValue.isString) return null
    val keyframes = keyframesValue.intOrNull?.takeIf { it >= 0 } ?: return null
    return CraftVideoOpacitySnapshot(value, keyframes > 0)
}

/** FilmCraft stores intrinsic opacity as a percentage, not a 0..1 factor. */
internal fun craftVideoOpacityParameters(clipId: String, opacity: Float): String? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    if (!opacity.isFinite() || opacity !in 0f..100f) return null
    return buildJsonObject {
        put("clip", id)
        put("effect", "opacity")
        put("param", "opacity")
        put("value", opacity)
    }.toString()
}

/** Identify our own replaceable draft without overwriting another effect or keyframe draft. */
internal fun craftVideoOpacityDraft(raw: String?, clipId: String): Float? {
    val id = clipId.toLongOrNull()?.takeIf { it > 0 } ?: return null
    val value = raw?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        ?: return null
    if (value.keys != setOf("clip", "effect", "param", "value")) return null
    val target = value["clip"] as? JsonPrimitive ?: return null
    val effect = value["effect"] as? JsonPrimitive ?: return null
    val param = value["param"] as? JsonPrimitive ?: return null
    val amount = value["value"] as? JsonPrimitive ?: return null
    if (target.isString || target.longOrNull != id || !effect.isString ||
        effect.contentOrNull != "opacity" || !param.isString ||
        param.contentOrNull != "opacity" || amount.isString) return null
    return amount.floatOrNull?.takeIf { it.isFinite() && it in 0f..100f }
}

fun craftVideoClipContains(start: Long, duration: Long, time: Long): Boolean {
    if (duration <= 0 || time < start) return false
    val end = if (start > Long.MAX_VALUE - duration) Long.MAX_VALUE else start + duration
    return time < end
}
