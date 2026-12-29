package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Sequence v1: the V1 main track as back-to-back clips from timeline zero. A clip is either a
 * source range of a VIDEO asset or a still PHOTO asset held for its duration (in = 0, out = hold).
 * The optional A1 clip keeps its own timeline start. Preview and export both execute this plan;
 * see the "Sequence v1" section of docs/research/video-trim-contract.md.
 */

enum class SequenceClipKind {
    VIDEO,
    STILL,
}

/** One V1 clip in output order. [startUs] is timeline time; the source range is half-open. */
data class SequenceClipPlan(
    val clipId: String,
    val kind: SequenceClipKind,
    val asset: ProjectAsset,
    val startUs: Long,
    val inUs: Long,
    val outUs: Long,
) {
    val durationUs: Long
        get() = outUs - inUs
}

/**
 * What preview and export execute for a video project: the V1 clips and, when it starts inside the
 * output, the A1 clip. [audioOutsideOutput] is true when an A1 clip exists but starts at or after
 * the end, so the UI can say it will not be heard.
 */
data class TimelineSequencePlan(
    val clips: List<SequenceClipPlan>,
    val audio: AudioClipPlan?,
    val audioOutsideOutput: Boolean,
) {
    val durationUs: Long
        get() = clips.last().let { it.startUs + it.durationUs }

    /** One video clip: the single-source trim executor reproduces this plan. */
    val isSingleVideo: Boolean
        get() = clips.size == 1 && clips[0].kind == SequenceClipKind.VIDEO
}

object TimelineSequence {
    const val MAX_CLIPS: Int = 64
    const val MIN_STILL_US: Long = 100_000
    const val MAX_STILL_US: Long = 60_000_000
    const val DEFAULT_STILL_US: Long = 3_000_000
    const val MAX_DURATION_US: Long = 600_000_000

    /** True when a reader must evaluate sequence semantics (more than one clip, or a still). */
    fun usesSequence(project: EditorProject): Boolean {
        val kinds = project.assets.associate { it.id to it.kind }
        return project.tracks.any { track ->
            track.kind == TrackKind.VIDEO &&
                (track.clips.size > 1 || track.clips.any { kinds[it.assetId] == AssetKind.PHOTO })
        }
    }
}

fun EditorProject.timelineSequencePlan(): TimelineSequencePlan {
    validate()
    require(kind == ProjectKind.VIDEO) { "The timeline needs a video project" }
    val videoTracks = tracks.filter { it.kind == TrackKind.VIDEO }
    val otherTracks = tracks.filter { it.kind != TrackKind.VIDEO }
    require(
        videoTracks.size == 1 &&
            otherTracks.size <= 1 &&
            otherTracks.all { it.kind == TrackKind.AUDIO && it.clips.size <= 1 }
    ) {
        "The timeline supports one video track and at most one audio clip"
    }
    val track = videoTracks.single()
    require(!track.muted) { "The video track is muted" }
    require(track.clips.size in 1..TimelineSequence.MAX_CLIPS) {
        "The video track needs 1 to ${TimelineSequence.MAX_CLIPS} clips"
    }
    val byId = assets.associateBy { it.id }
    var end = 0L
    val clips =
        track.clips.map { clip ->
            require(clip.startUs == end) { "Video clips must be back to back from the start" }
            val asset = byId.getValue(clip.assetId)
            require('\u0000' !in asset.relativePath) { "Asset path contains a null byte" }
            val kind =
                when (asset.kind) {
                    AssetKind.VIDEO -> SequenceClipKind.VIDEO
                    AssetKind.PHOTO -> {
                        require(
                            clip.inUs == 0L &&
                                clip.durationUs in
                                    TimelineSequence.MIN_STILL_US..TimelineSequence.MAX_STILL_US
                        ) {
                            "A still must last 0.1 to 60 seconds"
                        }
                        SequenceClipKind.STILL
                    }
                    AssetKind.AUDIO -> throw IllegalArgumentException("Audio cannot be on V1")
                }
            require(clip.durationUs <= TimelineSequence.MAX_DURATION_US - end) {
                "The timeline is longer than 600 seconds"
            }
            end += clip.durationUs
            SequenceClipPlan(clip.id, kind, asset, clip.startUs, clip.inUs, clip.outUs)
        }
    val (audio, outside) = audioWithin(end)
    return TimelineSequencePlan(clips, audio, outside)
}

