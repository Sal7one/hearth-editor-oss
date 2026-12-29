package dev.hearth.feature.photo

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.*
import dev.hearth.core.ui.*
import dev.hearth.editor.core.*

data class PhotoState(
    val project: EditorProject,
    val width: Int,
    val height: Int,
    val busy: Boolean = false,
    val showGrid: Boolean = false,
    val snapToGuides: Boolean = true,
    val language: dev.hearth.core.model.AppLanguage = dev.hearth.core.model.AppLanguage.EN,
    val draftGeneration: Int = 0,
    /** The host offers an editable `.hearthproj` export only when its backend is enabled. */
    val projectBundleAvailable: Boolean = false,
    /** The host can copy a picked local image into the project and commit it as a layer. */
    val layerIntakeAvailable: Boolean = false,
    /** Each live layer's box in base pixels, measured by the host (image bounds, drawn text). */
    val layerBoxes: Map<String, LayerBox> = emptyMap(),
    /** P05: an encoded size the host actually measured for one export choice, if any. */
    val exportEstimate: PhotoExportEstimate? = null,
    /** Saved video projects a still can be added to (P06), most recent first. */
    val videoTargets: List<VideoTarget> = emptyList(),
    /** The host can render a video timeline, so adding a still to a video is useful. */
    val videoInsertAvailable: Boolean = false,
    /** Content identity for an unsaved adjustment; Android supplies its compact SHA-256. */
    val documentRevision: String = ProjectCodec.encode(project),
    /** Last successful same-base draft output, retained while its replacement renders. */
    val previewImage: ImageBitmap? = null,
    val previewPending: Boolean = false,
    val previewError: String? = null,
)

/** A saved video project offered by P06. */
data class VideoTarget(val projectId: String, val title: String, val durationUs: Long?)

/**
 * A layer's placed pixel rectangle over the finished base photo, after its transform. The content
 * size is the layer's own upright pixel size before flips, turns and scale, which is what the next
 * transform is computed from.
 */
data class LayerBox(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val contentWidth: Int = width,
    val contentHeight: Int = height,
) {
    fun contains(px: Float, py: Float): Boolean =
        px >= x && py >= y && px < x + width && py < y + height
}

enum class PhotoPage {
    EDITOR,
    CROP,
    LAYERS,
    EXPORT,
    USE_IN_VIDEO,
    COMPARE,
}

sealed interface PhotoAction {
    data object Back : PhotoAction

    data object Undo : PhotoAction

    data object Redo : PhotoAction

    data object SaveImage : PhotoAction

    data object ShareImage : PhotoAction

    /** P05 Save: the host freezes the document with exactly these choices before its picker. */
    data class SaveImageAs(val settings: PhotoExportSettings) : PhotoAction

    /** P05 Share: the shared file uses exactly these format, size and metadata choices. */
    data class ShareImageAs(val settings: PhotoExportSettings) : PhotoAction

    /** Ask the host to measure the encoded size of [settings]; it may ignore this while busy. */
    data class EstimateExport(val settings: PhotoExportSettings) : PhotoAction

    data object SaveProject : PhotoAction

    data class Page(val page: PhotoPage) : PhotoAction

    data class Edit(val edit: PhotoEdit) : PhotoAction

    /** Evaluate a temporary adjustment with no document write; null restores saved pixels. */
    data class PreviewAdjustment(val edit: PhotoEdit?) : PhotoAction

    /** Render a whole temporary document, without writing it or replacing the saved project. */
    data class PreviewDocument(val document: EditorProject?) : PhotoAction

    /** Commit exactly the successfully previewed base draft; never called by browsing controls. */
    data class ApplyBaseDraft(
        val command: DocumentCommand,
        val closeCrop: Boolean = false,
        val onComplete: (Boolean) -> Unit = {},
    ) : PhotoAction

    /** One existing absolute layer command, tied to the saved revision and reviewed pixels. */
    data class ApplyLayerDraft(
        val command: DocumentCommand,
        val baseRevision: String,
        val onComplete: (Boolean) -> Unit = {},
    ) : PhotoAction

    /** Apply the currently reviewed adjustment as exactly one undoable history entry. */
    data class ApplyAdjustment(val edit: PhotoEdit) : PhotoAction

    /** Save one base-photo filter choice; selecting the already active choice is unavailable. */
    data class SetBlackAndWhite(val enabled: Boolean) : PhotoAction

    data class ApplyCrop(val edit: PhotoEdit) : PhotoAction

    data class ApplyResize(val edit: PhotoEdit) : PhotoAction

    data class DraftChanged(val dirty: Boolean) : PhotoAction

    /** Pick one local image and commit it as a layer above the base (host-owned intake). */
    data object AddLayer : PhotoAction

    /** Commit one exact layer command (opacity, blend, move, mask, stroke, reorder, …). */
    data class ChangeLayer(val command: DocumentCommand) : PhotoAction

    /** Add a text layer; the host measures the drawn text and centres it on the photo. */
    data class AddTextLayer(val style: PhotoTextStyle) : PhotoAction

    /**
     * Render the saved photo and add it as a still at the end of video [targetProjectId], or of a
     * new 16:9 video when null. [linked] keeps a link so later photo edits can update it on
     * request.
     */
    data class AddToVideo(val targetProjectId: String?, val linked: Boolean) : PhotoAction
}
