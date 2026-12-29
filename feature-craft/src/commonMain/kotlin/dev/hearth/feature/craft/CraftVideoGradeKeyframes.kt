package dev.hearth.feature.craft

/**
 * The frame is zero-based within the clip. Zoom is a change in percentage points, and
 * x / y are pixel offsets, rotation is an offset in degrees, and opacity is a
 * percentage of the saved opacity. FilmCraft
 * interpolates the values between keys and renders the resulting Motion and Opacity.
 */
data class CraftVideoGradeKeyframe(
    val frame: Long,
    val zoom: Int = 0,
    val x: Int = 0,
    val y: Int = 0,
    val opacity: Int = 100,
    val rotation: Int = 0,
)

internal const val MAX_GRADE_KEYFRAMES = 6

internal val CraftVideoGradeContext.keyframeSource: CraftVideoSlipContext?
    get() = zoom?.source ?: pan?.source ?: fade?.source ?: rotation?.source

/** The offsets keep each resultant angle within the same range as Transform. */
internal fun CraftVideoGradeContext.rotationOffsets(
    revision: String, clips: List<CraftClip>, time: Long,
): IntRange? {
    val saved = rotation ?: return null
    val current = clips.singleOrNull { it.selected }?.rotationSnapshot ?: return null
    if (current.animated || current.degrees != saved.degrees || saved.degrees !in -180f..180f ||
        saved.source != keyframeSource || !craftVideoRampTimingValid(this, saved.source, revision, clips, time)) return null
    return (-180.0 - saved.degrees).toInt().coerceAtLeast(-180)..(180.0 - saved.degrees).toInt().coerceAtMost(180)
}

/** Called for both preview and Apply. Keep unrelated, already animated channels untouched. */
internal fun CraftVideoGradeDraft.validKeys(
    context: CraftVideoGradeContext, revision: String, clips: List<CraftClip>, time: Long,
): Boolean {
    if (keyframes.isEmpty()) return reviewKey == -1
    if (keyframes.size !in 2..MAX_GRADE_KEYFRAMES || reviewKey !in -1..keyframes.lastIndex ||
        zoom != CraftVideoZoom.NONE || zoomAmount != 0 || panX != 0 || panY != 0) return false
    val source = context.keyframeSource ?: return false
    if (!craftVideoRampTimingValid(context, source, revision, clips, time)) return false
    val lastFrame = source.trim.duration / source.trim.ticksPerFrame - 1
    if (keyframes.first().frame != 0L || keyframes.last().frame != lastFrame ||
        keyframes.zipWithNext().any { (a, b) -> a.frame >= b.frame } ||
        keyframes.any { it.zoom !in -50..50 || it.x !in -200..200 || it.y !in -200..200 || it.opacity !in 0..100 }) return false
    if (keyframes.any { it.zoom != 0 } &&
        (context.zoom?.source != source || !craftVideoZoomValid(context, revision, clips, time))) return false
    if (keyframes.any { it.x != 0 || it.y != 0 } &&
        (context.pan?.source != source || !craftVideoPanValid(context, revision, clips, time))) return false
    if (keyframes.any { it.rotation != 0 }) {
        val bounds = context.rotationOffsets(revision, clips, time) ?: return false
        if (keyframes.any { it.rotation !in bounds }) return false
    }
    if (keyframes.any { it.opacity != 100 } &&
        (fade != CraftVideoFade.NONE || context.fade?.source != source || !craftVideoFadeValid(context, revision, clips, time))) return false
    return true
}

/** The preview can inspect a key without changing the saved playhead or command set. */
fun CraftVideoGradeDraft.keyframeReviewTime(context: CraftVideoGradeContext): Long? {
    val key = keyframes.getOrNull(reviewKey) ?: return null
    val trim = context.keyframeSource?.trim ?: return null
    if (clipId != context.clipId || trim.clipId != clipId || trim.motionReviewTick() == null ||
        key.frame !in 0 until (trim.duration / trim.ticksPerFrame)) return null
    return trim.start + key.frame * trim.ticksPerFrame
}

/** Start manual edits from the current camera preset, retaining the rest of the grade. */
internal fun CraftVideoGradeDraft.withEditableKeys(last: Long): CraftVideoGradeDraft {
    if (keyframes.isNotEmpty()) return this
    val delta = when (zoom) {
        CraftVideoZoom.NONE -> 0
        CraftVideoZoom.IN -> zoomAmount
        CraftVideoZoom.OUT -> -zoomAmount
    }
    return copy(
        zoom = CraftVideoZoom.NONE, zoomAmount = 0, panX = 0, panY = 0,
        keyframes = listOf(CraftVideoGradeKeyframe(0), CraftVideoGradeKeyframe(last, delta, panX, panY)),
    )
}

/** Duplicate the selected pose into a gap. A free playhead frame takes priority. */
internal fun CraftVideoGradeDraft.insertKey(playhead: Long): CraftVideoGradeDraft? {
    if (keyframes.size !in 2 until MAX_GRADE_KEYFRAMES) return null
    val selected = reviewKey.takeIf { it in keyframes.indices } ?: keyframes.lastIndex
    val gaps = (0 until keyframes.lastIndex).filter { keyframes[it + 1].frame - keyframes[it].frame > 1 }
    val gap = gaps.firstOrNull { playhead > keyframes[it].frame && playhead < keyframes[it + 1].frame }
        ?: gaps.firstOrNull { it == selected } ?: gaps.lastOrNull { it == selected - 1 }
        ?: gaps.maxByOrNull { keyframes[it + 1].frame - keyframes[it].frame } ?: return null
    val left = keyframes[gap].frame
    val right = keyframes[gap + 1].frame
    val frame = if (playhead > left && playhead < right) playhead else left + (right - left) / 2
    val next = keyframes.toMutableList()
    next.add(gap + 1, keyframes[selected].copy(frame = frame))
    return copy(keyframes = next.toList(), reviewKey = gap + 1)
}

internal fun CraftVideoGradeDraft.removeKey(): CraftVideoGradeDraft? {
    if (reviewKey !in 1 until keyframes.lastIndex) return null
    return copy(keyframes = keyframes.filterIndexed { index, _ -> index != reviewKey }, reviewKey = reviewKey - 1)
}
