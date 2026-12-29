package dev.hearth.editor.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Photo layers: up to [PhotoLayers.MAX_LAYERS] image, text or paint layers above the base photo.
 * See docs/research/photo-layers-source-gate-2026-09-27.md and
 * docs/research/photo-blend-mask-brush-source-gate-2026-09-29.md.
 *
 * Layer changes are entries of the ordinary photo history (PhotoEditKind.LAYER), so one linear,
 * persisted Undo/Redo covers base edits and layer changes. The live stack is derived by folding the
 * applied history. Base edits (crop, rotate, resize, tone, …) apply to the base image only; a
 * layer's top-left is in pixels of the base AFTER its own edits and is clipped when composited,
 * above the finished base, bottom to top, with its blend mode, opacity and optional mask.
 *
 * Brush and erase strokes are separate history entries carrying only the new stroke, so a long
 * painting session never copies earlier strokes. A paint layer's pixels and a mask's coverage are
 * the ordered replay of their strokes by the native rasterizer (hearth_photo_stroke_*).
 *
 * Layers v3 (PhotoLayerEffects.kt) adds per-layer filters and a transform, and DUPLICATE, which
 * copies a layer with its strokes directly above it; an image duplicate shares its source's asset.
 *
 * Every field added after the first layer slice has a default and is never encoded at its default,
 * so documents written by that slice keep their exact bytes.
 */

@Serializable
enum class PhotoLayerKind {
    IMAGE,
    TEXT,
    PAINT,
}

/** Serial names are stable document data; [native] is the hearth_photo_blend mode ID. */
@Serializable
enum class PhotoBlendMode(val native: Int) {
    NORMAL(1),
    MULTIPLY(2),
    SCREEN(3),
    OVERLAY(4),
    SOFT_LIGHT(5),
    DARKEN(6),
    LIGHTEN(7),
}

/** A text layer's content; the platform draws it, the native engine composites it. */
@Serializable
data class PhotoTextStyle(
    val text: String,
    val sizePx: Int,
    /** 0xAARRGGBB. */
    val argb: Int,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val bold: Boolean = false,
) {
    init {
        require(text.isNotBlank() && text.length <= PhotoLayers.MAX_TEXT_LENGTH) {
            "Layer text must be 1 to ${PhotoLayers.MAX_TEXT_LENGTH} characters"
        }
        require(text.none { it < ' ' && it != '\n' || it == '\u007f' }) {
            "Layer text has control characters"
        }
        require(sizePx in 4..2048) { "Text size must be 4 to 2048 pixels" }
    }
}

/** One layer record. [assetId] names a PHOTO project asset other than the base, for IMAGE only. */
@Serializable
data class PhotoLayer(
    val id: String,
    val assetId: String? = null,
    val x: Int,
    val y: Int,
    val opacityPercent: Int,
    val visible: Boolean,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val kind: PhotoLayerKind = PhotoLayerKind.IMAGE,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val blend: PhotoBlendMode = PhotoBlendMode.NORMAL,
    /** True when the layer has a mask; its coverage is the replay of its MASK strokes. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val masked: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val text: PhotoTextStyle? = null,
    /** PAINT layers only: the transparent canvas size in base pixels. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val width: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val height: Int = 0,
    /** Active filters, unique and ascending by [PhotoFilterKind.native] (PhotoLayerEffects.kt). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val filters: List<PhotoLayerFilter> = emptyList(),
    /** Flips, quarter turns and scale of the layer's content; never set on a PAINT layer. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val transform: PhotoLayerTransform = PhotoLayerTransform(),
) {
    init {
        require(DocumentSchema.isValidId(id)) { "Invalid layer ID" }
        require(
            x in -PhotoLayers.MAX_OFFSET..PhotoLayers.MAX_OFFSET &&
                y in -PhotoLayers.MAX_OFFSET..PhotoLayers.MAX_OFFSET
        ) {
            "Layer position is out of range"
        }
        require(opacityPercent in 0..100) { "Layer opacity must be 0 to 100 percent" }
        require(
            filters.size <= PhotoFilterKind.entries.size &&
                filters.zipWithNext().all { (first, second) ->
                    first.kind.native < second.kind.native
                }
        ) {
            "Layer filters must be unique and in canonical order"
        }
        require(kind != PhotoLayerKind.PAINT || transform.isIdentity) {
            "A paint layer covers the photo and cannot be transformed"
        }
        when (kind) {
            PhotoLayerKind.IMAGE ->
                require(
                    assetId != null &&
                        DocumentSchema.isValidId(assetId) &&
                        text == null &&
                        width == 0 &&
                        height == 0
                ) {
                    "An image layer needs its own image and nothing else"
                }
            PhotoLayerKind.TEXT ->
                require(assetId == null && text != null && width == 0 && height == 0) {
                    "A text layer carries only its text"
                }
            PhotoLayerKind.PAINT ->
                require(
                    assetId == null &&
                        text == null &&
                        width in 1..16_384 &&
                        height in 1..16_384 &&
                        width.toLong() * height <= 12_000_000L
                ) {
                    "A paint layer needs a canvas size of at most 12 MP"
                }
        }
    }
}

@Serializable
enum class PhotoStrokeTarget {
    /** The pixels of a PAINT layer. */
    PAINT,
    /** The mask of a masked layer: PAINT reveals, ERASE hides. */
    MASK,
}

