package dev.hearth.feature.video

sealed interface VideoWorkspaceAction {
    data object Back : VideoWorkspaceAction

    data object Undo : VideoWorkspaceAction

    data object Redo : VideoWorkspaceAction

    /** Copy and insert a second local video after the selected clip, or at the end. */
    data object AddVideoFile : VideoWorkspaceAction

    data class ClipStartText(val value: String) : VideoWorkspaceAction

    data class ClipEndText(val value: String) : VideoWorkspaceAction

    data class StillDurationText(val value: String) : VideoWorkspaceAction

    /** Commit the validated selected-clip form as one journaled/history edit. */
    data object CommitClipEdit : VideoWorkspaceAction

    /** Discard only the selected clip's unsaved fields; no document is changed. */
    data object DiscardClipEdit : VideoWorkspaceAction

    /** Close the selected-clip inspector and restore its saved media without writing. */
    data object DismissClipEditor : VideoWorkspaceAction

    /** Restore the saved one-source range; no document is changed. */
    data object DiscardTrimDraft : VideoWorkspaceAction

    /** Retry temporary or saved preview evaluation without saving or exporting. */
    data object RetryPreview : VideoWorkspaceAction

    data class Page(val page: VideoPage) : VideoWorkspaceAction

    data object PlayPause : VideoWorkspaceAction

    data class Seek(val sourceTimeUs: Long) : VideoWorkspaceAction

    data object TogglePrecise : VideoWorkspaceAction

    data object ToggleSelection : VideoWorkspaceAction

    data class StartText(val value: String) : VideoWorkspaceAction

    data class EndText(val value: String) : VideoWorkspaceAction

    data object RenderTrim : VideoWorkspaceAction

    data object Cancel : VideoWorkspaceAction

    data class AudioChanged(val draft: AudioDraft) : VideoWorkspaceAction

    data class OverlayChanged(val draft: OverlayDraft) : VideoWorkspaceAction

    data class TextChanged(val draft: TextDraft) : VideoWorkspaceAction

    data class MediaFilter(val filter: VideoMediaFilter) : VideoWorkspaceAction

    data class SelectMedia(val id: String) : VideoWorkspaceAction

    /** Pick a local audio file and save it as the A1 clip at the playhead. */
    data object AddAudioFile : VideoWorkspaceAction

    /** Remove the saved A1 clip through the project journal. */
    data class RemoveAudioClip(val clipId: String) : VideoWorkspaceAction

    /** Cut the saved video clip under the playhead into two clips, saved through the journal. */
    data object SplitAtPlayhead : VideoWorkspaceAction

    /** Pick a local photo and save it as a still after the selected V1 clip (or at the end). */
    data object AddStillPhoto : VideoWorkspaceAction

    data class SelectClip(val clipId: String) : VideoWorkspaceAction

    /** Move a saved V1 clip to [toIndex]; saved through the journal. */
    data class MoveClip(val clipId: String, val toIndex: Int) : VideoWorkspaceAction

    /** Remove a saved V1 clip and close the gap; saved through the journal. */
    data class RemoveClip(val clipId: String) : VideoWorkspaceAction

    /** Render the saved V1 sequence (and A1) once for both preview and export. */
    data object RenderTimeline : VideoWorkspaceAction

    /** Re-render a linked still from its changed photo project and save the replacement. */
    data class UpdateLinkedStill(val clipId: String) : VideoWorkspaceAction
}
