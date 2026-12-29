package dev.hearth.editor.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** `.hearthproj` format 1 constants; see docs/portable-project-format.md sections 4–9. */
object ProjectBundleFormat {
    const val MIMETYPE = "application/x-hearth-project"
    const val FORMAT = "hearthproj"
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val DOCUMENT = "document.json"
    const val THUMBNAIL = "previews/thumbnail.png"
    const val MERGED = "previews/merged.png"

    const val MAX_ENTRIES = 256
    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_PHOTO_BYTES = 256L * 1024 * 1024
    const val MAX_PREVIEW_BYTES = 64L * 1024 * 1024
    const val MAX_THUMBNAIL_EDGE = 256
    const val MAX_TOTAL_BYTES = 3L * 1024 * 1024 * 1024
    const val MAX_DEFLATE_RATIO = 200

    const val CAPABILITY_DOCUMENT = "document.schema.2"
    const val CAPABILITY_PHOTO_EDIT = "photo.edit.v1"
    const val CAPABILITY_PHOTO_RESIZE = "photo.resize.v1"
    const val CAPABILITY_VIDEO_TRIM = "video.trim.single.v1"
    const val CAPABILITY_TIMELINE_AUDIO = "timeline.audio.a1.v1"
    /** V1 with more than one clip or a held still; no reader evaluates it yet. */
    const val CAPABILITY_TIMELINE_SEQUENCE = "timeline.sequence.v1"
    /** Bounded undo/redo snapshots whose assets remain reachable until their history expires. */
    const val CAPABILITY_VIDEO_HISTORY = "video.history.v1"
    /** One source-over raster layer above the base photo; see PhotoLayer.kt. */
    const val CAPABILITY_PHOTO_LAYERS = "photo.layers.v1"
    /** Several/text/paint layers, blend modes, masks, strokes, moves or reordering. */
    const val CAPABILITY_PHOTO_LAYERS_V2 = "photo.layers.v2"
    /** Per-layer filters, a per-layer transform or duplicated layers; see PhotoLayerEffects.kt. */
    const val CAPABILITY_PHOTO_LAYERS_V3 = "photo.layers.v3"
    const val CAPABILITY_PHOTO_FILTER_CHOICE = "photo.filter-choice.v1"
    /** Relative exposure/contrast LUT edits; see PhotoAdjust.kt and hearth_photo_adjust. */
    const val CAPABILITY_PHOTO_ADJUST = "photo.adjust.v1"
    /** Relative hue, sepia, invert, blur and sharpen base edits; see PhotoAdjust.kt. */
    const val CAPABILITY_PHOTO_FILTERS = "photo.filters.v1"
    /** Small-angle rotation rendered to a saved no-corner size; see hearth_photo_straighten. */
    const val CAPABILITY_PHOTO_STRAIGHTEN = "photo.straighten.v1"
    /** Persisted compound photo Undo/Redo partitions; see PhotoEditBatch.kt. */
    const val CAPABILITY_PHOTO_UNDO_GROUPS = "photo.undo-groups.v1"
    /**
     * Groups with 9–16 edits; older readers must refuse instead of losing transaction semantics.
     */
    const val CAPABILITY_PHOTO_UNDO_GROUPS_V2 = "photo.undo-groups.v2"

    /** What a format-1 reader in this build can evaluate. */
    val READABLE_CAPABILITIES =
        setOf(
            CAPABILITY_DOCUMENT,
            CAPABILITY_VIDEO_HISTORY,
            CAPABILITY_PHOTO_EDIT,
            CAPABILITY_PHOTO_RESIZE,
            CAPABILITY_PHOTO_LAYERS,
            CAPABILITY_PHOTO_LAYERS_V2,
            CAPABILITY_PHOTO_LAYERS_V3,
            CAPABILITY_PHOTO_FILTER_CHOICE,
            CAPABILITY_PHOTO_ADJUST,
            CAPABILITY_PHOTO_FILTERS,
            CAPABILITY_PHOTO_STRAIGHTEN,
            CAPABILITY_PHOTO_UNDO_GROUPS,
            CAPABILITY_PHOTO_UNDO_GROUPS_V2,
        )
}

@Serializable data class BundleWriter(val app: String, val version: String)

@Serializable data class BundleProject(val id: String, val revision: Long, val kind: ProjectKind)

@Serializable
data class BundleDocument(
    val path: String,
    val schemaVersion: Int,
    val bytes: Long,
    val sha256: String,
)

@Serializable
data class BundlePayload(
    val path: String,
    val bytes: Long,
    val sha256: String,
    val mediaType: String,
)

/** Probe results a reader re-checks; `color` is "unspecified", "srgb" or "icc:<sha256>". */
@Serializable
data class BundleMedia(
    val width: Int,
    val height: Int,
    val orientation: Int = 1,
    val color: String = "unspecified",
)

@Serializable
data class BundleAsset(
    val assetId: String,
    val kind: AssetKind,
    val payload: String,
    val media: BundleMedia,
)

@Serializable
data class BundlePreview(
    val role: String,
    val path: String,
    val bytes: Long,
    val sha256: String,
    val width: Int,
    val height: Int,
)

@Serializable data class BundleProvenance(val exportedFrom: String, val exportedRevision: Long)

/** `manifest.json`. Field order is the canonical encoding order. */
@Serializable
data class ProjectBundleManifest(
    val format: String,
    val formatVersion: Int,
    val minReaderVersion: Int,
    val writer: BundleWriter,
    val project: BundleProject,
    val document: BundleDocument,
    val requiredCapabilities: List<String>,
    val optionalCapabilities: List<String>,
    val payloads: List<BundlePayload>,
    val assets: List<BundleAsset>,
    val previews: List<BundlePreview>,
    val provenance: BundleProvenance? = null,
    val extensions: JsonObject = JsonObject(emptyMap()),
)

/** A structurally invalid bundle. [reason] is shown to the person importing it. */
class BundleFormatException(val reason: String) : IllegalArgumentException(reason)