@Serializable
enum class PhotoStrokeMode(val native: Int) {
    PAINT(1),
    ERASE(2),
}

/**
 * One brush or erase stroke in the target's own pixel space. [points] are x0,y0,x1,y1,… in 1/16
 * pixel units; coverage is the union of round capsules along them (hearth_photo_stroke_*).
 */
@Serializable
data class LayerStroke(
    val target: PhotoStrokeTarget,
    val mode: PhotoStrokeMode,
    val points: List<Int>,
    val radiusPx16: Int,
    val hardnessPercent: Int,
    val opacityPercent: Int,
    /** 0xRRGGBBAA; only PAINT strokes on a paint layer use it. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val rgba: Int = 0,
) {
    init {
        require(points.size % 2 == 0 && points.size / 2 in 1..PhotoLayers.MAX_STROKE_POINTS) {
            "A stroke needs 1 to ${PhotoLayers.MAX_STROKE_POINTS} points"
        }
        require(points.all { it in -PhotoLayers.MAX_OFFSET * 16..PhotoLayers.MAX_OFFSET * 32 }) {
            "Stroke point is out of range"
        }
        require(radiusPx16 in 8..8192 && hardnessPercent in 0..100 && opacityPercent in 1..100) {
            "Invalid brush size, hardness or opacity"
        }
        require(target == PhotoStrokeTarget.PAINT || mode == PhotoStrokeMode.ERASE || rgba == 0) {
            "Only paint strokes carry a colour"
        }
    }
}

/** Serial names are stable document data. */
@Serializable
enum class PhotoLayerOp {
    ADD,
    OPACITY,
    VISIBILITY,
    REMOVE,
    MOVE,
    BLEND,
    REORDER,
    MASK,
    STROKE,
    TEXT,
    FILTER,
    TRANSFORM,
    DUPLICATE,
}

/**
 * One layer change in the photo history. [layer] is the full record after the change; for
 * [PhotoLayerOp.REMOVE] it is the exact record removed, for STROKE and REORDER the unchanged
 * record. STROKE carries its [stroke]; REORDER carries the new bottom-first [index]; DUPLICATE
 * carries the [sourceId] it copies and [layer] is the new record. Replay refuses an entry that does
 * not match the stack it is applied to.
 */
@Serializable
data class PhotoLayerEdit(
    val op: PhotoLayerOp,
    val layer: PhotoLayer,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val stroke: LayerStroke? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val index: Int? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val sourceId: String? = null,
) {
    init {
        require((op == PhotoLayerOp.STROKE) == (stroke != null)) {
            "Only a stroke change carries a stroke"
        }
        require((op == PhotoLayerOp.REORDER) == (index != null)) {
            "Only a reorder carries an index"
        }
        require((op == PhotoLayerOp.DUPLICATE) == (sourceId != null)) {
            "Only a duplicate carries its source layer"
        }
        require(sourceId == null || DocumentSchema.isValidId(sourceId)) { "Invalid layer ID" }
    }
}

/** A live layer with the strokes replayed into its paint pixels and mask. */
data class LiveLayer(
    val layer: PhotoLayer,
    val paintStrokes: List<LayerStroke>,
    val maskStrokes: List<LayerStroke>,
)

object PhotoLayers {
    /** Live layers above the base. */
    const val MAX_LAYERS: Int = 8

    /** Distinct layer images a document may keep for its applied and redo history. */
    const val MAX_LAYER_ASSETS: Int = 32

    /** Placement bound in base pixels; the largest supported base axis is 16,384. */
    const val MAX_OFFSET: Int = 16_384

    /** Points in one stroke; the UI thins input so a stroke stays small in the document. */
    const val MAX_STROKE_POINTS: Int = 512

    const val MAX_TEXT_LENGTH: Int = 500

    /** The live layers (bottom to top) after [edits]; see [live]. */
    fun stack(project: EditorProject, edits: List<PhotoEdit>): List<PhotoLayer> =
        live(project, edits).map { it.layer }

    /**
     * The live layers after applying the layer changes in [edits] in order, bottom to top, with
     * their strokes. Throws [IllegalArgumentException] when any change does not apply to the stack
     * before it.
     */
    fun live(project: EditorProject, edits: List<PhotoEdit>): List<LiveLayer> {
        val baseId = project.assets.firstOrNull()?.id
        val assets = project.assets.associateBy { it.id }
        val stack = mutableListOf<LiveLayer>()
        for (edit in edits) {
            val change = edit.layer ?: continue
            val layer = change.layer
            val index = stack.indexOfFirst { it.layer.id == layer.id }
            val current = stack.getOrNull(index)?.layer
            when (change.op) {
                PhotoLayerOp.ADD -> {
                    require(index < 0) { "A layer with this ID already exists" }
                    require(stack.size < MAX_LAYERS) {
                        "This version supports $MAX_LAYERS layers above the photo"
                    }
                    require(!layer.masked) { "A new layer starts without a mask" }
                    if (layer.kind == PhotoLayerKind.IMAGE) {
                        val asset = assets[layer.assetId]
                        require(
                            asset != null && asset.kind == AssetKind.PHOTO && asset.id != baseId
                        ) {
                            "A layer needs its own photo image"
                        }
                        require(stack.none { it.layer.assetId == layer.assetId }) {
                            "Another layer already uses this image"
                        }
                    }
                    stack += LiveLayer(layer, emptyList(), emptyList())
                }
                PhotoLayerOp.REMOVE -> {
                    require(current == layer) { "The removed layer changed" }
                    stack.removeAt(index)
                }
                PhotoLayerOp.STROKE -> {
                    require(current == layer) { "The layer changed or was removed" }
                    val stroke = checkNotNull(change.stroke)
                    val live = stack[index]
                    stack[index] =
                        when (stroke.target) {
                            PhotoStrokeTarget.PAINT -> {
                                require(layer.kind == PhotoLayerKind.PAINT) {
                                    "Only a paint layer takes brush strokes"
                                }
                                live.copy(paintStrokes = live.paintStrokes + stroke)
                            }
                            PhotoStrokeTarget.MASK -> {
                                require(layer.masked) { "Add a mask before painting on it" }
                                live.copy(maskStrokes = live.maskStrokes + stroke)
                            }
                        }
                }
                PhotoLayerOp.REORDER -> {
                    require(current == layer) { "The layer changed or was removed" }
                    val to = checkNotNull(change.index)
                    require(to in stack.indices && to != index) { "Choose a different position" }
                    stack.add(to, stack.removeAt(index))
                }
                PhotoLayerOp.DUPLICATE -> {
                    val sourceIndex = stack.indexOfFirst { it.layer.id == change.sourceId }
                    require(sourceIndex >= 0) { "The layer to duplicate changed or was removed" }
                    require(index < 0) { "A layer with this ID already exists" }
                    require(stack.size < MAX_LAYERS) {
                        "This version supports $MAX_LAYERS layers above the photo"
                    }
                    val source = stack[sourceIndex]
                    require(layer == duplicateRecord(source.layer, layer.id, layer.x, layer.y)) {
                        "The duplicate does not match its source layer"
                    }
                    stack.add(
                        sourceIndex + 1,
                        LiveLayer(layer, source.paintStrokes.toList(), source.maskStrokes.toList()),
                    )
                }
                else -> {
                    val before = current ?: throw layerChanged()
                    require(before != layer) { "The change does not alter the layer" }
                    val allowed =
                        when (change.op) {
                            PhotoLayerOp.OPACITY ->
                                layer == before.copy(opacityPercent = layer.opacityPercent)
                            PhotoLayerOp.VISIBILITY ->
                                layer == before.copy(visible = !before.visible)
                            PhotoLayerOp.MOVE -> layer == before.copy(x = layer.x, y = layer.y)
                            PhotoLayerOp.BLEND -> layer == before.copy(blend = layer.blend)
                            PhotoLayerOp.MASK -> layer == before.copy(masked = !before.masked)
                            PhotoLayerOp.TEXT ->
                                before.kind == PhotoLayerKind.TEXT &&
                                    layer == before.copy(text = layer.text)
                            PhotoLayerOp.FILTER -> layer == before.copy(filters = layer.filters)
                            PhotoLayerOp.TRANSFORM -> {
                                require(before.kind != PhotoLayerKind.PAINT) {
                                    "A paint layer covers the photo and cannot be transformed"
                                }
                                require(stack[index].maskStrokes.isEmpty()) {
                                    "Transform a layer before painting its mask"
                                }
                                layer == before.copy(transform = layer.transform)
                            }
                            else -> false
                        }
                    require(allowed) {
                        "The ${change.op.name.lowercase()} change does not match its layer"
                    }
                    val live = stack[index]
                    // Removing a mask discards its strokes; a later mask starts fully revealed.
                    stack[index] =
                        if (change.op == PhotoLayerOp.MASK && !layer.masked)
                            live.copy(layer = layer, maskStrokes = emptyList())
                        else live.copy(layer = layer)
                }
            }
        }
        return stack
    }

    /**
     * True when the applied or redo history holds a layer change, so a reader must evaluate layer
     * semantics to reproduce [project]. Documents without one keep every pre-layer rule unchanged.
     */
    fun usesLayers(project: EditorProject): Boolean =
        project.kind == ProjectKind.PHOTO &&
            (project.photoEdits + project.redoEdits).any { it.kind == PhotoEditKind.LAYER }

    /**
     * True when the history uses anything beyond the first slice's single normal image layer: text
     * or paint layers, blend modes, masks, strokes, moves, reordering, several layers or a v3
     * effect.
     */
    fun usesLayersV2(project: EditorProject): Boolean {
        val changes = (project.photoEdits + project.redoEdits).mapNotNull { it.layer }
        if (changes.isEmpty()) return false
        val ids = changes.map { it.layer.id }.toSet()
        return ids.size > 1 ||
            changes.any { change ->
                change.op !in
                    setOf(
                        PhotoLayerOp.ADD,
                        PhotoLayerOp.OPACITY,
                        PhotoLayerOp.VISIBILITY,
                        PhotoLayerOp.REMOVE,
                    ) ||
                    change.layer.kind != PhotoLayerKind.IMAGE ||
                    change.layer.blend != PhotoBlendMode.NORMAL ||
                    change.layer.masked ||
                    usesEffects(change)
            }
    }

    /**
     * True when the history uses a per-layer filter or transform, or duplicates a layer, which only
     * a layers-v3 reader evaluates. Every such document also uses layers v2.
     */
    fun usesLayersV3(project: EditorProject): Boolean =
        (project.photoEdits + project.redoEdits).any { edit ->
            edit.layer?.let(::usesEffects) == true
        }

    private fun usesEffects(change: PhotoLayerEdit): Boolean =
        change.op in setOf(PhotoLayerOp.FILTER, PhotoLayerOp.TRANSFORM, PhotoLayerOp.DUPLICATE) ||
            change.layer.filters.isNotEmpty() ||
            !change.layer.transform.isIdentity

    /** A duplicate's record: a paint layer covers the photo, so its copy keeps the position. */
    internal fun duplicateRecord(source: PhotoLayer, newId: String, x: Int, y: Int): PhotoLayer =
        if (source.kind == PhotoLayerKind.PAINT) source.copy(id = newId)
        else source.copy(id = newId, x = x, y = y)

    /**
     * Document rules, run by [EditorProject.validate] for documents that use layers: the full
     * applied + redo history folds (so Redo cannot fail), every non-base asset is a layer image
     * named by that history, and the count stays bounded.
     */
    internal fun requireRules(project: EditorProject) {
        if (!usesLayers(project)) return
        val history = project.photoEdits + project.redoEdits.asReversed()
        live(project, history)
        val named = namedImages(project)
        val layerAssets = project.assets.drop(1)
        require(layerAssets.all { it.id in named }) {
            "A layer image is not used by the photo's history"
        }
        require(layerAssets.size <= MAX_LAYER_ASSETS) {
            "This photo keeps more than $MAX_LAYER_ASSETS layer images"
        }
    }

    /**
     * Drops the layer images that [before]'s history named but [after]'s no longer does (its redo
     * entries were discarded), so a saved or shared project never carries an image its history
     * cannot reach. Assets no layer entry ever named are never touched.
     */
    internal fun withoutDroppedImages(before: EditorProject, after: EditorProject): EditorProject {
        val dropped =
            namedImages(before) - namedImages(after) - setOfNotNull(after.assets.firstOrNull()?.id)
        return if (dropped.isEmpty()) after
        else after.copy(assets = after.assets.filter { it.id !in dropped })
    }

    private fun namedImages(project: EditorProject): Set<String> =
        (project.photoEdits + project.redoEdits).mapNotNull { it.layer?.layer?.assetId }.toSet()

    private fun layerChanged() = IllegalArgumentException("The layer changed or was removed")
}

/** Live layers above the base, bottom to top. */
fun EditorProject.photoLayers(): List<PhotoLayer> = PhotoLayers.stack(this, photoEdits)

/** Live layers with their strokes, bottom to top. */
fun EditorProject.livePhotoLayers(): List<LiveLayer> = PhotoLayers.live(this, photoEdits)

/** Applied history entries that change the base image. Layer changes never alter base pixels. */
fun EditorProject.basePhotoEdits(): List<PhotoEdit> = photoEdits.filter {
    it.kind != PhotoEditKind.LAYER
}

fun EditorProject.addPhotoLayer(asset: ProjectAsset, layer: PhotoLayer): EditorProject {
    require(kind == ProjectKind.PHOTO && assets.isNotEmpty()) { "Layers need a photo project" }
    require(layer.kind == PhotoLayerKind.IMAGE) { "Only an image layer brings its own image" }
    require(asset.id == layer.assetId && asset.kind == AssetKind.PHOTO) {
        "A layer needs its own photo image"
    }
    require(asset.id != assets.first().id) { "The base photo cannot also be a layer" }
    val existing = assets.firstOrNull { it.id == asset.id }
    require(existing == null || existing == asset) { "Another asset already uses this ID" }
    requireRoom()
    val withImage = if (existing == null) copy(assets = assets + asset) else this
    return withImage.addPhotoEdit(layerEdit(PhotoLayerOp.ADD, layer))
}

/** Adds a TEXT or PAINT layer, which needs no copied image. */
fun EditorProject.addGeneratedPhotoLayer(layer: PhotoLayer): EditorProject {
    require(kind == ProjectKind.PHOTO && assets.isNotEmpty()) { "Layers need a photo project" }
    require(layer.kind != PhotoLayerKind.IMAGE) { "An image layer needs its copied image" }
    requireRoom()
    return addPhotoEdit(layerEdit(PhotoLayerOp.ADD, layer))
}

private fun EditorProject.requireRoom() =
    require(photoLayers().size < PhotoLayers.MAX_LAYERS) {
        "This photo already has ${PhotoLayers.MAX_LAYERS} layers; remove one first"
    }

fun EditorProject.setPhotoLayerOpacity(
    layerId: String,
    fromPercent: Int,
    toPercent: Int,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.opacityPercent == fromPercent) { "The layer opacity changed; review it again" }
    require(toPercent in 0..100 && toPercent != fromPercent) {
        "Choose a different opacity from 0 to 100 percent"
    }
    return addPhotoEdit(layerEdit(PhotoLayerOp.OPACITY, current.copy(opacityPercent = toPercent)))
}

