package dev.hearth.editor.core

import kotlinx.serialization.json.Json

/**
 * Canonical manifest encoding and structural validation for `.hearthproj` format 1. No ZIP or
 * platform I/O lives here; the Android reader supplies the entry names it found.
 */
object ProjectBundleCodec {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = false
    }
    private val sha256 = Regex("[0-9a-f]{64}")
    private const val MAX_DEPTH = 32

    /** Semantics a reader must evaluate to reproduce this document's edits. */
    fun requiredCapabilities(project: EditorProject): List<String> = buildList {
        add(ProjectBundleFormat.CAPABILITY_DOCUMENT)
        if (project.photoUndoGroups != null || project.photoRedoGroups != null)
            add(ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS)
        if (
            (project.photoUndoGroups.orEmpty() + project.photoRedoGroups.orEmpty()).any {
                it > PhotoEditGroups.LEGACY_MAX_BATCH_EDITS
            }
        )
            add(ProjectBundleFormat.CAPABILITY_PHOTO_UNDO_GROUPS_V2)
        if (project.photoEdits.isNotEmpty() || project.redoEdits.isNotEmpty())
            add(ProjectBundleFormat.CAPABILITY_PHOTO_EDIT)
        if ((project.photoEdits + project.redoEdits).any { it.kind == PhotoEditKind.RESIZE })
            add(ProjectBundleFormat.CAPABILITY_PHOTO_RESIZE)
        if (PhotoLayers.usesLayers(project)) add(ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS)
        if (PhotoLayers.usesLayersV2(project)) add(ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS_V2)
        if (PhotoLayers.usesLayersV3(project)) add(ProjectBundleFormat.CAPABILITY_PHOTO_LAYERS_V3)
        if ((project.photoEdits + project.redoEdits).any { it.kind == PhotoEditKind.GRAYSCALE_OFF })
            add(ProjectBundleFormat.CAPABILITY_PHOTO_FILTER_CHOICE)
        if (PhotoAdjustments.usesTone(project)) add(ProjectBundleFormat.CAPABILITY_PHOTO_ADJUST)
        if (PhotoAdjustments.usesFilters(project)) add(ProjectBundleFormat.CAPABILITY_PHOTO_FILTERS)
        if (PhotoAdjustments.usesStraighten(project))
            add(ProjectBundleFormat.CAPABILITY_PHOTO_STRAIGHTEN)
        if (project.tracks.any { it.clips.isNotEmpty() })
            add(ProjectBundleFormat.CAPABILITY_VIDEO_TRIM)
        if (project.tracks.any { it.kind == TrackKind.AUDIO && it.clips.isNotEmpty() })
            add(ProjectBundleFormat.CAPABILITY_TIMELINE_AUDIO)
        if (TimelineSequence.usesSequence(project))
            add(ProjectBundleFormat.CAPABILITY_TIMELINE_SEQUENCE)
        if (project.videoHistory != null) add(ProjectBundleFormat.CAPABILITY_VIDEO_HISTORY)
    }

    fun encode(manifest: ProjectBundleManifest): String =
        json.encodeToString(ProjectBundleManifest.serializer(), manifest)

    fun decode(text: String): ProjectBundleManifest {
        if (text.encodeToByteArray().size > ProjectBundleFormat.MAX_MANIFEST_BYTES)
            fail("The project manifest is too large")
        if (nesting(text) > MAX_DEPTH) fail("The project manifest is nested too deeply")
        return try {
            json.decodeFromString(ProjectBundleManifest.serializer(), text)
        } catch (error: IllegalArgumentException) {
            fail("The project manifest is not valid: ${error.message?.take(200)}")
        }
    }

    /** Entry-name rules from section 4; returns the case-folded key used for duplicate checks. */
    fun checkEntryName(name: String): String {
        val valid =
            name.isNotEmpty() &&
                name.encodeToByteArray().size <= 255 &&
                !name.startsWith('/') &&
                '\\' !in name &&
                ':' !in name &&
                name.none { it < ' ' || it == '\u007f' } &&
                name.removeSuffix("/").split('/').none { it.isEmpty() || it == "." || it == ".." }
        if (!valid) fail("The project contains an unsafe file name")
        return name.lowercase()
    }

    /**
     * Checks [manifest] against the decoded [checkpoint] and the archive's file [entries]
     * (directories excluded). Missing [readableCapabilities] are reported before other mismatches.
     */
    fun validate(
        manifest: ProjectBundleManifest,
        checkpoint: ProjectCheckpoint,
        entries: Set<String>,
        readableCapabilities: Set<String> = ProjectBundleFormat.READABLE_CAPABILITIES,
    ) {
        checkVersion(manifest)
        checkCapabilities(manifest, readableCapabilities)
        val project = checkpoint.project
        // Format 1's only executable consumer is the photo pipeline: one base photo, plus layer
        // images only when the history holds layer changes (the document rules then require it to
        // name every one, and requiredCapabilities includes photo.layers.v1, checked below).
        // Refuse documents it could publish but not reopen; keep asset bytes away from metadata.
        if (
            project.kind != ProjectKind.PHOTO ||
                project.assets.isEmpty() ||
                project.assets.any { it.kind != AssetKind.PHOTO } ||
                (project.assets.size > 1 && !PhotoLayers.usesLayers(project))
        )
            fail("Only a single-source photo project can be opened")
        if (project.assets.any { !it.relativePath.startsWith("assets/") }) {
            fail("A project asset must stay under assets/")
        }
        if (!manifest.requiredCapabilities.containsAll(requiredCapabilities(project))) {
            fail("The project manifest does not declare the features its edits need")
        }
        val document = manifest.document
        if (
            document.path != ProjectBundleFormat.DOCUMENT ||
                document.schemaVersion != DocumentSchema.CURRENT ||
                !sha256.matches(document.sha256) ||
                document.bytes !in 1..DocumentSchema.MAX_DOCUMENT_BYTES
        )
            fail("The project document entry is not valid")
        val identity = manifest.project
        if (
            identity.id != project.id ||
                identity.revision != checkpoint.revision ||
                identity.kind != project.kind
        ) {
            fail("The project manifest does not match its document")
        }
        val payloads = manifest.payloads.associateBy { it.path }
        if (payloads.size != manifest.payloads.size) fail("The project lists a file twice")
        manifest.payloads.forEach { payload ->
            if (!sha256.matches(payload.sha256) || payload.path != "assets/${payload.sha256}") {
                fail("An asset file is not named by its own hash")
            }
            if (payload.bytes !in 1..ProjectBundleFormat.MAX_PHOTO_BYTES)
                fail("An asset file is empty or too large")
        }
        val documentAssets = project.assets.associateBy { it.id }
        if (
            manifest.assets.map { it.assetId }.toSet() != documentAssets.keys ||
                manifest.assets.size != documentAssets.size
        ) {
            fail("The project's assets do not match its document")
        }
        manifest.assets.forEach { asset ->
            if (
                documentAssets.getValue(asset.assetId).kind != asset.kind ||
                    asset.payload !in payloads
            ) {
                fail("An asset entry does not match its document or payload")
            }
            if (
                asset.media.width <= 0 ||
                    asset.media.height <= 0 ||
                    asset.media.orientation !in 1..8
            ) {
                fail("An asset's media description is not valid")
            }
        }
        val previews = manifest.previews.associateBy { it.role }
        if (previews.size != manifest.previews.size) fail("The project lists a preview twice")
        val thumbnail = previews["thumbnail"] ?: fail("The project has no thumbnail preview")
        manifest.previews.forEach { preview ->
            val expected =
                when (preview.role) {
                    "thumbnail" -> ProjectBundleFormat.THUMBNAIL
                    "merged" -> ProjectBundleFormat.MERGED
                    else -> fail("The project has an unknown preview")
                }
            if (
                preview.path != expected ||
                    !sha256.matches(preview.sha256) ||
                    preview.bytes !in 1..ProjectBundleFormat.MAX_PREVIEW_BYTES ||
                    preview.width <= 0 ||
                    preview.height <= 0
            )
                fail("A preview entry is not valid")
        }
        if (
            thumbnail.width > ProjectBundleFormat.MAX_THUMBNAIL_EDGE ||
                thumbnail.height > ProjectBundleFormat.MAX_THUMBNAIL_EDGE
        ) {
            fail("The thumbnail preview is larger than 256 × 256")
        }
        val listed = buildSet {
            add(ProjectBundleFormat.MANIFEST)
            add(document.path)
            addAll(payloads.keys)
            manifest.previews.forEach { add(it.path) }
        }
        val names = entries - "mimetype"
        if (names != listed) {
            fail(
                if ((names - listed).isNotEmpty())
                    "The project contains a file its manifest does not list"
                else "The project is missing a listed file"
            )
        }
        val total =
            document.bytes +
                manifest.payloads.sumOf { it.bytes } +
                manifest.previews.sumOf { it.bytes }
        if (total > ProjectBundleFormat.MAX_TOTAL_BYTES) fail("The project is too large")
    }

    /** Checks that only need the manifest, so a reader can stop before extracting anything. */
    fun checkVersion(manifest: ProjectBundleManifest) {
        if (
            manifest.format != ProjectBundleFormat.FORMAT ||
                manifest.formatVersion < 1 ||
                manifest.minReaderVersion < 1 ||
                manifest.minReaderVersion > manifest.formatVersion
        )
            fail("This is not a Hearth project file")
        if (manifest.minReaderVersion > ProjectBundleFormat.VERSION)
            fail("This project needs a newer version of Hearth")
    }

    /** [readableCapabilities] is the reader's actual evaluated feature set, not the writer's. */
    fun checkCapabilities(
        manifest: ProjectBundleManifest,
        readableCapabilities: Set<String> = ProjectBundleFormat.READABLE_CAPABILITIES,
    ) {
        val missing = manifest.requiredCapabilities.toSet() - readableCapabilities
        if (missing.isNotEmpty()) {
            throw BundleCapabilityException(missing)
        }
        if (ProjectBundleFormat.CAPABILITY_DOCUMENT !in manifest.requiredCapabilities) {
            fail("The project manifest does not declare its document schema")
        }
    }

    private fun nesting(text: String): Int {
        var depth = 0
        var deepest = 0
        var inString = false
        var escaped = false
        for (char in text) {
            when {
                escaped -> escaped = false
                inString && char == '\\' -> escaped = true
                char == '"' -> inString = !inString
                !inString && (char == '{' || char == '[') -> deepest = maxOf(deepest, ++depth)
                !inString && (char == '}' || char == ']') -> depth--
            }
        }
        return deepest
    }

    private fun fail(reason: String): Nothing = throw BundleFormatException(reason)
}

/** The bundle needs semantics this build cannot evaluate; it must not be imported as editable. */
class BundleCapabilityException(val missing: Set<String>) :
    IllegalArgumentException(
        "This project needs features this version cannot open: ${missing.sorted().joinToString()}"
    )
