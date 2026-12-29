package dev.hearth.feature.craft

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.round

/** Only the static, inspected Motion properties that can participate in this gesture. */
internal data class VideoMotionGesture(val scale: Float?, val rotation: Float?) {
    // Compare the same two pointer IDs to their initial separation. Moving their midpoint
    // does not affect the anchor, and a snap never becomes the next event's reference.
    fun transform(start: Offset, current: Offset, fine: Boolean): VideoMotionGesture? {
        val initial = start.getDistance()
        val distance = current.getDistance()
        if (!initial.isFinite() || !distance.isFinite() || initial < 1f || distance < 1f) return null
        val ratio = distance / initial
        val sensitivity = if (fine) .25f else 1f
        val nextScale = scale?.let { base ->
            if (abs(ratio - 1f) < .025f) return@let base
            val raw = base * (1f + (ratio - 1f) * sensitivity)
            if (!fine && abs(raw - 100f) <= 2f) 100f
            else (round(raw * 10f) / 10f).coerceIn(.1f, CRAFT_VIDEO_SCALE_MAX)
        }
        val nextRotation = rotation?.let { base ->
            val cross = start.x * current.y - start.y * current.x
            val dot = start.x * current.x + start.y * current.y
            val angle = (atan2(cross, dot) * 180 / PI).toFloat()
            if (!angle.isFinite() || abs(angle) < 3f) return@let base
            val raw = base + angle * sensitivity
            val bounded = when {
                raw > 180f -> raw - 360f
                raw < -180f -> raw + 360f
                else -> raw
            }
            val snap = round(bounded / 45f) * 45f
            if (!fine && abs(bounded - snap) <= 2.5f) snap else round(bounded * 10f) / 10f
        }
        return VideoMotionGesture(nextScale, nextRotation)
    }

    fun changes(clip: CraftClip, next: VideoMotionGesture): List<CraftAction.SetVideoParameter> {
        val result = mutableListOf<CraftAction.SetVideoParameter>()
        if (scale != null && next.scale != null && next.scale != scale) {
            val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.SCALE)
            result += CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Scale(next.scale))
        }
        if (rotation != null && next.rotation != null && next.rotation != rotation) {
            val key = CraftVideoParameterKey(clip.id, CraftVideoProperty.ROTATION)
            result += CraftAction.SetVideoParameter(key, CraftVideoParameterValue.Rotation(next.rotation))
        }
        // Resetting the only draft starts a committed render. Stage new changes first.
        return result.sortedBy { it.value == craftVideoParameterBase(it.key, clip) }
    }
}

internal fun editableVideoMotion(state: CraftWorkspaceState, clip: CraftClip): VideoMotionGesture? {
    if (state.panel != CraftPanel.TIMELINE || state.previewBusy || (state.draftCount > 0 && !state.previewReady) ||
        craftEditableVideoPosition(state, clip.id) == null || state.clips.singleOrNull { it.selected } != clip) return null
    fun inspected(property: CraftVideoProperty): CraftVideoParameterValue? {
        val key = CraftVideoParameterKey(clip.id, property)
        val base = craftVideoParameterBase(key, clip) ?: return null
        return state.videoParameterDrafts[key] ?: base
    }
    // A collapsed clip needs an explicit numeric scale first.
    val scale = (inspected(CraftVideoProperty.SCALE) as? CraftVideoParameterValue.Scale)?.percent?.takeIf { it > 0f }
    val rotation = (inspected(CraftVideoProperty.ROTATION) as? CraftVideoParameterValue.Rotation)?.degrees
    return if (scale == null && rotation == null) null else VideoMotionGesture(scale, rotation)
}
