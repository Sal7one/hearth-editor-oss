package dev.hearth.core.automation

import dev.hearth.editor.core.*

/** The app generates these commands; a model can only return their IDs. */
data class LocalEditCandidate(
    val id: String,
    val description: String,
    val projectId: String,
    val baseRevision: String,
    val command: DocumentCommand,
) {
    fun evaluate(project: EditorProject, revision: String): EditorProject {
        require(project.id == projectId && revision == baseRevision) {
            "Project changed; review again"
        }
        return command.applyTo(project).also(DocumentSchema::requireRules)
    }
}

enum class HalfToKeep {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM,
}

sealed interface QuickEdit {
    data class Ready(val candidateId: String) : QuickEdit

    data object ChooseHalf : QuickEdit

    data object Unsupported : QuickEdit
}

object LocalEditPlanner {
    /** No new pixel algorithms: every candidate uses the editor's existing native semantics. */
    fun photo(
        project: EditorProject,
        revision: String,
        frame: PhotoFrame,
    ): List<LocalEditCandidate> {
        require(project.kind == ProjectKind.PHOTO)
        val candidates = mutableListOf<LocalEditCandidate>()
        fun add(id: String, description: String, command: DocumentCommand) {
            val candidate = LocalEditCandidate(id, description, project.id, revision, command)
            if (
                runCatching { candidate.evaluate(project, revision) != project }.getOrDefault(false)
            )
                candidates += candidate
        }
        val grey = project.blackAndWhiteEnabled()
        add(
            if (grey) "photo.color" else "photo.bw",
            if (grey) "Remove black and white; restore original colors"
            else "Make the photo black and white",
            SetBlackAndWhite(!grey),
        )
        add(
            "photo.rotate",
            "Rotate the photo 90 degrees clockwise",
            DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.ROTATE_90)),
        )
        add(
            "photo.flip",
            "Flip the photo horizontally",
            DocumentCommand.AddPhotoEdit(PhotoEdit(PhotoEditKind.FLIP_HORIZONTAL)),
        )
        for (side in HalfToKeep.entries) {
            val crop = half(frame, side) ?: continue
            val name = side.name.lowercase()
            add(
                "photo.half.$name",
                "Crop the photo; keep the $name half",
                PhotoEditBatch(listOf(crop)),
            )
            val edits = if (grey) listOf(crop) else listOf(PhotoEdit(PhotoEditKind.GRAYSCALE), crop)
            add(
                "photo.bw_half.$name",
                "Make the photo black and white and crop it; keep the $name half",
                PhotoEditBatch(edits),
            )
        }
        for ((id, kind, amount, description) in
            listOf(
                Tone(
                    "photo.exposure.up",
                    PhotoEditKind.EXPOSURE,
                    50,
                    "Increase photo exposure by half a stop",
                ),
                Tone(
                    "photo.exposure.down",
                    PhotoEditKind.EXPOSURE,
                    -50,
                    "Decrease photo exposure by half a stop",
                ),
                Tone(
                    "photo.contrast.up",
                    PhotoEditKind.CONTRAST,
                    20,
                    "Increase photo contrast by 20 percent",
                ),
                Tone(
                    "photo.contrast.down",
                    PhotoEditKind.CONTRAST,
                    -20,
                    "Decrease photo contrast by 20 percent",
                ),
            )) add(id, description, DocumentCommand.AddPhotoEdit(PhotoEdit(kind, amount = amount)))
        if (project.photoEdits.isNotEmpty())
            add("photo.undo", "Undo the last saved photo edit", DocumentCommand.UndoPhotoEdit)
        if (project.redoEdits.isNotEmpty())
            add("photo.redo", "Redo the last undone photo edit", DocumentCommand.RedoPhotoEdit)
        return candidates
    }

    /** Selected clip is explicit. Times are integer microseconds, not model-created values. */
    fun video(project: EditorProject, revision: String, clipId: String): List<LocalEditCandidate> {
        require(project.kind == ProjectKind.VIDEO)
        val track = project.tracks.single { it.kind == TrackKind.VIDEO }
        val clip = track.clips.singleOrNull { it.id == clipId } ?: return emptyList()
        val asset = project.assets.single { it.id == clip.assetId }
        val candidates = mutableListOf<LocalEditCandidate>()
        fun add(
            id: String,
            description: String,
            command: DocumentCommand,
            history: Boolean = true,
        ) {
            val candidate =
                LocalEditCandidate(
                    id,
                    description,
                    project.id,
                    revision,
                    if (history) RecordVideoEdit(command) else command,
                )
            if (
                runCatching { candidate.evaluate(project, revision) != project }.getOrDefault(false)
            )
                candidates += candidate
        }
        if (asset.kind == AssetKind.VIDEO && clip.durationUs >= 200_000) {
            val midpoint = clip.inUs + clip.durationUs / 2
            add(
                "video.half.first",
                "Trim the selected video clip; keep its first half",
                TrimSequenceClip(clip.id, clip.inUs, midpoint, clip.outUs),
            )
            add(
                "video.half.last",
                "Trim the selected video clip; keep its last half",
                TrimSequenceClip(clip.id, midpoint, clip.outUs, clip.outUs),
            )
            add(
                "video.split",
                "Split the selected video clip into two equal parts",
                SplitVideoClip(track.id, clip.id, "assistant_split_" + revision.take(16), midpoint),
            )
        }
        if (asset.kind == AssetKind.PHOTO)
            for (seconds in listOf(1, 3, 5)) add(
                "video.hold.$seconds",
                "Hold the selected still photo for $seconds seconds",
                SetStillDuration(clip.id, seconds * 1_000_000L),
            )
        val index = track.clips.indexOf(clip)
        if (index > 0)
            add(
                "video.move.earlier",
                "Move the selected clip one place earlier",
                MoveSequenceClip(clip.id, index - 1),
            )
        if (index < track.clips.lastIndex)
            add(
                "video.move.later",
                "Move the selected clip one place later",
                MoveSequenceClip(clip.id, index + 1),
            )
        if (track.clips.size > 1)
            add(
                "video.remove",
                "Remove the selected clip from the timeline",
                RemoveSequenceClip(clip.id),
            )
        if (!project.videoHistory?.undo.isNullOrEmpty())
            add("video.undo", "Undo the last saved video edit", UndoVideoEdit, false)
        if (!project.videoHistory?.redo.isNullOrEmpty())
            add("video.redo", "Redo the last undone video edit", RedoVideoEdit, false)
        return candidates
    }

    /** A small disclosed command grammar, independent of model inference. Unknown text abstains. */
    fun quickPhoto(instruction: String, side: HalfToKeep? = null): QuickEdit {
        val words =
            instruction
                .lowercase()
                .replace('-', ' ')
                .replace(Regex("[^a-z ]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
        val allowed =
            setOf(
                "hey",
                "please",
                "turn",
                "make",
                "this",
                "the",
                "photo",
                "image",
                "it",
                "to",
                "into",
                "black",
                "and",
                "white",
                "crop",
                "half",
                "of",
                "keep",
                "left",
                "right",
                "top",
                "bottom",
            )
        if (words.isEmpty() || words.any { it !in allowed }) return QuickEdit.Unsupported
        val bw = "black" in words && "white" in words
        val crop = "crop" in words && "half" in words
        if (!bw && !crop) return QuickEdit.Unsupported
        val mentioned = HalfToKeep.entries.filter { it.name.lowercase() in words }
        if (mentioned.size > 1) return QuickEdit.Unsupported
        val keep = mentioned.singleOrNull() ?: side
        if (crop && keep == null) return QuickEdit.ChooseHalf
        return QuickEdit.Ready(
            if (crop) (if (bw) "photo.bw_half." else "photo.half.") + keep!!.name.lowercase()
            else "photo.bw"
        )
    }

    private data class Tone(
        val id: String,
        val kind: PhotoEditKind,
        val amount: Int,
        val description: String,
    )

    private fun half(frame: PhotoFrame, side: HalfToKeep): PhotoEdit? {
        val horizontal = side == HalfToKeep.LEFT || side == HalfToKeep.RIGHT
        val width = if (horizontal) frame.width / 2 else frame.width
        val height = if (horizontal) frame.height else frame.height / 2
        if (width < 1 || height < 1) return null
        return PhotoEdit(
            PhotoEditKind.CROP,
            if (side == HalfToKeep.RIGHT) frame.width - width else 0,
            if (side == HalfToKeep.BOTTOM) frame.height - height else 0,
            width,
            height,
        )
    }
}