fun EditorProject.setPhotoLayerVisibility(
    layerId: String,
    fromVisible: Boolean,
    toVisible: Boolean,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.visible == fromVisible) { "The layer visibility changed; review it again" }
    require(toVisible != fromVisible) { "The layer already has this visibility" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.VISIBILITY, current.copy(visible = toVisible)))
}

fun EditorProject.removePhotoLayer(layer: PhotoLayer): EditorProject {
    require(liveLayer(layer.id) == layer) { "The layer changed; review it again" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.REMOVE, layer))
}

fun EditorProject.movePhotoLayer(
    layerId: String,
    fromX: Int,
    fromY: Int,
    toX: Int,
    toY: Int,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.x == fromX && current.y == fromY) { "The layer moved; review it again" }
    require(current.kind != PhotoLayerKind.PAINT) {
        "A paint layer covers the photo and does not move"
    }
    require(toX != fromX || toY != fromY) { "Choose a different position" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.MOVE, current.copy(x = toX, y = toY)))
}

fun EditorProject.setPhotoLayerBlend(
    layerId: String,
    from: PhotoBlendMode,
    to: PhotoBlendMode,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.blend == from) { "The blend mode changed; review it again" }
    require(to != from) { "The layer already uses this blend mode" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.BLEND, current.copy(blend = to)))
}

