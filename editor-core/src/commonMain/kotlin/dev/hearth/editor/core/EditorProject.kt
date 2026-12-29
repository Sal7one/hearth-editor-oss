package dev.hearth.editor.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val PROJECT_SCHEMA = 1

@Serializable
enum class ProjectKind {
    PHOTO,
    VIDEO,
}

@Serializable
enum class AssetKind {
    PHOTO,
    VIDEO,
    AUDIO,
}

@Serializable
enum class PhotoEditKind {
    CROP,
    ROTATE_90,
    ROTATE_180,
    ROTATE_270,
    FLIP_HORIZONTAL,
    FLIP_VERTICAL,
    GRAYSCALE,
    RESIZE,
    /** A layer change carried in [PhotoEdit.layer]; it never alters base pixels (PhotoLayer.kt). */
    LAYER,
    /** Cancels earlier grayscale selections without removing crop, resize or layer history. */
    GRAYSCALE_OFF,
    /** Relative exposure in [PhotoEdit.amount] hundredths of a stop (PhotoAdjust.kt). */
    EXPOSURE,
    /** Relative contrast in [PhotoEdit.amount] percent around mid-grey (PhotoAdjust.kt). */
    CONTRAST,
    /** Relative highlight tone in [PhotoEdit.amount] percent (PhotoAdjust.kt). */
    HIGHLIGHTS,
    /** Relative shadow tone in [PhotoEdit.amount] percent (PhotoAdjust.kt). */
    SHADOWS,
    /**
     * Relative saturation in [PhotoEdit.amount] percent around each pixel's luma (PhotoAdjust.kt).
     */
    SATURATION,
    /**
     * Small-angle rotation by [PhotoEdit.amount] centidegrees (clockwise positive), rendered to the
     * saved no-corner [PhotoEdit.width] x [PhotoEdit.height] (PhotoAdjust.kt).
     */
    STRAIGHTEN,
    /** Relative hue rotation in [PhotoEdit.amount] degrees; native filter 6 (PhotoAdjust.kt). */
    HUE,
    /** Relative sepia strength in [PhotoEdit.amount] percent; native filter 7 (PhotoAdjust.kt). */
    SEPIA,
    /**
     * Relative inversion strength in [PhotoEdit.amount] percent; native filter 8 (PhotoAdjust.kt).
     */
    INVERT,
    /** Relative blur strength in [PhotoEdit.amount] percent; native filter 10 (PhotoAdjust.kt). */
    BLUR,
    /**
     * Relative sharpen strength in [PhotoEdit.amount] percent; native filter 11 (PhotoAdjust.kt).
     */
    SHARPEN,
}

@Serializable
enum class TrackKind {
    VIDEO,
    IMAGE,
    AUDIO,
    TEXT,
    CAPTION,
}

/** Persisted resize v1 is bilinear, clamp-edge, premultiplied-alpha RGBA8888 sRGB. */
@Serializable
data class PhotoResizePolicy(
    val version: Int = 1,
    val filter: Int = 1,
    val edge: Int = 1,
    val alpha: Int = 1,
) {
    init {
        require(version == 1 && filter == 1 && edge == 1 && alpha == 1) {
            "Unsupported photo resize policy"
        }
    }
}

