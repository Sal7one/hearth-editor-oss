package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One exact source-time cut of the currently supported single video clip. The old clip keeps its
 * ID; [rightClipId] is chosen before journaling so replay cannot invent a different identity.
 */
@Serializable
@SerialName("video.split")
data class SplitVideoClip(
    val trackId: String,
    val leftClipId: String,
    val rightClipId: String,
    val splitSourceUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.splitVideoClip(trackId, leftClipId, rightClipId, splitSourceUs)
}

/**
 * Inverse of exactly one [SplitVideoClip]; rejects a changed pair instead of merging other work.
 */
@Serializable
@SerialName("video.undoSplit")
data class UndoVideoSplit(
    val trackId: String,
    val originalClip: TimelineClip,
    val rightClipId: String,
    val splitSourceUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.undoVideoSplit(trackId, originalClip, rightClipId, splitSourceUs)
}

/**
 * The document operation does not render media. Any video clip on the V1 sequence can be cut at a
 * source time strictly inside it; the pair stays back to back, so no other clip or the A1 clip
 * moves on the timeline.
 */
fun EditorProject.splitVideoClip(
    trackId: String,
    leftClipId: String,
    rightClipId: String,
    splitSourceUs: Long,
): EditorProject {
    DocumentSchema.requireRules(this)
    val plan = timelineSequencePlan()
    val track = tracks.single { it.kind == TrackKind.VIDEO }
    require(!track.locked) { "Track is locked" }
    val index = track.clips.indexOfFirst { it.id == leftClipId }
    require(track.id == trackId && index >= 0) { "Selected clip changed" }
    require(plan.clips[index].kind == SequenceClipKind.VIDEO) { "Only a video clip can be split" }
    val clip = track.clips[index]
    require(DocumentSchema.isValidId(rightClipId)) { "Invalid right clip ID" }
    require(
        rightClipId != leftClipId && tracks.none { row -> row.clips.any { it.id == rightClipId } }
    ) {
        "Right clip ID already exists"
    }
    require(splitSourceUs > clip.inUs && splitSourceUs < clip.outUs) {
        "Split must be inside the selected source range"
    }
    val leftDuration = splitSourceUs - clip.inUs
    require(clip.startUs <= Long.MAX_VALUE - leftDuration) { "Split overflows the timeline" }
    val left = clip.copy(outUs = splitSourceUs)
    val right =
        clip.copy(id = rightClipId, startUs = clip.startUs + leftDuration, inUs = splitSourceUs)
    val clips =
        track.clips.toMutableList().apply {
            set(index, left)
            add(index + 1, right)
        }
    return copy(tracks = tracks.map { if (it === track) track.copy(clips = clips) else it })
        .also(DocumentSchema::requireRules)
        .also { it.timelineSequencePlan() }
}

/** Undo only the exact adjacent split pair. Later edits must be undone first. */
fun EditorProject.undoVideoSplit(
    trackId: String,
    originalClip: TimelineClip,
    rightClipId: String,
    splitSourceUs: Long,
): EditorProject {
    DocumentSchema.requireRules(this)
    timelineSequencePlan()
    val track = tracks.single { it.kind == TrackKind.VIDEO }
    require(track.id == trackId && !track.muted && !track.locked) {
        "Video track changed or is locked"
    }
    val index = track.clips.indexOfFirst { it.id == originalClip.id }
    require(index >= 0 && index + 1 < track.clips.size) { "Split pair changed" }
    val left = track.clips[index]
    val right = track.clips[index + 1]
    require(splitSourceUs > originalClip.inUs && splitSourceUs < originalClip.outUs) {
        "Original split boundary is invalid"
    }
    val leftDuration = splitSourceUs - originalClip.inUs
    require(originalClip.startUs <= Long.MAX_VALUE - leftDuration) {
        "Split overflows the timeline"
    }
    val expectedLeft = originalClip.copy(outUs = splitSourceUs)
    val expectedRight =
        originalClip.copy(
            id = rightClipId,
            startUs = originalClip.startUs + leftDuration,
            inUs = splitSourceUs,
        )
    require(left == expectedLeft && right == expectedRight) { "Split pair changed" }
    require(assets.any { it.id == originalClip.assetId && it.kind == AssetKind.VIDEO }) {
        "Split source changed"
    }
    val clips =
        track.clips.toMutableList().apply {
            set(index, originalClip)
            removeAt(index + 1)
        }
    return copy(tracks = tracks.map { if (it === track) track.copy(clips = clips) else it })
        .also(DocumentSchema::requireRules)
}

/** Exact half-open source ranges for a future two-artifact renderer. No composition is implied. */
data class VideoSplitSegments(
    val leftClipId: String,
    val left: VideoTrimPlan,
    val rightClipId: String,
    val right: VideoTrimPlan,
)

fun EditorProject.videoSplitSegments(): VideoSplitSegments {
    DocumentSchema.requireRules(this)
    require(kind == ProjectKind.VIDEO && tracks.size == 1) { "Split needs one video track" }
    val track = tracks.single()
    require(track.kind == TrackKind.VIDEO && !track.muted && track.clips.size == 2) {
        "Split needs two clips on one unmuted video track"
    }
    val (left, right) = track.clips
    require(
        left.assetId == right.assetId &&
            left.outUs == right.inUs &&
            left.startUs <= Long.MAX_VALUE - left.durationUs &&
            right.startUs == left.startUs + left.durationUs
    ) {
        "Split clips must be adjacent in source and timeline"
    }
    val asset = assets.single { it.id == left.assetId }
    require(asset.kind == AssetKind.VIDEO) { "Split needs a video asset" }
    return VideoSplitSegments(
        left.id,
        VideoTrimPlan(asset, left.inUs, left.outUs),
        right.id,
        VideoTrimPlan(asset, right.inUs, right.outUs),
    )
}
