package dev.hearth.core.automation

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Match the reviewed selections in CraftExportPanel. A writer still has to resolve the
// document and codec on the device. No provider supplies a path, destination or command.
private val photoExports = mapOf(
    "png" to "PNG",
    "jpg" to "JPEG",
    "webp" to "WebP",
    "tiff" to "TIFF",
    "psd" to "Layered PSD",
    "psb" to "Layered PSB",
    "ora" to "OpenRaster",
    "pdf" to "PDF",
    "pcraft" to "Editable PhotoCraft document",
)

private val videoExports = mapOf(
    "original" to "H.264 · source size",
    "share" to "H.264 · 720p 30 fps",
    "full_hd" to "H.264 · 1080p 30 fps",
    "compact" to "HEVC · 1080p 30 fps",
    "master" to "ProRes · source size",
    "gif" to "Silent GIF · 480p 12 fps",
    "audio" to "WAV audio",
    "format_h264" to "H.264 MP4",
    "format_hevc" to "HEVC MP4",
    "format_prores" to "ProRes MOV",
    "format_dnxhr" to "DNxHR MOV",
    "format_apv" to "APV MOV",
    "format_mjpeg" to "Motion JPEG MOV",
    "format_mxf-op1a" to "MXF OP1a",
    "format_gif" to "GIF",
    "format_wav" to "WAV",
    "format_aiff" to "AIFF",
    "format_aac" to "AAC",
    "format_flac" to "FLAC",
)

internal fun workshopExportOptions(photo: Boolean) = if (photo) photoExports else videoExports

internal fun String.validHandoffTarget() =
    length in 1..128 && none { it.isWhitespace() || it.isISOControl() }

/**
 * Only a live, idle document can offer the user playback or delivery. The target is a
 * private receipt for the current session and revision. The app rechecks it on each tap.
 */
internal class WorkshopHandoff private constructor(val target: String, val duration: Double?) {
    companion object {
        fun from(photo: Boolean, context: JsonObject): WorkshopHandoff? {
            val snapshot = context["_tools"] as? JsonObject ?: return null
            // A dedicated handoff receipt can outlive selection-specific menu availability.
            // A malformed receipt must not silently fall back to a different target.
            val binding = snapshot["handoffTarget"] ?: snapshot["target"]
            val target = (binding as? JsonPrimitive)?.takeIf { it.isString }
                ?.content?.takeIf { it.validHandoffTarget() } ?: return null
            if (context["nativeReady"] != JsonPrimitive(true) ||
                context["busy"] != JsonPrimitive(false) ||
                context["previewBusy"] != JsonPrimitive(false) ||
                context["pendingReview"] != JsonPrimitive(false) ||
                context["hasDraft"] != JsonPrimitive(false)
            ) return null
            if (photo) return WorkshopHandoff(target, null)
            if (context["playing"] != JsonPrimitive(false)) return null
            val duration = (context["durationSeconds"] as? JsonPrimitive)?.takeUnless { it.isString }
                ?.doubleOrNull?.takeIf { WorkshopCards.validRange(0.0, it) } ?: return null
            return WorkshopHandoff(target, duration)
        }
    }
}
