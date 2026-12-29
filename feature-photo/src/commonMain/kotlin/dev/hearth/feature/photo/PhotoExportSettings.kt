package dev.hearth.feature.photo

/** Encoders the Android host writes. The enum name is the stable saved-state identity. */
enum class PhotoExportFormat(val mimeType: String, val extension: String, val label: String) {
    JPEG("image/jpeg", "jpg", "JPEG"),
    PNG("image/png", "png", "PNG"),
    WEBP("image/webp", "webp", "WebP");

    /** JPEG and WebP take a 1..100 quality; PNG is always lossless. */
    val usesQuality: Boolean
        get() = this != PNG

    /** Hearth copies camera EXIF into JPEG and WebP only; its PNG carries no camera/GPS data. */
    val carriesCameraMetadata: Boolean
        get() = this != PNG

    /** JPEG has no alpha channel: transparent pixels are flattened onto opaque white. */
    val keepsTransparency: Boolean
        get() = this != JPEG

    companion object {
        /**
         * The system file chooser's suggested name carries the chosen format across process death.
         */
        fun forFileName(name: String): PhotoExportFormat? = entries.firstOrNull {
            name.endsWith(".${it.extension}", ignoreCase = true)
        }
    }
}

enum class PhotoExportSize {
    FULL,
    LONG_EDGE_2048,
    CUSTOM,
}

/** One complete export choice. It is frozen with the document before the destination picker. */
data class PhotoExportSettings(
    val format: PhotoExportFormat = PhotoExportFormat.JPEG,
    val quality: Int = DEFAULT_QUALITY,
    val size: PhotoExportSize = PhotoExportSize.FULL,
    val customLongEdge: Int = PRESET_LONG_EDGE,
    val removeLocation: Boolean = true,
) {
    init {
        require(quality in 1..100) { "Export quality must be 1–100" }
        require(customLongEdge in MIN_LONG_EDGE..MAX_LONG_EDGE) {
            "Custom long edge must be $MIN_LONG_EDGE–$MAX_LONG_EDGE px"
        }
    }

    /** The long edge this choice asks for, or null for Full size. */
    val requestedLongEdge: Int?
        get() =
            when (size) {
                PhotoExportSize.FULL -> null
                PhotoExportSize.LONG_EDGE_2048 -> PRESET_LONG_EDGE
                PhotoExportSize.CUSTOM -> customLongEdge
            }

    /** Quality that actually reaches the encoder; PNG ignores it. */
    val effectiveQuality: Int
        get() = if (format.usesQuality) quality else 100

    fun target(sourceWidth: Int, sourceHeight: Int): PhotoExportTarget =
        photoExportTarget(sourceWidth, sourceHeight, requestedLongEdge)

    fun encode(): ArrayList<String> =
        arrayListOf(
            ENCODING_VERSION,
            format.name,
            quality.toString(),
            size.name,
            customLongEdge.toString(),
            removeLocation.toString(),
        )

    companion object {
        const val DEFAULT_QUALITY = 92
        const val PRESET_LONG_EDGE = 2048
        const val MIN_LONG_EDGE = 16
        const val MAX_LONG_EDGE = 16_384
        const val MAX_PIXELS = 12_000_000L
        private const val ENCODING_VERSION = "photo-export-1"

        /** What the export wrote before choices existed: full-size lossless PNG, no metadata. */
        val LEGACY_PNG = PhotoExportSettings(format = PhotoExportFormat.PNG)

        /** Returns null for anything this version did not write; never guesses a format. */
        fun decode(value: List<*>?): PhotoExportSettings? {
            if (value == null || value.size != 6 || value.any { it !is String }) return null
            val fields = value.map { it as String }
            if (fields[0] != ENCODING_VERSION) return null
            val format = PhotoExportFormat.entries.firstOrNull { it.name == fields[1] }
            val size = PhotoExportSize.entries.firstOrNull { it.name == fields[3] }
            val quality = fields[2].toIntOrNull()
            val longEdge = fields[4].toIntOrNull()
            val removeLocation = fields[5].toBooleanStrictOrNull()
            if (
                format == null ||
                    size == null ||
                    quality == null ||
                    quality !in 1..100 ||
                    longEdge == null ||
                    longEdge !in MIN_LONG_EDGE..MAX_LONG_EDGE ||
                    removeLocation == null
            )
                return null
            return PhotoExportSettings(format, quality, size, longEdge, removeLocation)
        }
    }
}

