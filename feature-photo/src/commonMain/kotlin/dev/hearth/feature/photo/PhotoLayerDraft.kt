package dev.hearth.feature.photo

import dev.hearth.editor.core.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A single existing layer command evaluated against a captured, immutable saved document. */
internal class PhotoLayerDraft
private constructor(
    val base: EditorProject,
    val baseRevision: String,
    val command: DocumentCommand?,
) {
    val document: EditorProject = command?.applyTo(base) ?: base
    val dirty: Boolean
        get() = command != null

    val kind: LayerDraftKind?
        get() = command?.layerDraftKind()

    fun isCurrent(project: EditorProject, revision: String): Boolean =
        project == base && revision == baseRevision

    /**
     * Sliders and compound inspectors replace an absolute command, never append draft history.
     * Switching inspectors discards the old candidate. No project or journal is mutated here.
     */
    fun preview(next: DocumentCommand): PhotoLayerDraft {
        val normalized = normalizeLayerDraft(base, next)
        if (normalized.isLayerDraftNoOp(base)) return cancel()
        val changed = normalized.applyTo(base)
        return PhotoLayerDraft(
            base,
            baseRevision,
            normalized.takeUnless { changed.livePhotoLayers() == base.livePhotoLayers() },
        )
    }

    fun cancel(): PhotoLayerDraft = begin(base, baseRevision)

    /** Null means there is no valid candidate for this saved revision; the host rechecks it. */
    fun commandFor(project: EditorProject, revision: String): DocumentCommand? = command?.takeIf {
        isCurrent(project, revision)
    }

    fun save(): List<String> =
        listOf(
            ProjectCodec.encode(base),
            baseRevision,
            command?.let { Json.encodeToString<DocumentCommand>(it) }.orEmpty(),
        )

    companion object {
        fun begin(project: EditorProject, revision: String): PhotoLayerDraft =
            PhotoLayerDraft(project, revision, null)

        fun restore(values: List<String>): PhotoLayerDraft {
            require(values.size == 3)
            val draft = begin(ProjectCodec.decode(values[0]), values[1])
            return if (values[2].isEmpty()) draft
            else draft.preview(Json.decodeFromString<DocumentCommand>(values[2]))
        }
    }
}

private fun DocumentCommand.isLayerDraftNoOp(base: EditorProject): Boolean =
    when (this) {
        is SetPhotoLayerOpacity -> fromPercent == toPercent
        is SetPhotoLayerVisibility -> fromVisible == toVisible
        is SetPhotoLayerBlend -> from == to
        is MovePhotoLayer -> fromX == toX && fromY == toY
        is SetPhotoLayerMask -> base.photoLayers().first { it.id == layerId }.masked == masked
        is SetPhotoLayerText -> from == to
        is SetPhotoLayerFilters -> from == to
        is SetPhotoLayerTransform -> from == to
        is ReorderPhotoLayer -> fromIndex == toIndex
        else -> false
    }

internal enum class LayerDraftKind {
    OPACITY,
    VISIBILITY,
    BLEND,
    POSITION,
    MASK,
    STROKE,
    TEXT,
    FILTERS,
    TRANSFORM,
    ORDER,
    ADD,
    REMOVE,
    DUPLICATE,
}

internal fun DocumentCommand.layerDraftKind(): LayerDraftKind =
    when (this) {
        is SetPhotoLayerOpacity -> LayerDraftKind.OPACITY
        is SetPhotoLayerVisibility -> LayerDraftKind.VISIBILITY
        is SetPhotoLayerBlend -> LayerDraftKind.BLEND
        is MovePhotoLayer -> LayerDraftKind.POSITION
        is SetPhotoLayerMask -> LayerDraftKind.MASK
        is AddLayerStroke -> LayerDraftKind.STROKE
        is SetPhotoLayerText -> LayerDraftKind.TEXT
        is SetPhotoLayerFilters -> LayerDraftKind.FILTERS
        is SetPhotoLayerTransform -> LayerDraftKind.TRANSFORM
        is ReorderPhotoLayer -> LayerDraftKind.ORDER
        is AddGeneratedPhotoLayer -> LayerDraftKind.ADD
        is RemovePhotoLayer -> LayerDraftKind.REMOVE
        is DuplicatePhotoLayer -> LayerDraftKind.DUPLICATE
        else -> throw IllegalArgumentException("This action is not a previewable layer adjustment")
    }

/** Rebase a control's absolute target onto the saved layer, including after a previous preview. */
private fun normalizeLayerDraft(base: EditorProject, command: DocumentCommand): DocumentCommand {
    if (command is AddGeneratedPhotoLayer) return command
    val id =
        when (command) {
            is SetPhotoLayerOpacity -> command.layerId
            is SetPhotoLayerVisibility -> command.layerId
            is SetPhotoLayerBlend -> command.layerId
            is MovePhotoLayer -> command.layerId
            is SetPhotoLayerMask -> command.layerId
            is AddLayerStroke -> command.layerId
            is SetPhotoLayerText -> command.layerId
            is SetPhotoLayerFilters -> command.layerId
            is SetPhotoLayerTransform -> command.layerId
            is ReorderPhotoLayer -> command.layerId
            is RemovePhotoLayer -> command.layer.id
            is DuplicatePhotoLayer -> command.sourceId
            else -> throw IllegalArgumentException("Image intake needs a verified local file")
        }
    val layers = base.photoLayers()
    val layer =
        layers.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("The layer changed or was removed")
    return when (command) {
        is SetPhotoLayerOpacity -> command.copy(fromPercent = layer.opacityPercent)
        is SetPhotoLayerVisibility -> command.copy(fromVisible = layer.visible)
        is SetPhotoLayerBlend -> command.copy(from = layer.blend)
        is MovePhotoLayer -> command.copy(fromX = layer.x, fromY = layer.y)
        is SetPhotoLayerMask -> command
        is AddLayerStroke -> command
        is SetPhotoLayerText -> command.copy(from = requireNotNull(layer.text))
        is SetPhotoLayerFilters -> command.copy(from = layer.filters)
        is SetPhotoLayerTransform -> command.copy(from = layer.transform)
        is ReorderPhotoLayer -> command.copy(fromIndex = layers.indexOf(layer))
        is RemovePhotoLayer -> command.copy(layer = layer)
        is DuplicatePhotoLayer -> command
        else -> error("Unreachable layer command")
    }
}
