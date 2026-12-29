package com.sal7one.heartheditor

import dev.hearth.craft.CraftEngine
import dev.hearth.feature.craft.CraftLayer
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import dev.hearth.feature.craft.selectExportableLayers

private const val MAX_LAYER_FILENAME_CODEPOINTS = 48

/**
 * Produces a deterministic, path-safe PNG filename for a layer inside a ZIP archive
 * (for example `01_Logo_Icon.png`), preserving Unicode letters/digits, stripping path
 * separators and special characters, capping length, and deduplicating collisions.
 */
internal fun sanitizeLayerExportFilename(
    index: Int,
    name: String,
    usedNames: MutableSet<String>,
): String {
    val prefix = index.coerceAtLeast(0).toString().padStart(2, '0')
    val trimmed = name.trim()
    val withoutPngSuffix =
        if (trimmed.length > 4 && trimmed.endsWith(".png", ignoreCase = true)) {
            trimmed.dropLast(4)
        } else {
            trimmed
        }

    val sanitized = StringBuilder()
    var lastWasUnderscore = false
    var codePointCount = 0
    var offset = 0
    while (offset < withoutPngSuffix.length && codePointCount < MAX_LAYER_FILENAME_CODEPOINTS) {
        val cp = withoutPngSuffix.codePointAt(offset)
        offset += Character.charCount(cp)
        val type = Character.getType(cp)
        val isSafe =
            Character.isLetterOrDigit(cp) ||
                cp == '-'.code ||
                cp == '_'.code ||
                (type == Character.NON_SPACING_MARK.toInt() && sanitized.isNotEmpty() && !lastWasUnderscore)
        if (isSafe) {
            if (cp == '_'.code) {
                if (!lastWasUnderscore && sanitized.isNotEmpty()) {
                    sanitized.append('_')
                    lastWasUnderscore = true
                    codePointCount++
                }
            } else {
                sanitized.appendCodePoint(cp)
                lastWasUnderscore = false
                codePointCount++
            }
        } else if (!lastWasUnderscore && sanitized.isNotEmpty()) {
            sanitized.append('_')
            lastWasUnderscore = true
            codePointCount++
        }
    }

    val safeBase = sanitized.toString().trim('_', '-').ifEmpty { "Layer" }

    var candidate = "${prefix}_${safeBase}.png"
    if (usedNames.any { it.equals(candidate, ignoreCase = true) }) {
        var suffix = 2
        do {
            candidate = "${prefix}_${safeBase}_$suffix.png"
            suffix++
        } while (usedNames.any { it.equals(candidate, ignoreCase = true) })
    }
    usedNames.add(candidate)
    return candidate
}

/** Render isolated snapshots under one engine transaction. Publish only a complete archive. */
suspend fun exportAllLayersToZip(
    engine: CraftEngine,
    layers: List<CraftLayer>,
    revision: ULong,
    projectDir: File,
    outputZip: File,
    visibleOnly: Boolean = true,
    onProgress: (done: Int, total: Int, layerName: String) -> Unit = { _, _, _ -> },
): Result<Int> {
    var tmpDir: File? = null
    return try {
        require(engine.photo) { "Layer ZIP export requires a photo project" }
        val targetLayers = selectExportableLayers(layers, visibleOnly = visibleOnly)
        require(targetLayers.isNotEmpty()) { "No exportable layers found in this document" }

        val stagedDir =
            withContext(Dispatchers.IO) {
                val exportsRoot = File(projectDir, "exports")
                if (!exportsRoot.exists()) {
                    exportsRoot.mkdirs()
                }
                File(exportsRoot, "layer-zip-tmp-${UUID.randomUUID()}").also { dir ->
                    check(dir.mkdir()) { "Unable to create temporary layer export directory" }
                    tmpDir = dir
                }
            }

        val usedNames = linkedSetOf<String>()
        val total = targetLayers.size
        val count = streamPhotoFilesToZip(outputZip, total) { append ->
            engine.transaction {
                targetLayers.forEachIndexed { idx, layer ->
                    currentCoroutineContext().ensureActive()
                    onProgress(idx, total, layer.name)
                    val stagedFile = File(stagedDir, "layer_${idx + 1}.png")
                    engine.exportPhotoSnapshot(stagedFile.absolutePath, "png", "{}", revision, layer.id.toULong())
                    append(sanitizeLayerExportFilename(idx + 1, layer.name, usedNames), stagedFile)
                    withContext(Dispatchers.IO) { stagedFile.delete() }
                    onProgress(idx + 1, total, layer.name)
                }
            }
        }
        Result.success(count)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    } finally {
        tmpDir?.let { dir ->
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }
}
