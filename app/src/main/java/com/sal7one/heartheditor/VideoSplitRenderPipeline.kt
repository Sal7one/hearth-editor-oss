package com.sal7one.heartheditor

import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.singleVideoTrimPlan
import dev.hearth.editor.core.videoSplitSegments
import java.util.concurrent.CancellationException

/** Two independently verified native trim outputs. The caller owns and must discard both files. */
internal data class RenderedVideoSplit(
    val project: EditorProject,
    val left: RenderedVideoTrim,
    val right: RenderedVideoTrim,
) {
    fun discard() {
        left.discard()
        right.discard()
    }
}

/**
 * A bounded backend for the current single-source CFR profile. Each side runs the same native
 * decoded trim path as the existing preview/export action. There is no multi-clip composition or
 * public output here; neither artifact is returned if the pair is incomplete.
 */
internal fun VideoTrimPipeline.renderSplit(
    project: EditorProject,
    isCancelled: () -> Boolean = { false },
    onProgress: (Double) -> Unit = {},
): RenderedVideoSplit =
    renderSplitParts(project, isCancelled, onProgress) { segment, cancelled, progress ->
        render(segment, cancelled, progress)
    }

/** Injected renderer keeps the all-or-nothing orchestration testable without Android or FFmpeg. */
internal fun renderSplitParts(
    project: EditorProject,
    isCancelled: () -> Boolean,
    onProgress: (Double) -> Unit,
    renderPart: (EditorProject, () -> Boolean, (Double) -> Unit) -> RenderedVideoTrim,
): RenderedVideoSplit {
    val segments = project.videoSplitSegments()
    val track = project.tracks.single()
    val leftClip = track.clips[0]
    val rightClip = track.clips[1]
    val leftProject =
        project.copy(tracks = listOf(track.copy(clips = listOf(leftClip.copy(startUs = 0)))))
    val rightProject =
        project.copy(tracks = listOf(track.copy(clips = listOf(rightClip.copy(startUs = 0)))))
    check(leftProject.singleVideoTrimPlan() == segments.left)
    check(rightProject.singleVideoTrimPlan() == segments.right)

    var left: RenderedVideoTrim? = null
    var right: RenderedVideoTrim? = null
    try {
        if (isCancelled()) throw CancellationException("Video split render cancelled")
        val first =
            renderPart(leftProject, isCancelled) { fraction ->
                onProgress(fraction.coerceIn(0.0, 1.0) / 2.0)
            }
        left = first
        check(first.project == leftProject && first.file.isFile && first.file.length() > 0) {
            "Left split render is incomplete"
        }
        if (isCancelled()) throw CancellationException("Video split render cancelled")
        val second =
            renderPart(rightProject, isCancelled) { fraction ->
                onProgress(0.5 + fraction.coerceIn(0.0, 1.0) / 2.0)
            }
        right = second
        check(second.project == rightProject && second.file.isFile && second.file.length() > 0) {
            "Right split render is incomplete"
        }
        if (isCancelled()) throw CancellationException("Video split render cancelled")
        onProgress(1.0)
        return RenderedVideoSplit(project, first, second)
    } catch (error: Throwable) {
        left?.discard()
        right?.discard()
        throw error
    }
}
