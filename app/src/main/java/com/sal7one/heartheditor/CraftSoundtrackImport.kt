package com.sal7one.heartheditor

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File

/**
 * Call on the IO dispatcher with a fresh project copy, before handing it to FilmCraft.
 * The picker MIME is advisory. FilmCraft reserves one free lane for a soundtrack, so
 * another stream could overwrite the next lane or route the import to V1.
 */
internal fun validateCopiedSoundtrack(
    copy: File,
    trackTypes: (File) -> List<String?> = ::soundtrackTrackTypes,
) {
    var accepted = false
    try {
        val types = try {
            trackTypes(copy)
        } catch (failure: java.io.IOException) {
            throw IllegalArgumentException("Android could not read this soundtrack. Choose another audio file.", failure)
        }
        val mime = types.singleOrNull()
        require(mime != null && mime.startsWith("audio/", ignoreCase = true) && mime.substringAfter('/').isNotBlank()) {
            "Choose an audio file with one audio track and no other tracks."
        }
        accepted = true
    } finally {
        if (!accepted) copy.delete()
    }
}

/** Read container metadata only. No tracks are selected and no samples are read. */
private fun soundtrackTrackTypes(copy: File): List<String?> {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(copy.absolutePath)
        return List(extractor.trackCount) { index ->
            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
        }
    } finally {
        extractor.release()
    }
}
