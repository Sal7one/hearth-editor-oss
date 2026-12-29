package dev.hearth.core.automation

import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.ProjectTemplate
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.PhotoEdit
import dev.hearth.editor.core.PhotoEditKind
import dev.hearth.editor.core.ProjectKind

/** Capability names this planner can require. The platform reports which ones it can execute. */
object TemplateCapabilities {
    /**
     * The photo engine's integer crop (`HEARTH_PHOTO_CROP`), applied through the document journal.
     */
    const val PHOTO_CROP = "photo.crop"
}

/** Pixel size of a photo after its source orientation and saved edits. */
data class PhotoFrame(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "A photo frame needs positive dimensions" }
    }

    /**
     * Folds the engine's size rules: quarter turns swap sides; crop, resize and straighten set
     * them; others keep them.
     */
    fun after(edits: List<PhotoEdit>): PhotoFrame =
        edits.fold(this) { frame, edit ->
            when (edit.kind) {
                PhotoEditKind.ROTATE_90,
                PhotoEditKind.ROTATE_270 -> PhotoFrame(frame.height, frame.width)
                PhotoEditKind.CROP -> {
                    require(
                        edit.x.toLong() + edit.width <= frame.width &&
                            edit.y.toLong() + edit.height <= frame.height
                    ) {
                        "Saved crop lies outside the photo"
                    }
                    PhotoFrame(edit.width, edit.height)
                }
                PhotoEditKind.RESIZE -> {
                    require(
                        edit.width in 1..16_384 &&
                            edit.height in 1..16_384 &&
                            edit.width.toLong() * edit.height <= 12_000_000L &&
                            edit.resizePolicy != null
                    ) {
                        "Saved resize is unsupported"
                    }
                    PhotoFrame(edit.width, edit.height)
                }
                // The saved no-corner window is never larger than the photo it straightens.
                PhotoEditKind.STRAIGHTEN -> {
                    require(edit.width <= frame.width && edit.height <= frame.height) {
                        "Saved straighten is larger than the photo"
                    }
                    PhotoFrame(edit.width, edit.height)
                }
                else -> frame
            }
        }
}

/**
 * One prevalidated change that a person reviews before it is applied. [id] names this exact
 * template version, project, revision and command; a future decision model may only choose or rank
 * such IDs (see core-automation/README.md), never construct commands.
 */
data class TemplateCandidate(
    val templateId: String,
    val templateUpdatedAtEpochMs: Long,
    val projectId: String,
    val baseRevision: Long,
    val command: DocumentCommand.AddPhotoEdit,
    val before: PhotoFrame,
    val after: PhotoFrame,
    val aspectWidth: Int,
    val aspectHeight: Int,
) {
    val id: String
        get() =
            "template:$templateId@$templateUpdatedAtEpochMs/project:$projectId@r$baseRevision/" +
                "crop:${command.edit.x},${command.edit.y},${command.edit.width}x${command.edit.height}"
}

sealed interface TemplateBlock {
    data object NotPhotoTemplate : TemplateBlock

    data object NotPhotoProject : TemplateBlock

    data object NoCanvas : TemplateBlock

    data class MissingCapabilities(val missing: Set<String>) : TemplateBlock

    data object AlreadyMatches : TemplateBlock

    data class StaleRevision(val reviewed: Long, val current: Long) : TemplateBlock

    data object TemplateChanged : TemplateBlock

    /**
     * The same revision now plans a different change, so the reviewed preview is not what would
     * apply.
     */
    data object PreviewChanged : TemplateBlock
}

sealed interface TemplatePlan {
    data class Ready(val candidate: TemplateCandidate) : TemplatePlan

    data class Blocked(val reason: TemplateBlock) : TemplatePlan
}

/**
 * Deterministic template application: a saved photo template's canvas becomes one centred crop to
 * the canvas aspect ratio. It never resizes; steps that need other capabilities block it.
 */
object TemplatePlanner {
    fun plan(
        template: ProjectTemplate,
        project: EditorProject,
        revision: Long,
        frame: PhotoFrame,
        available: Set<String>,
    ): TemplatePlan {
        if (template.kind != MediaProjectKind.PHOTO) return blocked(TemplateBlock.NotPhotoTemplate)
        if (project.kind != ProjectKind.PHOTO) return blocked(TemplateBlock.NotPhotoProject)
        val canvas = template.canvas ?: return blocked(TemplateBlock.NoCanvas)
        val missing = (template.requiredCapabilities + TemplateCapabilities.PHOTO_CROP) - available
        if (missing.isNotEmpty()) return blocked(TemplateBlock.MissingCapabilities(missing))
        val wide = frame.width.toLong() * canvas.height
        val tall = frame.height.toLong() * canvas.width
        if (wide == tall) return blocked(TemplateBlock.AlreadyMatches)
        val width = if (wide > tall) (tall / canvas.height).toInt() else frame.width
        val height = if (wide > tall) frame.height else (wide / canvas.width).toInt()
        if (width < 1 || height < 1) return blocked(TemplateBlock.AlreadyMatches)
        val edit =
            PhotoEdit(
                PhotoEditKind.CROP,
                (frame.width - width) / 2,
                (frame.height - height) / 2,
                width,
                height,
            )
        val divisor = gcd(canvas.width, canvas.height)
        return TemplatePlan.Ready(
            TemplateCandidate(
                template.id,
                template.updatedAtEpochMs,
                project.id,
                revision,
                DocumentCommand.AddPhotoEdit(edit),
                frame,
                PhotoFrame(width, height),
                canvas.width / divisor,
                canvas.height / divisor,
            )
        )
    }

    /**
     * Re-plans at apply time; anything that differs from what the person reviewed blocks the
     * change.
     */
    fun revalidate(
        reviewed: TemplateCandidate,
        template: ProjectTemplate,
        project: EditorProject,
        revision: Long,
        frame: PhotoFrame,
        available: Set<String>,
    ): TemplatePlan {
        if (revision != reviewed.baseRevision)
            return blocked(TemplateBlock.StaleRevision(reviewed.baseRevision, revision))
        if (
            template.id != reviewed.templateId ||
                template.updatedAtEpochMs != reviewed.templateUpdatedAtEpochMs
        ) {
            return blocked(TemplateBlock.TemplateChanged)
        }
        val current = plan(template, project, revision, frame, available)
        return if (current is TemplatePlan.Ready && current.candidate != reviewed) {
            blocked(TemplateBlock.PreviewChanged)
        } else {
            current
        }
    }

    private fun blocked(reason: TemplateBlock) = TemplatePlan.Blocked(reason)

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
