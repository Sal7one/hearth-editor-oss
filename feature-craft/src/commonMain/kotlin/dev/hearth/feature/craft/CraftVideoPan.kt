package dev.hearth.feature.craft

/** Only a static explicit Motion position can be animated; other Motion fields remain untouched. */
fun craftVideoPanValid(context: CraftVideoGradeContext?, revision: String, clips: List<CraftClip>, time: Long): Boolean {
    val grade = context ?: return false
    val pan = grade.pan ?: return false
    val clip = clips.singleOrNull { it.selected } ?: return false
    val position = clip.positionSnapshot ?: return false
    return !position.animated && position.point == pan.position &&
        pan.position.x.isFinite() && pan.position.y.isFinite() &&
        pan.position.x in -999800.0..999800.0 && pan.position.y in -999800.0..999800.0 &&
        craftVideoRampTimingValid(grade, pan.source, revision, clips, time)
}
