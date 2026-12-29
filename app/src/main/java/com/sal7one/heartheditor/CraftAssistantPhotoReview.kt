package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftCandidate
import dev.hearth.core.automation.CraftCatalog
import dev.hearth.core.automation.CraftPhotoAgent
import dev.hearth.core.automation.CraftPhotoReviewCropFrame
import dev.hearth.feature.craft.PHOTO_CROP_COMMAND
import dev.hearth.feature.craft.PhotoCropAspect
import dev.hearth.feature.craft.PhotoCropFrame
import dev.hearth.feature.craft.PhotoGeometry
import dev.hearth.feature.craft.photoCropFrame
import dev.hearth.feature.craft.photoCropSpace
import kotlin.math.abs
import kotlin.math.roundToInt

/** Typed UI projection of the captured photo and the currently offered steps. */
internal data class CraftAssistantPhotoReview(
    val width: Int,
    val height: Int,
    val canCrop: Boolean = false,
    val monochromeStep: Int? = null,
    val cropStep: Int? = null,
    val aspect: PhotoCropAspect? = null,
    val frame: PhotoCropFrame? = null,
) {
    fun candidate(
        catalog: CraftCatalog,
        value: CraftCandidate?,
        chosenAspect: PhotoCropAspect? = null,
    ): CraftAssistantPhotoReview {
        val crop = value?.let(CraftPhotoAgent::reviewCropFrame)
        return copy(
            canCrop = (width > 1 || height > 1) && CraftPhotoAgent.canReviewCrop(catalog, value),
            monochromeStep = value?.edits?.indexOfFirst { it.commandId == "image.adjustments.desaturate" }
                ?.takeIf { it >= 0 },
            cropStep = value?.edits?.indexOfFirst { it.commandId == PHOTO_CROP_COMMAND }
                ?.takeIf { crop != null && it >= 0 },
            aspect = chosenAspect ?: crop?.let { cropAspect(it.width, it.height) },
            frame = crop?.let {
                PhotoCropFrame(it.x.toDouble(), it.y.toDouble(), (it.x + it.width).toDouble(), (it.y + it.height).toDouble())
            },
        )
    }

    fun frameFor(choice: PhotoCropAspect): PhotoCropFrame? {
        val geometry = PhotoGeometry(aspect = choice, frame = frame.takeIf { choice == PhotoCropAspect.FREE })
        val space = photoCropSpace(geometry, width, height) ?: return null
        val centered = photoCropFrame(geometry, space)
        val previous = frame
        if (previous == null || centered.width < width || centered.height < height) return centered
        // A ratio that already matches the source can still refine an existing smaller crop.
        val local = photoCropSpace(geometry, previous.width.roundToInt(), previous.height.roundToInt()) ?: return centered
        return photoCropFrame(geometry, local).shifted(previous.left, previous.top)
    }

    fun pixelFrame(frame: PhotoCropFrame): CraftPhotoReviewCropFrame? {
        if (listOf(frame.left, frame.top, frame.right, frame.bottom).any { !it.isFinite() } ||
            frame.left < 0 || frame.top < 0 || frame.right > width || frame.bottom > height
        ) return null
        val x = frame.left.roundToInt()
        val y = frame.top.roundToInt()
        val w = frame.width.roundToInt().coerceAtMost(width - x)
        val h = frame.height.roundToInt().coerceAtMost(height - y)
        return if (w > 0 && h > 0) CraftPhotoReviewCropFrame(x, y, w, h) else null
    }
}

private fun cropAspect(width: Int, height: Int): PhotoCropAspect =
    PhotoCropAspect.entries.firstOrNull { choice ->
        when (choice) {
            PhotoCropAspect.SQUARE -> width == height
            PhotoCropAspect.PORTRAIT, PhotoCropAspect.STORY, PhotoCropAspect.WIDE ->
                abs(width.toLong() * choice.ratioHeight - height.toLong() * choice.ratioWidth) <=
                    maxOf(choice.ratioWidth, choice.ratioHeight)
            else -> false
        }
    } ?: PhotoCropAspect.FREE

/** Keep the user's checkbox choices when a crop is replaced or inserted into the plan. */
internal fun CraftCandidate.retainCropReviewSteps(
    previous: CraftCandidate?,
    steps: List<CraftAssistantStep>,
): List<CraftAssistantStep> {
    val before = previous?.edits.orEmpty()
    val earlier = before.indices.groupBy { before[it].commandId }
    val remaining = earlier.mapValues { (_, indices) -> ArrayDeque(indices) }
    val checked = steps.filter { it.enabled }.map { it.index }.toSet()
    val enabled = edits.indices.filter { index ->
        val original = remaining[edits[index].commandId]?.removeFirstOrNull()
        if (original == null) edits[index].commandId == PHOTO_CROP_COMMAND else original in checked
    }.toSet()
    return reviewSteps(enabled)
}