/** Moves a layer to bottom-first position [toIndex]. */
fun EditorProject.reorderPhotoLayer(layerId: String, fromIndex: Int, toIndex: Int): EditorProject {
    val layers = photoLayers()
    val index = layers.indexOfFirst { it.id == layerId }
    require(index >= 0 && index == fromIndex) { "The layer order changed; review it again" }
    require(toIndex in layers.indices && toIndex != fromIndex) { "Choose a different position" }
    return addPhotoEdit(
        PhotoEdit(
            PhotoEditKind.LAYER,
            layer = PhotoLayerEdit(PhotoLayerOp.REORDER, layers[index], index = toIndex),
        )
    )
}

fun EditorProject.setPhotoLayerMask(layerId: String, masked: Boolean): EditorProject {
    val current = liveLayer(layerId)
    require(current.masked != masked) {
        if (masked) "The layer already has a mask" else "The layer has no mask"
    }
    return addPhotoEdit(layerEdit(PhotoLayerOp.MASK, current.copy(masked = masked)))
}

fun EditorProject.addLayerStroke(layerId: String, stroke: LayerStroke): EditorProject {
    val current = liveLayer(layerId)
    return addPhotoEdit(
        PhotoEdit(
            PhotoEditKind.LAYER,
            layer = PhotoLayerEdit(PhotoLayerOp.STROKE, current, stroke = stroke),
        )
    )
}

