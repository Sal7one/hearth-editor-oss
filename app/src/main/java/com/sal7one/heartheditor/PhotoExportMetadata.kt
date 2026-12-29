package com.sal7one.heartheditor

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException

/**
 * P05 metadata policy for JPEG and WebP exports (androidx ExifInterface 1.4.2 writes EXIF into
 * JPEG, PNG and WebP; Hearth deliberately keeps its PNG metadata-free). The export is a fresh
 * encode, so nothing reaches it except this allow-list: camera details from the original asset, GPS
 * only when location removal is off, and Orientation=1 because the pixels are already oriented.
 * Maker notes, thumbnails, XMP and serial numbers are never copied.
 */
internal object PhotoExportExif {
    val CAMERA_TAGS =
        listOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_LENS_MODEL,
        )

    /** GPS values that round-trip as ExifInterface text; copied only when location is kept. */
    val LOCATION_TAGS =
        listOf(
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_SPEED_REF,
            ExifInterface.TAG_GPS_SPEED,
            ExifInterface.TAG_GPS_TRACK_REF,
            ExifInterface.TAG_GPS_TRACK,
            ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
            ExifInterface.TAG_GPS_IMG_DIRECTION,
            ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
            ExifInterface.TAG_GPS_DEST_LATITUDE,
            ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
            ExifInterface.TAG_GPS_DEST_LONGITUDE,
            ExifInterface.TAG_GPS_DEST_BEARING_REF,
            ExifInterface.TAG_GPS_DEST_BEARING,
            ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
            ExifInterface.TAG_GPS_DEST_DISTANCE,
            ExifInterface.TAG_GPS_MAP_DATUM,
            ExifInterface.TAG_GPS_MEASURE_MODE,
            ExifInterface.TAG_GPS_DOP,
            ExifInterface.TAG_GPS_STATUS,
            ExifInterface.TAG_GPS_SATELLITES,
            ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
        )

    /** Every GPS tag ExifInterface knows; none may be present after a location-free export. */
    private val ALL_GPS_TAGS =
        LOCATION_TAGS +
            listOf(
                ExifInterface.TAG_GPS_VERSION_ID,
                ExifInterface.TAG_GPS_PROCESSING_METHOD,
                ExifInterface.TAG_GPS_AREA_INFORMATION,
                ExifInterface.TAG_GPS_DIFFERENTIAL,
            )

    const val ORIENTATION_NORMAL = "1"

    /**
     * Pure copy policy over the original's readable tag values. The result always ends with
     * Orientation=1 and never contains a tag outside [CAMERA_TAGS]/[LOCATION_TAGS].
     */
    fun plan(original: Map<String, String?>, removeLocation: Boolean): Map<String, String> {
        val planned = LinkedHashMap<String, String>()
        val allowed = if (removeLocation) CAMERA_TAGS else CAMERA_TAGS + LOCATION_TAGS
        for (tag in allowed) {
            val value = original[tag]?.trim()
            if (!value.isNullOrEmpty()) planned[tag] = value
        }
        planned[ExifInterface.TAG_ORIENTATION] = ORIENTATION_NORMAL
        return planned
    }

    /** Values of the allow-listed tags in [original]; an unreadable original has none. */
    fun read(original: File): Map<String, String> =
        try {
            val exif = ExifInterface(original)
            (CAMERA_TAGS + LOCATION_TAGS)
                .mapNotNull { tag -> exif.getAttribute(tag)?.let { tag to it } }
                .toMap()
        } catch (_: IOException) {
            emptyMap()
        }

    /**
     * Writes [plan] into the freshly encoded JPEG/WebP [target] and re-reads it: Orientation must
     * be 1, every accepted tag must be present and, when [removeLocation], no GPS tag may exist.
     */
    fun write(target: File, plan: Map<String, String>, removeLocation: Boolean): Written {
        val exif = ExifInterface(target)
        val accepted = LinkedHashMap<String, String>()
        for ((tag, value) in plan) {
            exif.setAttribute(tag, value)
            // ExifInterface drops malformed values (for example an invalid date) instead of
            // throwing; only what it accepted is promised and verified below.
            if (exif.getAttribute(tag) != null) accepted[tag] = value
        }
        check(ExifInterface.TAG_ORIENTATION in accepted) { "Cannot set the export orientation" }
        exif.saveAttributes()
        val written = ExifInterface(target)
        check(
            written.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) ==
                ExifInterface.ORIENTATION_NORMAL
        ) {
            "The export's orientation metadata could not be written"
        }
        val missing = accepted.keys.filter { written.getAttribute(it) == null }
        check(missing.isEmpty()) {
            "Camera metadata could not be written: ${missing.joinToString()}"
        }
        if (removeLocation)
            check(
                written.latLong == null && ALL_GPS_TAGS.none { written.getAttribute(it) != null }
            ) {
                "Location data remained in the export, so it was not saved"
            }
        return Written(
            cameraTags = accepted.keys.count { it in CAMERA_TAGS },
            locationTags = accepted.keys.count { it in LOCATION_TAGS },
        )
    }

    data class Written(val cameraTags: Int, val locationTags: Int)
}
