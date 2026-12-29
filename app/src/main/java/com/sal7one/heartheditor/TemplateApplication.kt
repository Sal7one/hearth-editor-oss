package com.sal7one.heartheditor

import android.graphics.Bitmap
import dev.hearth.core.automation.TemplateBlock
import dev.hearth.core.automation.TemplateCandidate
import dev.hearth.core.automation.TemplateCapabilities
import dev.hearth.core.automation.TemplatePlan
import dev.hearth.core.automation.TemplatePlanner
import dev.hearth.core.model.ProjectTemplate

/** What a person sees before Apply. Bitmaps are owned by the receiver, which must recycle them. */
internal sealed interface TemplateReviewResult {
    val projectTitle: String
    val revision: Long

    class Ready(
        val candidate: TemplateCandidate,
        override val projectTitle: String,
        override val revision: Long,
        val before: Bitmap,
        val after: Bitmap,
    ) : TemplateReviewResult

    class Blocked(
        val reason: TemplateBlock,
        override val projectTitle: String,
        override val revision: Long,
    ) : TemplateReviewResult
}

internal class TemplateBlockedException(val reason: TemplateBlock) :
    IllegalStateException("Template not applied: $reason")

/** Synchronous methods: call on a worker. Rendering uses the same pipeline as saving and export. */
internal class TemplateApplyAdapter(
    private val store: ProjectStore,
    private val photo: PhotoPipeline,
) {
    /** The photo engine is packaged in every build; resize and other steps are not executable. */
    private val available = setOf(TemplateCapabilities.PHOTO_CROP)

    fun review(
        template: ProjectTemplate,
        projectId: String,
        previewEdge: Int = 720,
    ): TemplateReviewResult = LegacyWriterOwnership.withWriter {
        val stored = store.open(projectId)
        val project = stored.project
        if (stored.revision < 0) {
            return@withWriter TemplateReviewResult.Blocked(
                TemplateBlock.MissingCapabilities(setOf("document.schema.newer")),
                project.title,
                stored.revision,
            )
        }
        val plan =
            TemplatePlanner.plan(
                template,
                project,
                stored.revision,
                photo.frame(project),
                available,
            )
        val candidate =
            when (plan) {
                is TemplatePlan.Blocked ->
                    return@withWriter TemplateReviewResult.Blocked(
                        plan.reason,
                        project.title,
                        stored.revision,
                    )
                is TemplatePlan.Ready -> plan.candidate
            }
        val before = photo.render(project)
        val after =
            try {
                photo.render(project.addPhotoEdit(candidate.command.edit))
            } catch (error: Throwable) {
                before.recycle()
                throw error
            }
        // The planner's geometry must match what the engine actually produced.
        if (
            before.width != candidate.before.width ||
                before.height != candidate.before.height ||
                after.width != candidate.after.width ||
                after.height != candidate.after.height
        ) {
            before.recycle()
            after.recycle()
            error("Template preview does not match the planned change")
        }
        TemplateReviewResult.Ready(
            candidate,
            project.title,
            stored.revision,
            shrink(before, previewEdge),
            shrink(after, previewEdge),
        )
    }

    /**
     * Revalidates what the person reviewed, then commits it through the revision-checked journal.
     */
    fun apply(template: ProjectTemplate, reviewed: TemplateCandidate): StoredDocument =
        LegacyWriterOwnership.withWriter {
            val stored = store.open(reviewed.projectId)
            val plan =
                TemplatePlanner.revalidate(
                    reviewed,
                    template,
                    stored.project,
                    stored.revision,
                    photo.frame(stored.project),
                    available,
                )
            if (plan is TemplatePlan.Blocked) throw TemplateBlockedException(plan.reason)
            store.commit(stored.project, reviewed.command, reviewed.baseRevision)
        }

    private fun shrink(bitmap: Bitmap, edge: Int): Bitmap {
        val scale = edge.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        val small =
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        if (small !== bitmap) bitmap.recycle()
        return small
    }
}
