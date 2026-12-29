package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A saved half-open source range for one V1 video clip; later V1 clips ripple. */
@Serializable
@SerialName("video.clip.trim")
data class TrimSequenceClip(
    val clipId: String,
    val inUs: Long,
    val outUs: Long,
    val sourceDurationUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withSequenceClipTrim(clipId, inUs, outUs, sourceDurationUs)
}

/** A saved hold for a V1 still. Source pixels are unchanged; later V1 clips ripple. */
@Serializable
@SerialName("video.still.duration")
data class SetStillDuration(val clipId: String, val durationUs: Long) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withStillDuration(clipId, durationUs)
}

fun EditorProject.withSequenceClipTrim(
    clipId: String,
    inUs: Long,
    outUs: Long,
    sourceDurationUs: Long,
): EditorProject {
    val plan = timelineSequencePlan()
    val clip = plan.clips.firstOrNull { it.clipId == clipId }
    require(clip != null && clip.kind == SequenceClipKind.VIDEO) { "Select a saved video clip" }
    require(sourceDurationUs > 0 && inUs >= 0 && outUs > inUs && outUs <= sourceDurationUs) {
        "The clip range must be inside the source duration"
    }
    return withSequenceClipRange(clipId, inUs, outUs)
}

fun EditorProject.withStillDuration(clipId: String, durationUs: Long): EditorProject {
    val plan = timelineSequencePlan()
    val clip = plan.clips.firstOrNull { it.clipId == clipId }
    require(clip != null && clip.kind == SequenceClipKind.STILL) { "Select a saved photo clip" }
    require(durationUs in TimelineSequence.MIN_STILL_US..TimelineSequence.MAX_STILL_US) {
        "A still must last 0.1 to 60 seconds"
    }
    return withSequenceClipRange(clipId, 0L, durationUs)
}

private fun EditorProject.withSequenceClipRange(
    clipId: String,
    inUs: Long,
    outUs: Long,
): EditorProject {
    val track = tracks.single { it.kind == TrackKind.VIDEO }
    require(!track.locked) { "Track is locked" }
    var start = 0L
    val clips =
        track.clips.map { clip ->
            val ranged = if (clip.id == clipId) clip.copy(inUs = inUs, outUs = outUs) else clip
            require(ranged.durationUs <= TimelineSequence.MAX_DURATION_US - start) {
                "The timeline is longer than 600 seconds"
            }
            ranged.copy(startUs = start).also { start += ranged.durationUs }
        }
    return copy(tracks = tracks.map { if (it.id == track.id) it.copy(clips = clips) else it })
        .also(DocumentSchema::requireRules)
        .also { it.timelineSequencePlan() }
}
