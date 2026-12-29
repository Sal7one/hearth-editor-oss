package dev.hearth.feature.craft

import kotlinx.serialization.json.*

data class CraftTransitionWipeDraft(val transition: Long, val angle: Double, val feather: Double)

/** Never replace an animated value or silently coerce an unfamiliar imported parameter. */
fun craftTransitionWipeCurrent(context: CraftTransitionRemovalContext?, id: Long): CraftTransitionWipeDraft? {
    val transition = context?.transitions?.singleOrNull { it.id == id } ?: return null
    if (transition.effect !in setOf("linear_wipe", "soft_wipe")) return null
    val counts = transition.native["hearthParamKeyframes"] as? JsonObject ?: return null
    if (listOf("angle", "feather").any { key -> (counts[key] as? JsonPrimitive)?.let { !it.isString && it.intOrNull == 0 } != true }) return null
    val params = transition.native["params"] as? JsonObject ?: return null
    fun value(key: String): Double? {
        val primitive = (params[key] as? JsonObject)?.get("Float") as? JsonPrimitive ?: return null
        return primitive.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    }
    val angle = value("angle")?.takeIf { it in -180.0..180.0 } ?: return null
    val feather = value("feather")?.takeIf { it in 0.0..500.0 } ?: return null
    return CraftTransitionWipeDraft(id, angle, feather)
}

fun craftTransitionWipeValid(context: CraftTransitionRemovalContext?, revision: String, clips: List<CraftClip>, time: Long, draft: CraftTransitionWipeDraft): Boolean {
    val original = craftTransitionWipeCurrent(context, draft.transition) ?: return false
    return draft.angle.isFinite() && draft.feather.isFinite() && draft.angle in -180.0..180.0 && draft.feather in 0.0..500.0 &&
        draft != original && craftTransitionRemoveValid(context, revision, clips, time, draft.transition)
}

fun craftTransitionWipeParams(draft: CraftTransitionWipeDraft): String? {
    if (draft.transition <= 0 || !draft.angle.isFinite() || !draft.feather.isFinite() ||
        draft.angle !in -180.0..180.0 || draft.feather !in 0.0..500.0) return null
    return buildJsonObject {
        put("transition", draft.transition)
        put("params", buildJsonObject { put("angle", draft.angle); put("feather", draft.feather) })
    }.toString()
}

fun craftTransitionWipeDraft(raw: String): CraftTransitionWipeDraft? {
    val root = parseCraftParameters(raw) ?: return null
    if (root.keys != setOf("transition", "params")) return null
    val id = (root["transition"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    val params = root["params"] as? JsonObject ?: return null
    if (params.keys != setOf("angle", "feather")) return null
    fun value(key: String) = (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    val draft = CraftTransitionWipeDraft(id, value("angle") ?: return null, value("feather") ?: return null)
    return draft.takeIf { craftTransitionWipeParams(it) != null }
}
