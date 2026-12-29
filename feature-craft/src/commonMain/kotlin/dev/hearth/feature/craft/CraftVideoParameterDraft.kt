package dev.hearth.feature.craft

import kotlinx.serialization.json.JsonObject

/** One native parameter on one video clip, independent of the shared command ID. */
enum class CraftVideoProperty { OPACITY, ROTATION, SCALE, POSITION }

data class CraftVideoParameterKey(val clipId: String, val property: CraftVideoProperty)

/** Controls and the view model must agree on a single explicit selected target. */
fun craftVideoParameterSingleSelection(clips: List<CraftClip>, clipId: String): Boolean =
    clips.singleOrNull { it.selected }?.id == clipId

sealed interface CraftVideoParameterValue {
    data class Opacity(val percent: Float) : CraftVideoParameterValue
    data class Rotation(val degrees: Float) : CraftVideoParameterValue
    data class Scale(val percent: Float) : CraftVideoParameterValue
    data class Position(val point: CraftVideoPosition) : CraftVideoParameterValue
}

/** Native parameters only; the command ID for every result is `effects.setParam`. */
fun craftVideoParameterParams(
    key: CraftVideoParameterKey,
    value: CraftVideoParameterValue,
): JsonObject? {
    val raw = when (key.property) {
        CraftVideoProperty.OPACITY -> (value as? CraftVideoParameterValue.Opacity)
            ?.let { craftVideoOpacityParameters(key.clipId, it.percent) }
        CraftVideoProperty.ROTATION -> (value as? CraftVideoParameterValue.Rotation)
            ?.let { craftVideoRotationParameters(key.clipId, it.degrees) }
        CraftVideoProperty.SCALE -> (value as? CraftVideoParameterValue.Scale)
            ?.let { craftVideoScaleParameters(key.clipId, it.percent) }
        CraftVideoProperty.POSITION -> (value as? CraftVideoParameterValue.Position)
            ?.let { craftVideoPositionParameters(key.clipId, it.point) }
    } ?: return null
    return parseCraftParameters(raw)
}

/** Return a validated committed value only for the selected, visible, unlocked native clip. */
fun craftVideoParameterBase(
    key: CraftVideoParameterKey,
    clip: CraftClip,
): CraftVideoParameterValue? {
    if (key.clipId != clip.id || !clip.selected || !clip.track.startsWith("V") ||
        clip.enabled != true || clip.trackLocked != false || clip.trackEnabled != true) return null
    val base = when (key.property) {
        CraftVideoProperty.OPACITY -> clip.opacitySnapshot?.takeIf { !it.animated }
            ?.let { CraftVideoParameterValue.Opacity(it.value) }
        CraftVideoProperty.ROTATION -> clip.rotationSnapshot?.takeIf { !it.animated }
            ?.let { CraftVideoParameterValue.Rotation(it.degrees) }
        CraftVideoProperty.SCALE -> clip.scaleSnapshot?.takeIf { !it.animated && it.uniform }
            ?.let { CraftVideoParameterValue.Scale(it.percent) }
        CraftVideoProperty.POSITION -> clip.positionSnapshot?.takeIf { !it.animated }
            ?.let { CraftVideoParameterValue.Position(it.point) }
    } ?: return null
    return base.takeIf { craftVideoParameterParams(key, it) != null }
}

/** First slice permits only these validated parameters for the same clip. */
fun craftVideoParameterDraftsCompatible(
    clipId: String,
    draftCount: Int,
    drafts: Map<CraftVideoParameterKey, CraftVideoParameterValue>,
): Boolean =
    clipId.toLongOrNull()?.let { it > 0 } == true && draftCount == drafts.size &&
        drafts.all { (key, value) -> key.clipId == clipId && craftVideoParameterParams(key, value) != null }

/** Replacing one value preserves insertion order and does not disturb peer parameters. */
fun craftVideoParameterPut(
    drafts: Map<CraftVideoParameterKey, CraftVideoParameterValue>,
    key: CraftVideoParameterKey,
    value: CraftVideoParameterValue,
): Map<CraftVideoParameterKey, CraftVideoParameterValue>? {
    if (craftVideoParameterParams(key, value) == null ||
        !craftVideoParameterDraftsCompatible(key.clipId, drafts.size, drafts)) return null
    return LinkedHashMap(drafts).apply { put(key, value) }
}

/** Remove exactly one property while retaining the remaining order. */
fun craftVideoParameterRemove(
    drafts: Map<CraftVideoParameterKey, CraftVideoParameterValue>,
    key: CraftVideoParameterKey,
): Map<CraftVideoParameterKey, CraftVideoParameterValue> =
    LinkedHashMap(drafts).apply { remove(key) }
