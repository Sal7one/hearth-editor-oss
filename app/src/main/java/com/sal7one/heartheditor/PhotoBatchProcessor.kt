package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftPhotoAgent
import dev.hearth.core.automation.CraftPhotoAgentToolbox
import dev.hearth.core.automation.CraftRecipeCompiler
import dev.hearth.core.model.CraftEditRecipe
import dev.hearth.core.model.CraftRecipeTool
import dev.hearth.core.model.MediaProjectKind
import dev.hearth.core.model.SavedCraftRecipe
import dev.hearth.feature.craft.CraftAction
import dev.hearth.feature.craft.PHOTO_BATCH_LIMIT
import dev.hearth.craft.CraftEdit
import dev.hearth.craft.CraftEngine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private const val MAX_BATCH_FILENAME_CODEPOINTS = 48
private const val BATCH_SOURCE_BUFFER_BYTES = 65_536
private val BATCH_ENGINE_BUILD =
    "photocraft:${BuildConfig.PHOTOCRAFT_REVISION};hearth-adapter:1"

private val BATCH_METADATA_FORMATS =
    setOf("png", "apng", "jpg", "jpeg", "jpe", "jfif", "webp", "tiff", "tif", "psd", "psb")

private val DIMENSION_CHANGING_COMMANDS =
    setOf(
        "image.crop",
        "image.imageSize",
        "image.canvasSize",
        "image.trim",
        "image.revealAll",
        "image.perspectiveCrop",
        "image.imageRotation.90cw",
        "image.imageRotation.90ccw",
    )

data class PhotoBatchConfig(
    val format: String = "jpg",
    val quality: Int = 90,
    val webpLossless: Boolean = false,
    val stripMetadata: Boolean = false,
    val maxEdgePx: Int? = null,
    val recipe: CraftEditRecipe? = null,
    val recipeTitle: String = "",
)

internal fun photoBatchSettings(request: CraftAction.PickPhotoBatch, recipes: List<SavedCraftRecipe>): PhotoBatchConfig? {
    if (request.format !in setOf("jpg", "png", "webp") ||
        request.maxEdge != null && request.maxEdge !in setOf(1080, 2048, 3840)) return null
    val preset = request.recipeId?.let { id ->
        recipes.singleOrNull { it.id == id && it.recipe.kind == MediaProjectKind.PHOTO } ?: return null
    }
    return PhotoBatchConfig(
        format = request.format, maxEdgePx = request.maxEdge, stripMetadata = true,
        recipe = preset?.recipe, recipeTitle = preset?.name.orEmpty(),
    )
}

data class PhotoBatchInput(
    val displayName: String,
    val sourceFile: File? = null,
    val openSource: (() -> InputStream)? = null,
)

data class PhotoBatchFailure(
    val displayName: String,
    val reason: String,
)

data class PhotoBatchResult(
    val succeeded: Int,
    val failures: List<PhotoBatchFailure>,
    val outputZip: File,
)

internal data class BatchDocumentMetrics(
    val width: Int,
    val height: Int,
    val revision: ULong,
)

/**
 * Computes proportional target dimensions so that `max(newW, newH) == maxEdgePx` (min 1 px).
 * Returns `null` when [maxEdgePx] is null, inputs are invalid, or the photo is already within
 * [maxEdgePx] on both sides.
 */
internal fun computeBatchResizeTarget(
    width: Int,
    height: Int,
    maxEdgePx: Int?,
): Pair<Int, Int>? {
    if (maxEdgePx == null || maxEdgePx <= 0 || width <= 0 || height <= 0) return null
    if (width <= maxEdgePx && height <= maxEdgePx) return null
    return if (width >= height) {
        val scaledHeight =
            ((height.toDouble() * maxEdgePx.toDouble()) / width.toDouble())
                .roundToLong()
                .coerceIn(1L, maxEdgePx.toLong())
                .toInt()
        maxEdgePx to scaledHeight
    } else {
        val scaledWidth =
            ((width.toDouble() * maxEdgePx.toDouble()) / height.toDouble())
                .roundToLong()
                .coerceIn(1L, maxEdgePx.toLong())
                .toInt()
        scaledWidth to maxEdgePx
    }
}

