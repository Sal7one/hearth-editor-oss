package dev.hearth.feature.video

import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.HearthMediaKind

data class VideoWorkspaceState(
    val title: String,
    val sourceTitle: String,
    val language: AppLanguage = AppLanguage.EN,
    val savedRange: Boolean = true,
    val renderedPreview: Boolean = false,
    /** Supported range/hold fields differ from the committed document. */
    val supportedVideoDraft: Boolean = false,
    /** The player currently shows the exact unsaved draft, never an export artifact. */
    val temporaryPreview: Boolean = false,
    val previewRendering: Boolean = false,
    val previewProgress: Float? = null,
    val previewError: String? = null,
    val playheadUs: Long = 0,
    val sourceDurationUs: Long? = null,
    val startText: String = "0",
    val endText: String = "0",
    val rangeValid: Boolean = false,
    val rangeSelected: Boolean = true,
    val preciseRange: Boolean = false,
    val canTrim: Boolean = false,
    val playing: Boolean = false,
    val playerReady: Boolean = false,
    val hasAudio: Boolean? = null,
    val busy: Boolean = false,
    val working: String? = null,
    val progress: Float? = null,
    val cancelling: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    /** The saved A1 clip from the project document, never a draft. */
    val audioClip: TimelineAudioClip? = null,
    /** True when the host can pick a local audio file and commit it to A1. */
    val audioImportAvailable: Boolean = false,
    /** The saved V1 clips in output order, from the project document; never a draft. */
    val sequenceClips: List<TimelineSequenceClip> = emptyList(),
    /** True once V1 has more than one clip or a still: the source-range trim no longer applies. */
    val sequenceMode: Boolean = false,
    val selectedClipId: String? = null,
    /** True when the playhead is strictly inside a saved video clip, so Split can execute. */
    val canSplit: Boolean = false,
    /** True when the host can pick a local photo and commit it to V1 as a still. */
    val stillImportAvailable: Boolean = false,
    /** The host can copy and insert a second local video after the selected clip. */
    val videoImportAvailable: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** Draft range or hold of the selected saved clip; never a committed edit. */
    val clipEdit: VideoClipEditState? = null,
)

/** One saved V1 clip. Times are microseconds on the output timeline. */
data class TimelineSequenceClip(
    val clipId: String,
    val title: String,
    val still: Boolean,
    val startUs: Long,
    val durationUs: Long,
    /** A still rendered from a linked photo project. */
    val linked: Boolean = false,
    /** The linked photo project has changed since this still was rendered. */
    val photoChanged: Boolean = false,
)

/**
 * A saved A1 clip. Times are microseconds on the output timeline (0 = the trimmed video's start);
 * [outsideOutput] means it starts after the trimmed video ends and will not be heard.
 */
data class TimelineAudioClip(
    val clipId: String,
    val title: String,
    val startUs: Long,
    val durationUs: Long,
    val outsideOutput: Boolean,
)

data class VideoMediaItem(val id: String, val title: String, val kind: HearthMediaKind)

/** Exact source seconds for a video range, or one hold duration for a still. */
data class VideoClipEditState(
    val clipId: String,
    val title: String,
    val still: Boolean,
    val startText: String,
    val endText: String,
    val holdText: String,
    val sourceDurationUs: Long?,
    val valid: Boolean,
    val dirty: Boolean,
    val enabled: Boolean,
)
