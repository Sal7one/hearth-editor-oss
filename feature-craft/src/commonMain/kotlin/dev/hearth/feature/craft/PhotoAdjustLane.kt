package dev.hearth.feature.craft

import androidx.compose.ui.graphics.ImageBitmap

/*
 * Photo lane A (light, colour and geometry): the actions the Adjust and Crop panels send and the
 * state they read. The view model turns every action into PhotoCraft drafts through its usual
 * stage/preview path, so all of them preview together and Apply commits them as one undo step.
 */

const val PHOTO_ADJUST_EXPOSURE = "image.adjustments.exposure"
const val PHOTO_ADJUST_BRIGHTNESS_CONTRAST = "image.adjustments.brightnessContrast"
const val PHOTO_ADJUST_SHADOWS_HIGHLIGHTS = "image.adjustments.shadowsHighlights"
const val PHOTO_ADJUST_VIBRANCE = "image.adjustments.vibrance"
const val PHOTO_ADJUST_COLOR_BALANCE = "image.adjustments.colorBalance"
const val PHOTO_AUTO_TONE = "image.autoTone"
const val PHOTO_AUTO_COLOR = "image.autoColor"

/** One tap of Auto stages PhotoCraft's Auto Tone, then Auto Color. */
val photoAutoCommands: List<String> = listOf(PHOTO_AUTO_TONE, PHOTO_AUTO_COLOR)

fun isPhotoAdjustment(key: String): Boolean {
    val command = key.substringBefore(':').substringBefore('#')
    return command == PHOTO_CAMERA_RAW || command in photoAutoCommands || command.startsWith("image.adjustments.")
}

/** Lane A's actions. Each one is handled in CraftViewModel's "Photo lane A" block. */
sealed interface PhotoLaneAAction : CraftAction {
    /** Stage (true) or remove (false) Auto Tone and Auto Color. */
    data class Auto(val on: Boolean) : PhotoLaneAAction

    /** Remove every Adjust draft; other drafts (crop, filters) stay. */
    data object ResetAdjust : PhotoLaneAAction

    /** The Crop panel is showing: render its view of the picture if it is out of date. */
    data object CropView : PhotoLaneAAction

    data class Rotate(val clockwise: Boolean) : PhotoLaneAAction

    data class Flip(val horizontal: Boolean) : PhotoLaneAAction

    data class Straighten(val degrees: Double) : PhotoLaneAAction

    data class Aspect(val aspect: PhotoCropAspect) : PhotoLaneAAction

    data class Frame(val frame: PhotoCropFrame) : PhotoLaneAAction

    /** Remove the turn, flip, straightening and crop drafts. */
    data object ResetGeometry : PhotoLaneAAction
}

/**
 * Lane A's part of the workspace state. [frame] is PhotoCraft's render of the crop view (the
 * picture turned, flipped and straightened, without the crop) for [frameView] at [frameRevision].
 */
data class PhotoLaneAState(
    val geometry: PhotoGeometry = PhotoGeometry(),
    val frame: ImageBitmap? = null,
    val frameView: PhotoCropView? = null,
    val frameRevision: String? = null,
)

/** Drafts from other tools that must be applied or cancelled on their own first. */
private val photoLaneAExclusiveDrafts =
    setOf(
        "type.create",
        "hearth.place",
        "layer.setProps",
        "layer.renameLayer",
        "layer.duplicate",
        "layer.delete",
        "layer.translate",
        "paint.gradient",
        "edit.fill",
        "select.all",
        "select.deselect",
        PHOTO_COLOR_DECONTAMINATE,
        PHOTO_MASK_EDIT,
    )

/** Why lane A's controls are waiting, or null when they can stage drafts. */
fun photoLaneABlockedReason(state: CraftWorkspaceState, geometry: Boolean): String? {
    if (state.stagedTools.any { it in photoLaneAExclusiveDrafts || it in photoMaskCommands })
        return state.text(
            "Apply or cancel the current layer, text or selection change first.",
            "طبّق تغيير الطبقة أو النص أو التحديد الحالي أو ألغِه أولاً.",
            "请先应用或取消当前的图层、文字或选区更改。",
        )
    if (geometry && (state.stagedTools.any(::photoIsForeignGeometry) ||
            !state.photoGeometryDraftIsCurrent()))
        return state.text(
            "Apply or cancel the other size change before cropping or rotating.",
            "طبّق تغيير الحجم الآخر أو ألغِه قبل القص أو التدوير.",
            "裁剪或旋转前，请先应用或取消其他尺寸更改。",
        )
    return null
}
