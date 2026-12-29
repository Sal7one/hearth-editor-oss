package dev.hearth.feature.craft

/** Only static uniform Motion scale can be animated by this preset; other properties stay intact. */
fun craftVideoZoomValid(context: CraftVideoGradeContext?, revision: String, clips: List<CraftClip>, time: Long): Boolean {
    val grade = context ?: return false
    val zoom = grade.zoom ?: return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    val scale = clip.scaleSnapshot ?: return false
    return !scale.animated && scale.uniform && scale.percent == zoom.scale.toFloat() &&
        zoom.scale.isFinite() && zoom.scale in 51.0..9950.0 &&
        craftVideoRampTimingValid(grade, zoom.source, revision, clips, time)
}
