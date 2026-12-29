package dev.hearth.feature.craft

import kotlinx.serialization.json.*

/** Only directional types whose native renderer implements meaningful reversal are exposed. */
private val reversibleTransitions = setOf(
    "linear_wipe", "soft_wipe", "clock_wipe", "radial_wipe",
    "iris_round", "iris_box", "iris_diamond", "push", "slide",
)

fun craftTransitionReverseCurrent(context: CraftTransitionRemovalContext?, id: Long): Boolean? {
    val transition = context?.transitions?.singleOrNull { it.id == id } ?: return null
    if (transition.effect !in reversibleTransitions) return null
    return (transition.native["reverse"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}

fun craftTransitionReverseValid(context: CraftTransitionRemovalContext?, revision: String, clips: List<CraftClip>, time: Long, id: Long, reverse: Boolean): Boolean =
    craftTransitionRemoveValid(context, revision, clips, time, id) &&
        craftTransitionReverseCurrent(context, id)?.let { it != reverse } == true

fun craftTransitionReverseParams(id: Long, reverse: Boolean): String? {
    if (id <= 0) return null
    return buildJsonObject { put("transition", id); put("reverse", reverse) }.toString()
}

fun craftTransitionReverseDraft(raw: String): Pair<Long, Boolean>? {
    val params = parseCraftParameters(raw) ?: return null
    if (params.keys != setOf("transition", "reverse")) return null
    val id = (params["transition"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 } ?: return null
    val reverse = (params["reverse"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
    return id to reverse
}
