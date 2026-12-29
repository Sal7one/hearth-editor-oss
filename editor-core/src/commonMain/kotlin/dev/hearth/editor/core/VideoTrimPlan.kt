package dev.hearth.editor.core

/** Immutable execution input derived from the authoritative schema-1 document.
 * Source time is a half-open interval in microseconds. The platform resolves
 * [asset]'s relative path; neither network addresses nor native paths are saved.
 * This first executor accepts one unmuted video clip at timeline zero only; an optional A1
 * audio track is described separately by [timelineRenderPlan]. */
data class VideoTrimPlan(
    val asset: ProjectAsset,
    val inUs: Long,
    val outUs: Long,
) {
    init {
        require(asset.kind == AssetKind.VIDEO && '\u0000' !in asset.relativePath)
        require(inUs >= 0 && outUs > inUs)
    }
    val durationUs: Long get() = outUs - inUs
}

fun EditorProject.singleVideoTrimPlan(): VideoTrimPlan {
    validate()
    require(kind == ProjectKind.VIDEO) { "Trim requires a video project" }
    val videoTracks = tracks.filter { it.kind == TrackKind.VIDEO }
    val otherTracks = tracks.filter { it.kind != TrackKind.VIDEO }
    require(videoTracks.size == 1 && otherTracks.size <= 1 &&
        otherTracks.all { it.kind == TrackKind.AUDIO && it.clips.size <= 1 }) {
        "Trim currently requires one video track and at most one audio clip"
    }
    val track = videoTracks.single()
    require(track.kind == TrackKind.VIDEO && !track.muted) {
        "Trim currently requires an unmuted video track"
    }
    require(track.clips.size == 1) { "Trim currently requires exactly one clip" }
    val clip = track.clips.single()
    require(clip.startUs == 0L) { "Trim currently requires a clip at timeline zero" }
    val asset = assets.single { it.id == clip.assetId }
    require(asset.kind == AssetKind.VIDEO) { "Trim requires a video asset" }
    require('\u0000' !in asset.relativePath) { "Asset path contains a null byte" }
    return VideoTrimPlan(asset, clip.inUs, clip.outUs)
}

/** Return a new document; the caller atomically saves it before presenting the
 * new state. [sourceDurationUs] is measured by the platform, not inferred from
 * the current clip (which may already have been shortened). */
fun EditorProject.withVideoTrim(inUs: Long, outUs: Long, sourceDurationUs: Long): EditorProject {
    singleVideoTrimPlan()
    val index = tracks.indexOfFirst { it.kind == TrackKind.VIDEO }
    val track = tracks[index]
    require(!track.locked) { "Track is locked" }
    require(sourceDurationUs > 0 && inUs >= 0 && outUs > inUs && outUs <= sourceDurationUs) {
        "Trim range must be inside the source duration"
    }
    // Only V1 changes; an A1 clip keeps its timeline start and source range.
    val trimmed = track.copy(clips = listOf(track.clips.single().copy(inUs = inUs, outUs = outUs)))
    return copy(tracks = tracks.mapIndexed { i, row -> if (i == index) trimmed else row }).validate()
}