fun EditorProject.setPhotoLayerText(
    layerId: String,
    from: PhotoTextStyle,
    to: PhotoTextStyle,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.kind == PhotoLayerKind.TEXT && current.text == from) {
        "The text changed; review it again"
    }
    require(to != from) { "The text is unchanged" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.TEXT, current.copy(text = to)))
}

/** Replaces the layer's [from] filters with [to]; an empty [to] clears them. */
fun EditorProject.setPhotoLayerFilters(
    layerId: String,
    from: List<PhotoLayerFilter>,
    to: List<PhotoLayerFilter>,
): EditorProject {
    val current = liveLayer(layerId)
    require(current.filters == from) { "The layer filters changed; review them again" }
    require(to != from) { "The layer already has these filters" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.FILTER, current.copy(filters = to)))
}

/** Sets [kind] to the absolute [amount], or removes that filter when [amount] is null. */
fun EditorProject.setPhotoLayerFilter(
    layerId: String,
    kind: PhotoFilterKind,
    amount: Int? = null,
): EditorProject {
    val filters = liveLayer(layerId).filters
    require(filters.firstOrNull { it.kind == kind }?.amount != amount) {
        if (amount == null) "The layer has no ${kind.name.lowercase()} filter"
        else "The layer already has this ${kind.name.lowercase()} amount"
    }
    return setPhotoLayerFilters(layerId, filters, filters.withFilter(kind, amount))
}

