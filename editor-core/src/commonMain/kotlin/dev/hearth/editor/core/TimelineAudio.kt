package dev.hearth.editor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The single local audio track in v1. See docs/research/video-audio-track-source-gate-2026-09-27.md. */
const val AUDIO_TRACK_ID = "a1"

/**
 * One A1 clip to sum with the V1 audio. [startUs] is timeline time (0 = the start of V1);
 * the source range is half-open. The renderer truncates at the V1 output end.
 */
data class AudioClipPlan(
    val asset: ProjectAsset,
    val clipId: String,
    val startUs: Long,
    val inUs: Long,
    val outUs: Long,
) {
    init {
        require(asset.kind == AssetKind.AUDIO && '\u0000' !in asset.relativePath)
        require(startUs >= 0 && inUs >= 0 && outUs > inUs)
    }

    val durationUs: Long get() = outUs - inUs
}

/**
 * What preview and export both execute: the V1 trim and, when it is audible inside the output,
 * the A1 clip. [audioOutsideOutput] is true when an A1 clip exists but starts at or after the end
 * of the trimmed video, so the UI can say it will not be heard instead of silently dropping it.
 */
data class TimelineRenderPlan(
    val video: VideoTrimPlan,
    val audio: AudioClipPlan?,
    val audioOutsideOutput: Boolean,
)

fun EditorProject.audioTrack(): TimelineTrack? = tracks.firstOrNull { it.kind == TrackKind.AUDIO }

fun EditorProject.timelineRenderPlan(): TimelineRenderPlan {
    val video = singleVideoTrimPlan()
    val (audio, outside) = audioWithin(video.durationUs)
    return TimelineRenderPlan(video, audio, outside)
}

/**
 * Adds one local audio asset and its A1 clip. [sourceDurationUs] is the platform's measurement,
 * recorded so journal replay needs no media access.
 */
fun EditorProject.withAudioClip(
    asset: ProjectAsset,
    clipId: String,
    startUs: Long,
    inUs: Long,
    outUs: Long,
    sourceDurationUs: Long,
): EditorProject {
    val video = timelineSequencePlan()
    require(audioTrack()?.clips.isNullOrEmpty()) { "This version supports one audio clip; remove it first" }
    require(asset.kind == AssetKind.AUDIO) { "Only an audio file can be placed on the audio track" }
    require(assets.none { it.id == asset.id || it.relativePath == asset.relativePath }) { "The audio asset already exists" }
    require(DocumentSchema.isValidId(clipId) && tracks.none { t -> t.clips.any { it.id == clipId } }) { "Invalid or duplicate clip ID" }
    require(sourceDurationUs > 0 && inUs >= 0 && outUs > inUs && outUs <= sourceDurationUs) {
        "The audio range must be inside the source duration"
    }
    require(startUs >= 0 && startUs < video.durationUs) { "The audio must start inside the video" }
    val track = TimelineTrack(AUDIO_TRACK_ID, TrackKind.AUDIO, listOf(TimelineClip(clipId, asset.id, startUs, inUs, outUs)))
    return copy(assets = assets + asset, tracks = tracks.filter { it.kind != TrackKind.AUDIO } + track).validate()
}

/** Exact inverse of [withAudioClip]: removes the clip, its track and its now-unreferenced asset. */
fun EditorProject.withoutAudioClip(clipId: String): EditorProject {
    val track = audioTrack()
    val clip = track?.clips?.singleOrNull()
    require(track != null && clip != null && clip.id == clipId) { "The audio clip changed" }
    val remaining = tracks - track
    val referenced = remaining.flatMap { t -> t.clips.map { it.assetId } }.toSet()
    return copy(
        assets = assets.filter { it.id != clip.assetId || it.id in referenced },
        tracks = remaining,
    ).validate()
}

@Serializable
@SerialName("audio.add")
data class AddAudioClip(
    val asset: ProjectAsset,
    val clipId: String,
    val startUs: Long,
    val inUs: Long,
    val outUs: Long,
    val sourceDurationUs: Long,
) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.withAudioClip(asset, clipId, startUs, inUs, outUs, sourceDurationUs)
}

@Serializable
@SerialName("audio.remove")
data class RemoveAudioClip(val clipId: String) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject = project.withoutAudioClip(clipId)
}