/** Exact output pixels for one export choice, or why that choice cannot be exported. */
sealed interface PhotoExportTarget {
    data class Pixels(
        val width: Int,
        val height: Int,
        /** True when output is smaller than the rendered photo. */
        val downscaled: Boolean,
        /** Null for Full size; otherwise the long edge that was asked for. */
        val requestedLongEdge: Int?,
    ) : PhotoExportTarget {
        /** A long-edge choice at or above the photo's own long edge keeps full size. */
        val keptFullSize: Boolean
            get() = requestedLongEdge != null && !downscaled
    }

    data class Invalid(val problem: Problem) : PhotoExportTarget

    enum class Problem {
        EMPTY_SOURCE,
        LONG_EDGE_OUT_OF_RANGE,
        TOO_MANY_PIXELS,
    }
}

/**
 * Aspect-locked long-edge sizing that never upscales. The short edge rounds half up and is at least
 * 1 px. Any result above 16,384 px per side or 12,000,000 px in total is refused.
 */
fun photoExportTarget(
    sourceWidth: Int,
    sourceHeight: Int,
    requestedLongEdge: Int?,
): PhotoExportTarget {
    if (sourceWidth <= 0 || sourceHeight <= 0)
        return PhotoExportTarget.Invalid(PhotoExportTarget.Problem.EMPTY_SOURCE)
    if (
        requestedLongEdge != null &&
            requestedLongEdge !in
                PhotoExportSettings.MIN_LONG_EDGE..PhotoExportSettings.MAX_LONG_EDGE
    )
        return PhotoExportTarget.Invalid(PhotoExportTarget.Problem.LONG_EDGE_OUT_OF_RANGE)
    val long = maxOf(sourceWidth, sourceHeight)
    val short = minOf(sourceWidth, sourceHeight)
    val width: Int
    val height: Int
    if (requestedLongEdge == null || requestedLongEdge >= long) {
        width = sourceWidth
        height = sourceHeight
    } else {
        val scaledShort =
            ((short.toLong() * requestedLongEdge + long / 2) / long).coerceAtLeast(1L).toInt()
        if (sourceWidth >= sourceHeight) {
            width = requestedLongEdge
            height = scaledShort
        } else {
            width = scaledShort
            height = requestedLongEdge
        }
    }
    if (
        width > PhotoExportSettings.MAX_LONG_EDGE ||
            height > PhotoExportSettings.MAX_LONG_EDGE ||
            width.toLong() * height > PhotoExportSettings.MAX_PIXELS
    )
        return PhotoExportTarget.Invalid(PhotoExportTarget.Problem.TOO_MANY_PIXELS)
    return PhotoExportTarget.Pixels(
        width,
        height,
        downscaled = width != sourceWidth || height != sourceHeight,
        requestedLongEdge = requestedLongEdge,
    )
}

/**
 * A size the host measured by encoding these exact pixels once; [bytes] is null while it is still
 * being measured. It excludes the few hundred bytes of copied camera metadata.
 */
data class PhotoExportEstimate(
    val format: PhotoExportFormat,
    val quality: Int,
    val width: Int,
    val height: Int,
    val bytes: Long?,
) {
    init {
        require(bytes == null || bytes > 0)
    }

    fun matches(settings: PhotoExportSettings, target: PhotoExportTarget.Pixels): Boolean =
        format == settings.format &&
            quality == settings.effectiveQuality &&
            width == target.width &&
            height == target.height

    companion object {
        fun pending(settings: PhotoExportSettings, target: PhotoExportTarget.Pixels) =
            PhotoExportEstimate(
                settings.format,
                settings.effectiveQuality,
                target.width,
                target.height,
                null,
            )
    }
}

/** Decimal (SI) units, like Android's file sizes: "3.8 MB", "412 KB", "900 B". */
fun formatPhotoExportBytes(
    bytes: Long,
    mb: String = "MB",
    kb: String = "KB",
    b: String = "B",
): String {
    require(bytes >= 0)
    return when {
        bytes >= 999_500L -> {
            val tenths = (bytes + 50_000L) / 100_000L
            "${tenths / 10}.${tenths % 10} $mb"
        }
        bytes >= 1_000L -> "${(bytes + 500L) / 1_000L} $kb"
        else -> "$bytes $b"
    }
}
