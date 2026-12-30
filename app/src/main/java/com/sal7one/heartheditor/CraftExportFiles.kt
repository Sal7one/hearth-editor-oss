package com.sal7one.heartheditor

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The review panel takes precedence over an older smart layer, for both SVG and PNG. */
internal fun craftCurrentSvg(preview: String?, activeLayer: String?): String =
    preview?.takeIf { it.isNotBlank() }
        ?: activeLayer?.takeIf { it.isNotBlank() }
        ?: error("Vectorize an image or select an SVG layer first.")

/** A short or mismatched render must never be offered to the document picker. */
internal fun checkCraftSvgExport(extension: String, length: Long, result: JsonObject?) {
    val format = (result?.get("format") as? JsonPrimitive)?.contentOrNull
    val bytes = (result?.get("bytes") as? JsonPrimitive)?.longOrNull
    check(format == extension && bytes == length && length > 0) {
        "The vector export is incomplete. Please export again."
    }
}

/** Keep the picker title a single filename, including on providers with a 255-byte limit. */
internal fun craftExportName(title: String, extension: String): String {
    val stem = title.substringBeforeLast('.')
        .map { if (it.isISOControl() || it in "/\\:*?\"<>|") ' ' else it }
        .joinToString("")
        .trim { it.isWhitespace() || it == '.' }
    val base = if (stem.endsWith(".$extension", ignoreCase = true)) stem.dropLast(extension.length + 1) else stem
    val safe = buildString {
        var offset = 0
        var bytes = 0
        while (offset < base.length) {
            val codePoint = base.codePointAt(offset)
            bytes += when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes > 200) break
            appendCodePoint(codePoint)
            offset += Character.charCount(codePoint)
        }
    }.trimEnd { it.isWhitespace() || it == '.' }
    return safe.ifBlank { "Hearth export" } + ".$extension"
}