fun EditorProject.clearPhotoLayerFilters(layerId: String): EditorProject {
    val filters = liveLayer(layerId).filters
    require(filters.isNotEmpty()) { "The layer has no filters" }
    return setPhotoLayerFilters(layerId, filters, emptyList())
}

fun EditorProject.setPhotoLayerTransform(
    layerId: String,
    transform: PhotoLayerTransform,
): EditorProject = setPhotoLayerTransform(layerId, liveLayer(layerId).transform, transform)

fun EditorProject.setPhotoLayerTransform(
    layerId: String,
    from: PhotoLayerTransform,
    to: PhotoLayerTransform,
): EditorProject {
    val current = liveEntry(layerId)
    require(current.layer.transform == from) { "The layer transform changed; review it again" }
    require(current.layer.kind != PhotoLayerKind.PAINT) {
        "A paint layer covers the photo and cannot be transformed"
    }
    require(current.maskStrokes.isEmpty()) { "Transform a layer before painting its mask" }
    require(to != from) { "The layer already has this transform" }
    return addPhotoEdit(layerEdit(PhotoLayerOp.TRANSFORM, current.layer.copy(transform = to)))
}

/**
 * Copies [sourceId] with its strokes to [newId], directly above it at ([x], [y]); an image copy
 * shares the source's image. A paint layer covers the photo, so its copy keeps the source position.
 */