@Serializable
data class PhotoEdit(
    val kind: PhotoEditKind,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val resizePolicy: PhotoResizePolicy? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val layer: PhotoLayerEdit? = null,
    /**
     * Amount of a tone, filter or STRAIGHTEN edit (PhotoAdjust.kt); absent for every other kind.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val amount: Int? = null,
) {
    init {
        PhotoAdjustments.requireAmount(this)
        if (kind == PhotoEditKind.LAYER) {
            require(x == 0 && y == 0 && width == 0 && height == 0 && layer != null) {
                "Invalid photo layer change"
            }
        } else require(layer == null) { "Only a layer change carries a layer" }
        if (kind == PhotoEditKind.CROP) require(x >= 0 && y >= 0 && width > 0 && height > 0)
        if (kind == PhotoEditKind.RESIZE) {
            require(
                x == 0 &&
                    y == 0 &&
                    width in 1..16_384 &&
                    height in 1..16_384 &&
                    width.toLong() * height <= 12_000_000L &&
                    resizePolicy != null
            ) {
                "Invalid photo resize"
            }
        } else require(resizePolicy == null) { "Only resize carries a resize policy" }
        if (kind == PhotoEditKind.GRAYSCALE_OFF)
            require(x == 0 && y == 0 && width == 0 && height == 0) {
                "A filter choice cannot carry geometry"
            }
    }
}

/**
 * A still that was rendered from a photo project ([photoProjectId]) whose saved document had
 * revision hash [photoRevision]. The video keeps its own copy; when the photo project changes the
 * editor offers to render and replace it, and only an explicit confirmation does so.
 */
@Serializable
data class PhotoLinkRef(val photoProjectId: String, val photoRevision: String) {
    init {
        require(photoProjectId.isNotBlank() && photoProjectId.length <= 128) {
            "Invalid linked photo"
        }
        require(photoRevision.length in 1..128 && photoRevision.all { it.isLetterOrDigit() }) {
            "Invalid linked photo revision"
        }
    }
}

/** Paths are relative project assets, never Android content URIs or network URLs. */
@Serializable
data class ProjectAsset(
    val id: String,
    val kind: AssetKind,
    val relativePath: String,
    val displayName: String,
    /** Set only for a PHOTO still rendered from a linked photo project (P06). */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val linkedPhoto: PhotoLinkRef? = null,
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(
            relativePath.isNotBlank() &&
                !relativePath.startsWith('/') &&
                '\\' !in relativePath &&
                ':' !in relativePath &&
                relativePath.split('/').none { it == ".." || it == "." || it.isEmpty() }
        )
    }
}

@Serializable
data class TimelineClip(
    val id: String,
    val assetId: String,
    val startUs: Long,
    val inUs: Long,
    val outUs: Long,
) {
    init {
        require(
            id.isNotBlank() && assetId.isNotBlank() && startUs >= 0 && inUs >= 0 && outUs > inUs
        )
    }

    val durationUs: Long
        get() = outUs - inUs
}

@Serializable
data class TimelineTrack(
    val id: String,
    val kind: TrackKind,
    val clips: List<TimelineClip> = emptyList(),
    val muted: Boolean = false,
    val locked: Boolean = false,
) {
    init {
        require(id.isNotBlank())
    }
}

@Serializable
data class EditorProject(
    val schemaVersion: Int = PROJECT_SCHEMA,
    val id: String,
    val title: String,
    val kind: ProjectKind,
    val assets: List<ProjectAsset> = emptyList(),
    val photoEdits: List<PhotoEdit> = emptyList(),
    val redoEdits: List<PhotoEdit> = emptyList(),
    val tracks: List<TimelineTrack> = emptyList(),
    /** Bounded saved timeline undo/redo; absent from unchanged legacy documents. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val videoHistory: VideoHistoryState? = null,
    /** Applied photo history partitions; absent means legacy one-edit Undo. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val photoUndoGroups: List<Int>? = null,
    /** Redo history partitions, in stack order; present together with [photoUndoGroups]. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val photoRedoGroups: List<Int>? = null,
) {
    init {
        require(id.isNotBlank() && title.isNotBlank() && schemaVersion == PROJECT_SCHEMA)
    }

    fun validate(): EditorProject {
        require(assets.map { it.id }.distinct().size == assets.size)
        require(tracks.map { it.id }.distinct().size == tracks.size)
        val assetIds = assets.map { it.id }.toSet()
        for (track in tracks) {
            require(track.clips.map { it.id }.distinct().size == track.clips.size)
            require(track.clips.all { it.assetId in assetIds })
        }
        require(kind == ProjectKind.PHOTO || (photoEdits.isEmpty() && redoEdits.isEmpty()))
        PhotoLayers.requireRules(this)
        PhotoEditGroups.requireRules(this)
        VideoHistory.requireRules(this)
        return this
    }

    fun addPhotoEdit(edit: PhotoEdit): EditorProject {
        return PhotoEditGroups.add(this, listOf(edit), grouped = false)
    }

    fun undoPhotoEdit(): EditorProject {
        return PhotoEditGroups.undo(this)
    }

    fun redoPhotoEdit(): EditorProject {
        return PhotoEditGroups.redo(this)
    }
}

object ProjectCodec {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = false
    }

    fun encode(project: EditorProject): String =
        json.encodeToString(EditorProject.serializer(), project.validate())

    fun decode(text: String): EditorProject =
        json.decodeFromString(EditorProject.serializer(), text).validate()
}