/** The A1 plan for an output of [durationUs]; see [TimelineRenderPlan.audioOutsideOutput]. */
internal fun EditorProject.audioWithin(durationUs: Long): Pair<AudioClipPlan?, Boolean> {
    val track = audioTrack()
    val clip = track?.clips?.singleOrNull()
    if (track == null || clip == null || track.muted) return null to false
    val plan =
        AudioClipPlan(
            assets.single { it.id == clip.assetId },
            clip.id,
            clip.startUs,
            clip.inUs,
            clip.outUs,
        )
    return if (plan.startUs >= durationUs) null to true else plan to false
}

/** Inserts a copied still at [index] on V1 and moves the later clips right by [durationUs]. */
fun EditorProject.withStillClip(
    asset: ProjectAsset,
    clipId: String,
    index: Int,
    durationUs: Long,
): EditorProject {
    require(asset.kind == AssetKind.PHOTO) { "Only a photo can be a still clip" }
    require(assets.none { it.id == asset.id || it.relativePath == asset.relativePath }) {
        "The photo asset already exists"
    }
    require(durationUs in TimelineSequence.MIN_STILL_US..TimelineSequence.MAX_STILL_US) {
        "A still must last 0.1 to 60 seconds"
    }
    return insertClip(TimelineClip(clipId, asset.id, 0, 0, durationUs), index, assets + asset)
}

/**
 * Inserts a range of a VIDEO asset at [index] on V1. [asset] is either new or exactly an existing
 * asset (another range of the same source). [sourceDurationUs] is the platform's measurement.
 */
fun EditorProject.withVideoClip(
    asset: ProjectAsset,
    clipId: String,
    index: Int,
    inUs: Long,
    outUs: Long,
    sourceDurationUs: Long,
): EditorProject {
    require(asset.kind == AssetKind.VIDEO) { "Only a video can be a video clip" }
    val existing = assets.firstOrNull { it.id == asset.id }
    require(
        existing == asset ||
            existing == null && assets.none { it.relativePath == asset.relativePath }
    ) {
        "Another asset already uses this ID or path"
    }
    require(sourceDurationUs > 0 && inUs >= 0 && outUs > inUs && outUs <= sourceDurationUs) {
        "The clip range must be inside the source duration"
    }
    val nextAssets = if (existing == null) assets + asset else assets
    return insertClip(TimelineClip(clipId, asset.id, 0, inUs, outUs), index, nextAssets)
}

/** Removes one V1 clip, closes the gap and drops its asset when nothing references it. */
fun EditorProject.withoutSequenceClip(clipId: String): EditorProject {
    val track = editableSequenceTrack()
    val clip = track.clips.firstOrNull { it.id == clipId }
    require(clip != null) { "The clip changed or was removed" }
    require(track.clips.size > 1) { "The timeline needs at least one clip" }
    val remaining = track.clips - clip
    val referenced = tracks.flatMap { row ->
        (if (row.id == track.id) remaining else row.clips).map { it.assetId }
    }
    return withSequenceClips(
        remaining,
        assets.filter { it.id != clip.assetId || it.id in referenced },
    )
}

/** Moves one V1 clip to [toIndex] (its position after the move); every start is recomputed. */
fun EditorProject.withSequenceClipMoved(clipId: String, toIndex: Int): EditorProject {
    val track = editableSequenceTrack()
    val from = track.clips.indexOfFirst { it.id == clipId }
    require(from >= 0) { "The clip changed or was removed" }
    require(toIndex in track.clips.indices && toIndex != from) { "Choose a different position" }
    val clips = track.clips.toMutableList().apply { add(toIndex, removeAt(from)) }
    return withSequenceClips(clips)
}

