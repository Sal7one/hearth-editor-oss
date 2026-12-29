package dev.hearth.core.automation

/** A user-selected rectangle in the native canvas coordinates captured for the photo review. */
data class CraftPhotoReviewCropFrame(val x: Int, val y: Int, val width: Int, val height: Int)