/**
 * Produces a deterministic, path-safe entry filename inside a batch ZIP archive (for example
 * `01_Vacation_Photo.jpg`), stripping path traversal and control characters, swapping the file
 * extension to [extension], preserving Unicode letters/digits, capping length, and deduplicating
 * collisions case-insensitively.
 */
internal fun buildBatchEntryName(
    index: Int,
    sourceDisplayName: String,
    extension: String,
    usedNames: MutableSet<String>,
): String {
    val prefix = index.coerceAtLeast(0).toString().padStart(2, '0')
    val safeExt = normalizeBatchExtension(extension).ifEmpty { "jpg" }
    val cleaned = sourceDisplayName.filterNot { it.isISOControl() }.trim()
    val stem = stripTrailingFileExtension(cleaned)

    val sanitized = StringBuilder()
    var lastWasUnderscore = false
    var codePointCount = 0
    var offset = 0
    while (offset < stem.length && codePointCount < MAX_BATCH_FILENAME_CODEPOINTS) {
        val cp = stem.codePointAt(offset)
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

    val safeBase = sanitized.toString().trim('_', '-').ifEmpty { "Photo" }

    var candidate = "${prefix}_${safeBase}.$safeExt"
    if (usedNames.any { it.equals(candidate, ignoreCase = true) }) {
        var suffix = 2
        do {
            candidate = "${prefix}_${safeBase}_$suffix.$safeExt"
            suffix++
        } while (usedNames.any { it.equals(candidate, ignoreCase = true) })
    }
    usedNames.add(candidate)
    return candidate
}

/**
 * Serializes PhotoCraft native export options matching `photo_export_options.rs` (camelCase,
 * unknown fields denied, `webpQuality` omitted whenever `webpLossless` is true, `jpegQuality`
 * clamped to `1..100`, and metadata/XMP flags toggled by `stripMetadata`).
 */
internal fun buildBatchExportOptionsJson(config: PhotoBatchConfig): String {
    val ext = normalizeBatchExtension(config.format)
    return buildJsonObject {
        when (ext) {
            "png", "apng" -> {
                put("pngCompression", "default")
            }
            "jpg", "jpeg", "jpe", "jfif" -> {
                put("jpegQuality", config.quality.coerceIn(1, 100))
                put("jpegFormat", "baseline")
            }
            "webp" -> {
                put("webpLossless", config.webpLossless)
                if (!config.webpLossless) {
                    put("webpQuality", config.quality.coerceIn(0, 100))
                }
            }
            "psd", "psb" -> {
                put("psdMaximizeCompatibility", true)
            }
            "tiff", "tif" -> {
                put("tiffCompression", "lzw")
                put("tiffLayers", false)
            }
        }
        if (ext in BATCH_METADATA_FORMATS) {
            put("embedMetadata", !config.stripMetadata)
            put("xmp", if (config.stripMetadata) "none" else "all")
            put("embedIcc", true)
        }
    }.toString()
}

/**
 * Batch-processes [inputs] entirely inside native Rust PhotoCraft sessions (`CraftEngine`),
 * applying an optional [PhotoBatchConfig.recipe], optional proportional max-edge resize via
 * `image.imageSize`, format conversion / quality / privacy EXIF stripping via `PhotoSession.export`,
 * and atomic ZIP packaging into [outputZip].
 *
 * Each photo runs in an isolated workspace directory that is immediately deleted after export so
 * temporary disk usage stays bounded. Per-photo failures are collected without aborting remaining
 * photos. A failed item aborts publication of the entire set. [CancellationException] is rethrown.
 */
suspend fun runPhotoBatchToZip(
    inputs: List<PhotoBatchInput>,
    config: PhotoBatchConfig,
    workRootDir: File,
    outputZip: File,
    onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> },
): Result<PhotoBatchResult> {
    var batchRunDir: File? = null
    return try {
        require(inputs.size in 1..PHOTO_BATCH_LIMIT) { "Choose between 1 and $PHOTO_BATCH_LIMIT photos" }
        config.recipe?.let { recipe ->
            require(recipe.kind == MediaProjectKind.PHOTO) {
                "Batch photo processing requires a photo recipe"
            }
        }
        val normalizedFormat = normalizeBatchOutputFormat(config.format)
        require(normalizedFormat.isNotEmpty()) { "Choose a valid output format" }
        val optionsJson = buildBatchExportOptionsJson(config.copy(format = normalizedFormat))

        val runDir = withContext(Dispatchers.IO) {
            if (!workRootDir.exists()) {
                check(workRootDir.mkdirs() || workRootDir.isDirectory) {
                    "Unable to create batch working directory"
                }
            }
            File(workRootDir, "photo-batch-${UUID.randomUUID()}").also { dir ->
                check(dir.mkdir()) { "Unable to create isolated batch workspace" }
                batchRunDir = dir
            }
        }

        val total = inputs.size
        val usedNames = linkedSetOf<String>()
        val failures = mutableListOf<PhotoBatchFailure>()
        val written = streamPhotoFilesToZip(outputZip, total) { append ->
            inputs.forEachIndexed { idx, input ->
                currentCoroutineContext().ensureActive()
                val displayName = input.displayName.trim().ifEmpty {
                    input.sourceFile?.name.orEmpty().trim().ifEmpty { "Photo_${idx + 1}" }
                }
                onProgress(idx, total, displayName)

                val itemDir = File(runDir, "item_${(idx + 1).toString().padStart(4, '0')}")
                var engine: CraftEngine? = null
                try {
                    val exported = try {
                        processSingleBatchPhoto(idx, input, config, normalizedFormat, optionsJson, itemDir) {
                            engine = it
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        val reason = failure.message?.trim()?.takeIf { it.isNotEmpty() }?.take(240)
                            ?: "Processing failed"
                        failures += PhotoBatchFailure(displayName, reason)
                        null
                    }
                    // A ZIP write error is fatal, unlike a provider failure for one input.
                    if (exported != null) {
                        append(buildBatchEntryName(idx + 1, displayName, normalizedFormat, usedNames), exported)
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        try {
                            engine?.closeAndAwait()
                        } finally {
                            itemDir.deleteRecursively()
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                onProgress(idx + 1, total, displayName)
            }
            // The export panel requires a complete batch. Check before replacing an older ZIP.
            failures.firstOrNull()?.let { first ->
                error("Batch incomplete (${total - failures.size}/$total). ${first.displayName} ${first.reason}")
            }
        }
        Result.success(PhotoBatchResult(written, failures.toList(), outputZip))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    } finally {
        batchRunDir?.let { dir ->
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { dir.deleteRecursively() }
            }
        }
    }
}

private suspend fun processSingleBatchPhoto(
    index: Int,
    input: PhotoBatchInput,
    config: PhotoBatchConfig,
    normalizedFormat: String,
    optionsJson: String,
    itemDir: File,
    onEngineCreated: (CraftEngine) -> Unit,
): File {
    val (assetRelPath, exportsDir) =
        withContext(Dispatchers.IO) {
            val assetsDir = File(itemDir, "assets")
            val exports = File(itemDir, "exports")
            check(assetsDir.mkdirs() || assetsDir.isDirectory) {
                "Unable to create batch item assets folder"
            }
            check(exports.mkdirs() || exports.isDirectory) {
                "Unable to create batch item exports folder"
            }
            val sourceExt = resolveSafeSourceExtension(input.sourceFile, input.displayName)
            val assetName = if (sourceExt != null) "input.$sourceExt" else "input"
            val stagedAsset = File(assetsDir, assetName)
            stageBatchSource(input, stagedAsset)
            "assets/$assetName" to exports
        }

    currentCoroutineContext().ensureActive()
    val engine =
        withContext(Dispatchers.IO) {
            CraftEngine(photo = true, directory = itemDir.absolutePath).also(onEngineCreated)
        }

    val openedJson = engine.open(assetRelPath)
    currentCoroutineContext().ensureActive()

    var metrics =
        parseBatchDocumentMetrics(openedJson)
            ?: parseBatchDocumentMetrics(engine.inspect())
            ?: error("Unable to read opened photo dimensions or revision")

    val recipeEdits =
        config.recipe?.let { recipe ->
            compileBatchRecipeEdits(
                engine = engine,
                recipe = recipe,
                recipeTitle = config.recipeTitle,
                projectId = "batch-${index + 1}",
            )
        }.orEmpty()

    currentCoroutineContext().ensureActive()

    if (recipeEdits.isNotEmpty() && config.maxEdgePx != null) {
        val changesDimensions = recipeEdits.any { it.id in DIMENSION_CHANGING_COMMANDS }
        if (changesDimensions) {
            val afterRecipeJson = engine.apply(recipeEdits, metrics.revision)
            currentCoroutineContext().ensureActive()
            metrics =
                parseBatchDocumentMetrics(afterRecipeJson)
                    ?: parseBatchDocumentMetrics(engine.inspect())
                    ?: error("Unable to read post-recipe photo dimensions")
            val resizeTarget =
                computeBatchResizeTarget(metrics.width, metrics.height, config.maxEdgePx)
            if (resizeTarget != null) {
                engine.apply(
                    listOf(buildBatchResizeEdit(resizeTarget.first, resizeTarget.second)),
                    metrics.revision,
                )
            }
        } else {
            val resizeTarget =
                computeBatchResizeTarget(metrics.width, metrics.height, config.maxEdgePx)
            val combined =
                if (resizeTarget != null) {
                    recipeEdits + buildBatchResizeEdit(resizeTarget.first, resizeTarget.second)
                } else {
                    recipeEdits
                }
            engine.apply(combined, metrics.revision)
        }
    } else if (recipeEdits.isNotEmpty()) {
        engine.apply(recipeEdits, metrics.revision)
    } else if (config.maxEdgePx != null) {
        val resizeTarget =
            computeBatchResizeTarget(metrics.width, metrics.height, config.maxEdgePx)
        if (resizeTarget != null) {
            engine.apply(
                listOf(buildBatchResizeEdit(resizeTarget.first, resizeTarget.second)),
                metrics.revision,
            )
        }
    }

    currentCoroutineContext().ensureActive()
    val exportName = "batch_out_${(index + 1).toString().padStart(4, '0')}.$normalizedFormat"
    engine.export("exports/$exportName", normalizedFormat, optionsJson)

    return File(exportsDir, exportName)
}

private suspend fun compileBatchRecipeEdits(
    engine: CraftEngine,
    recipe: CraftEditRecipe,
    recipeTitle: String,
    projectId: String,
): List<CraftEdit> {
    val inspectBefore = engine.inspect()
    val commands = engine.commands()
    val inspectAfter = engine.inspect()
    val captured =
        CraftPhotoAssistantContextAdapter.capture(
            engineBuild = BATCH_ENGINE_BUILD,
            projectId = projectId,
            sessionId = UUID.randomUUID().toString(),
            inspectionBefore = inspectBefore,
            commands = commands,
            inspectionAfter = inspectAfter,
        )
    val assistantContext =
        when (captured) {
            is CraftPhotoContextCapture.Ready -> captured.context
            is CraftPhotoContextCapture.Blocked -> error(captured.reason)
        }
    val toolboxResult =
        CraftPhotoAgent.toolbox(
            catalog = assistantContext.catalog,
            nativeInspectJson = inspectAfter,
            workshopFormats = true,
        )
    val ready =
        when (toolboxResult) {
            is CraftPhotoAgentToolbox.Ready -> toolboxResult
            is CraftPhotoAgentToolbox.Blocked -> error(toolboxResult.reason)
        }
    val title = recipeTitle.trim().ifEmpty { "Batch Recipe" }
    return try {
        CraftRecipeCompiler.photo(recipe, ready.toolbox, title).edits.map { proposed ->
            CraftEdit(proposed.commandId, proposed.parameters)
        }
    } catch (e: IllegalStateException) {
        val allIdempotentGeometry =
            recipe.steps.all {
                it.tool == CraftRecipeTool.PHOTO_CROP || it.tool == CraftRecipeTool.PHOTO_FORMAT
            }
        if (allIdempotentGeometry && e.message == "This photo already matches the recipe.") {
            emptyList()
        } else {
            throw e
        }
    }
}

private fun buildBatchResizeEdit(width: Int, height: Int): CraftEdit =
    CraftEdit(
        id = "image.imageSize",
        params =
            buildJsonObject {
                put("width", width)
                put("height", height)
                put("resample", "automatic")
            },
    )

internal fun parseBatchDocumentMetrics(inspectJson: String): BatchDocumentMetrics? =
    runCatching {
        val root = Json.parseToJsonElement(inspectJson).jsonObject
        val width =
            (root["width"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?: return@runCatching null
        val height =
            (root["height"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                ?: return@runCatching null
        val revision =
            (root["revision"] as? JsonPrimitive)
                ?.takeUnless { it.isString }
                ?.content
                ?.toULongOrNull()
                ?: return@runCatching null
        if (width <= 0 || height <= 0) return@runCatching null
        BatchDocumentMetrics(width = width, height = height, revision = revision)
    }.getOrNull()

private fun normalizeBatchExtension(raw: String): String =
    raw.substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()
        .trimStart('.')
        .lowercase()
        .filter { it in 'a'..'z' || it in '0'..'9' }

private fun normalizeBatchOutputFormat(raw: String): String =
    when (val ext = normalizeBatchExtension(raw)) {
        "jpeg", "jpe", "jfif" -> "jpg"
        "tif" -> "tiff"
        else -> ext
    }

private fun stripTrailingFileExtension(name: String): String {
    val lastDot = name.lastIndexOf('.')
    if (lastDot <= 0 || lastDot >= name.lastIndex) return name
    val maybeExt = name.substring(lastDot + 1)
    val looksLikeExt =
        maybeExt.length in 1..8 &&
            maybeExt.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
    return if (looksLikeExt) name.substring(0, lastDot) else name
}

private fun resolveSafeSourceExtension(sourceFile: File?, displayName: String): String? {
    fun extract(name: String): String? {
        val clean = name.filterNot { it.isISOControl() }.trim()
        val lastDot = clean.lastIndexOf('.')
        if (lastDot <= 0 || lastDot >= clean.lastIndex) return null
        val ext = clean.substring(lastDot + 1).lowercase()
        return ext.takeIf { it.length in 1..8 && it.all { ch -> ch in 'a'..'z' || ch in '0'..'9' } }
    }
    return extract(sourceFile?.name.orEmpty()) ?: extract(displayName)
}

/** Interrupt blocking providers when possible. Always close the stream before removing its workspace. */
internal suspend fun stageBatchSource(input: PhotoBatchInput, destination: File, limit: Long = 64L * 1024 * 1024) {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    runInterruptible(Dispatchers.IO) {
        val source = input.openSource?.invoke() ?: FileInputStream(requireNotNull(input.sourceFile))
        source.use { stream ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(BATCH_SOURCE_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    caller.ensureActive()
                    val read = stream.read(buffer)
                    caller.ensureActive()
                    if (read < 0) break
                    check(read > 0) { "Unable to read photo" }
                    total += read
                    require(total <= limit) { "Photo imports are limited to 64 MiB" }
                    output.write(buffer, 0, read)
                }
                require(total > 0) { "Empty photo" }
            }
        }
    }
}