private fun EditorProject.insertClip(
    clip: TimelineClip,
    index: Int,
    nextAssets: List<ProjectAsset>,
): EditorProject {
    val track = editableSequenceTrack()
    require(
        DocumentSchema.isValidId(clip.id) &&
            tracks.none { row -> row.clips.any { it.id == clip.id } }
    ) {
        "Invalid or duplicate clip ID"
    }
    require(index in 0..track.clips.size) { "Invalid clip position" }
    require(track.clips.size < TimelineSequence.MAX_CLIPS) {
        "The timeline holds at most ${TimelineSequence.MAX_CLIPS} clips"
    }
    return withSequenceClips(track.clips.toMutableList().apply { add(index, clip) }, nextAssets)
}

private fun EditorProject.editableSequenceTrack(): TimelineTrack {
    timelineSequencePlan()
    val track = tracks.single { it.kind == TrackKind.VIDEO }
    require(!track.locked) { "Track is locked" }
    return track
}

/** Replaces V1's clips in order, recomputing back-to-back starts, then checks every rule. */
private fun EditorProject.withSequenceClips(
    clips: List<TimelineClip>,
    nextAssets: List<ProjectAsset> = assets,
): EditorProject {
    var start = 0L
    val rippled = clips.map { clip ->
        clip.copy(startUs = start).also {
            require(clip.durationUs <= TimelineSequence.MAX_DURATION_US - start) {
                "The timeline is longer than 600 seconds"
            }
            start += clip.durationUs
        }
    }
    val next =
        copy(
            assets = nextAssets,
            tracks =
                tracks.map { if (it.kind == TrackKind.VIDEO) it.copy(clips = rippled) else it },
        )
    DocumentSchema.requireRules(next)
    next.timelineSequencePlan()
    return next
}

/**
 * Replaces the image of still [clipId] with [asset] (a newer render of the same linked photo),
 * keeping its place and duration. The old image leaves the document when no clip uses it any more.
 */
fun EditorProject.withStillReplaced(
    clipId: String,
    fromAssetId: String,
    asset: ProjectAsset,
): EditorProject {
    val track = editableSequenceTrack()
    val index = track.clips.indexOfFirst { it.id == clipId }
    require(index >= 0) { "The clip changed or was removed" }
    val clip = track.clips[index]
    require(clip.assetId == fromAssetId) { "The still changed; review it again" }
    val old = assets.single { it.id == fromAssetId }
    require(old.kind == AssetKind.PHOTO && asset.kind == AssetKind.PHOTO) {
        "Only a still can be replaced"
    }
    require(assets.none { it.id == asset.id || it.relativePath == asset.relativePath }) {
        "The replacement image already exists"
    }
    val clips = track.clips.toMutableList().apply { set(index, clip.copy(assetId = asset.id)) }
    val stillUsed = tracks.any { row ->
        (if (row.id == track.id) clips else row.clips).any { it.assetId == fromAssetId }
    }
    val nextAssets = (if (stillUsed) assets else assets - old) + asset
    return withSequenceClips(clips, nextAssets)
}

@Serializable
@SerialName("video.still.replace")
data class ReplaceStillAsset(val clipId: String, val fromAssetId: String, val asset: ProjectAsset) :
    DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withStillReplaced(clipId, fromAssetId, asset)
}

@Serializable
@SerialName("video.still.add")
data class AddStillClip(
    val asset: ProjectAsset,
    val clipId: String,
    val index: Int,
    val durationUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withStillClip(asset, clipId, index, durationUs)
}

@Serializable
@SerialName("video.clip.add")
data class AddVideoClip(
    val asset: ProjectAsset,
    val clipId: String,
    val index: Int,
    val inUs: Long,
    val outUs: Long,
    val sourceDurationUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withVideoClip(asset, clipId, index, inUs, outUs, sourceDurationUs)
}

@Serializable
@SerialName("video.clip.remove")
data class RemoveSequenceClip(val clipId: String) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withoutSequenceClip(clipId)
}

@Serializable
@SerialName("video.clip.move")
data class MoveSequenceClip(val clipId: String, val toIndex: Int) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withSequenceClipMoved(clipId, toIndex)
}