fun EditorProject.duplicatePhotoLayer(
    sourceId: String,
    newId: String,
    x: Int,
    y: Int,
): EditorProject {
    val source = liveLayer(sourceId)
    requireRoom()
    return addPhotoEdit(
        PhotoEdit(
            PhotoEditKind.LAYER,
            layer =
                PhotoLayerEdit(
                    PhotoLayerOp.DUPLICATE,
                    PhotoLayers.duplicateRecord(source, newId, x, y),
                    sourceId = sourceId,
                ),
        )
    )
}

private fun EditorProject.liveEntry(layerId: String): LiveLayer {
    require(kind == ProjectKind.PHOTO) { "Layers need a photo project" }
    return livePhotoLayers().firstOrNull { it.layer.id == layerId }
        ?: throw IllegalArgumentException("The layer changed or was removed")
}

private fun EditorProject.liveLayer(layerId: String): PhotoLayer = liveEntry(layerId).layer

private fun layerEdit(op: PhotoLayerOp, layer: PhotoLayer) =
    PhotoEdit(PhotoEditKind.LAYER, layer = PhotoLayerEdit(op, layer))

/**
 * A layer command's explicit inverse against the document it was applied to ([before]). Applying a
 * command and then its inverse restores the live layer stack; the ordinary `photo.undo` instead
 * pops the command's single history entry. Strokes have no inverse command; Undo removes them.
 */
interface PhotoLayerCommand {
    fun inverse(before: EditorProject): DocumentCommand
}

/** Adds [asset] (a copied local image) as a layer; the inverse removes exactly that record. */
@Serializable
@SerialName("photo.layer.add")
data class AddPhotoLayer(val asset: ProjectAsset, val layer: PhotoLayer) :
    DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.addPhotoLayer(asset, layer)

    override fun inverse(before: EditorProject): DocumentCommand = RemovePhotoLayer(layer)
}

/** Adds a text or paint layer; the inverse removes exactly that record. */
@Serializable
@SerialName("photo.layer.new")
data class AddGeneratedPhotoLayer(val layer: PhotoLayer) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.addGeneratedPhotoLayer(layer)

    override fun inverse(before: EditorProject): DocumentCommand = RemovePhotoLayer(layer)
}

@Serializable
@SerialName("photo.layer.opacity")
data class SetPhotoLayerOpacity(val layerId: String, val fromPercent: Int, val toPercent: Int) :
    DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerOpacity(layerId, fromPercent, toPercent)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerOpacity(layerId, toPercent, fromPercent)
}

