package dev.hearth.feature.craft

/** Whole-clip linear video-opacity ramp; no audio or media mutation. */
fun craftVideoFadeValid(context: CraftVideoGradeContext?, revision: String, clips: List<CraftClip>, time: Long): Boolean {
    val grade = context ?: return false
    val fade = grade.fade ?: return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    val opacity = clip.opacitySnapshot ?: return false
    return !opacity.animated && opacity.value == fade.opacity && fade.opacity.isFinite() && fade.opacity > 0f && fade.opacity <= 100f &&
        craftVideoRampTimingValid(grade, fade.source, revision, clips, time)
}

/** Preserve the same bounded Movie-source and exact frame rules for all ramp types. */
fun craftVideoRampTimingValid(grade: CraftVideoGradeContext, source: CraftVideoSlipContext, revision: String, clips: List<CraftClip>, time: Long): Boolean {
    val trim = source.trim
    val clip = clips.singleOrNull { it.selected } ?: return false
    val frame = trim.ticksPerFrame
    val limit = Long.MAX_VALUE / 4 // FilmCraft Tick::MAX.
    if (revision != grade.revision || trim.revision != revision || trim.clipId != grade.clipId ||
        clip.id != trim.clipId || clip.track != trim.track || clip.start != trim.start || clip.duration != trim.duration ||
        grade.track != trim.track || grade.start != trim.start || grade.duration != trim.duration ||
        clip.enabled != true || clip.trackEnabled != true || clip.trackLocked != false || clip.speed != 1.0 || clip.reverse != false ||
        trim.start < 0 || trim.duration <= 0 || trim.duration > (1L shl 53) || frame <= 0 ||
        trim.start > limit - trim.duration || trim.start % frame != 0L || trim.duration % frame != 0L || trim.duration / frame < 3 ||
        source.sourceIn < 0 || source.sourceIn > limit - trim.duration || source.sourceDuration < source.sourceIn + trim.duration) return false
    val lastFrame = trim.start + trim.duration - frame
    return time % frame == 0L && time > trim.start && time < lastFrame
}

data class CraftVideoFadeTiming(val first: Long, val last: Long)

/** Zero intervals means the entire clip. Other lengths count sequence-frame intervals. */
fun craftVideoFadeTiming(
    context: CraftVideoGradeContext?, revision: String, clips: List<CraftClip>, time: Long,
    fade: CraftVideoFade, intervals: Int,
): CraftVideoFadeTiming? {
    if (fade == CraftVideoFade.NONE || intervals !in 0..300 || !craftVideoFadeValid(context, revision, clips, time)) return null
    val trim = context?.fade?.source?.trim ?: return null
    val fullSpan = trim.duration - trim.ticksPerFrame
    val span = if (intervals == 0) fullSpan else {
        if (trim.ticksPerFrame > fullSpan / intervals) return null
        trim.ticksPerFrame * intervals
    }
    val clipLast = trim.start + fullSpan
    val first = if (fade == CraftVideoFade.IN) trim.start else clipLast - span
    val last = if (fade == CraftVideoFade.IN) trim.start + span else clipLast
    // The before/after preview must be inside the portion that differs from saved opacity.
    if (fade == CraftVideoFade.IN && (time < first || time >= last) ||
        fade == CraftVideoFade.OUT && (time <= first || time > last)) return null
    return CraftVideoFadeTiming(first, last)
}