@Serializable
@SerialName("photo.layer.visibility")
data class SetPhotoLayerVisibility(
    val layerId: String,
    val fromVisible: Boolean,
    val toVisible: Boolean,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerVisibility(layerId, fromVisible, toVisible)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerVisibility(layerId, toVisible, fromVisible)
}

/** Removes exactly [layer]; its image stays in the project while the history still names it. */
@Serializable
@SerialName("photo.layer.remove")
data class RemovePhotoLayer(val layer: PhotoLayer) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject = project.removePhotoLayer(layer)

    override fun inverse(before: EditorProject): DocumentCommand =
        if (layer.kind == PhotoLayerKind.IMAGE)
            AddPhotoLayer(
                before.assets.firstOrNull { it.id == layer.assetId }
                    ?: throw IllegalArgumentException(
                        "The layer image is no longer in the project"
                    ),
                layer,
            )
        else AddGeneratedPhotoLayer(layer)
}

@Serializable
@SerialName("photo.layer.move")
data class MovePhotoLayer(
    val layerId: String,
    val fromX: Int,
    val fromY: Int,
    val toX: Int,
    val toY: Int,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.movePhotoLayer(layerId, fromX, fromY, toX, toY)

    override fun inverse(before: EditorProject): DocumentCommand =
        MovePhotoLayer(layerId, toX, toY, fromX, fromY)
}

@Serializable
@SerialName("photo.layer.blend")
data class SetPhotoLayerBlend(
    val layerId: String,
    val from: PhotoBlendMode,
    val to: PhotoBlendMode,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerBlend(layerId, from, to)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerBlend(layerId, to, from)
}

@Serializable
@SerialName("photo.layer.reorder")
data class ReorderPhotoLayer(val layerId: String, val fromIndex: Int, val toIndex: Int) :
    DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.reorderPhotoLayer(layerId, fromIndex, toIndex)

    override fun inverse(before: EditorProject): DocumentCommand =
        ReorderPhotoLayer(layerId, toIndex, fromIndex)
}

@Serializable
@SerialName("photo.layer.mask")
data class SetPhotoLayerMask(val layerId: String, val masked: Boolean) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerMask(layerId, masked)
}

@Serializable
@SerialName("photo.layer.stroke")
data class AddLayerStroke(val layerId: String, val stroke: LayerStroke) : DocumentCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.addLayerStroke(layerId, stroke)
}

@Serializable
@SerialName("photo.layer.text")
data class SetPhotoLayerText(
    val layerId: String,
    val from: PhotoTextStyle,
    val to: PhotoTextStyle,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerText(layerId, from, to)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerText(layerId, to, from)
}

/** Replaces the layer's [from] filters with [to]; an empty [to] clears them. */
@Serializable
@SerialName("photo.layer.filter")
data class SetPhotoLayerFilters(
    val layerId: String,
    val from: List<PhotoLayerFilter>,
    val to: List<PhotoLayerFilter>,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerFilters(layerId, from, to)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerFilters(layerId, to, from)
}

@Serializable
@SerialName("photo.layer.transform")
data class SetPhotoLayerTransform(
    val layerId: String,
    val from: PhotoLayerTransform,
    val to: PhotoLayerTransform,
) : DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.setPhotoLayerTransform(layerId, from, to)

    override fun inverse(before: EditorProject): DocumentCommand =
        SetPhotoLayerTransform(layerId, to, from)
}

/** Copies [sourceId] to [newId] above it; the inverse removes exactly that copy. */
@Serializable
@SerialName("photo.layer.duplicate")
data class DuplicatePhotoLayer(val sourceId: String, val newId: String, val x: Int, val y: Int) :
    DocumentCommand, PhotoLayerCommand {
    override fun applyTo(project: EditorProject): EditorProject =
        project.duplicatePhotoLayer(sourceId, newId, x, y)

    override fun inverse(before: EditorProject): DocumentCommand {
        val source =
            before.photoLayers().firstOrNull { it.id == sourceId }
                ?: throw IllegalArgumentException("The layer changed or was removed")
        return RemovePhotoLayer(PhotoLayers.duplicateRecord(source, newId, x, y))
    }
}
