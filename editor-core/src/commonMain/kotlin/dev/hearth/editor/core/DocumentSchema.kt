package dev.hearth.editor.core

/**
 * Document versions and bounds. The legacy [ProjectCodec] pair keeps writing byte-identical schema
 * 1 until the Android adapter integrates [ProjectDocumentCodec]; see
 * docs/portable-project-format.md section 2 for the compatibility boundary.
 */
object DocumentSchema {
    /** Written by [ProjectCodec]; Android's `project.json` today. It has no revision. */
    const val LEGACY: Int = PROJECT_SCHEMA

    /** Written only by [ProjectDocumentCodec]: the schema-1 body plus a monotonic revision. */
    const val CURRENT: Int = 2

    const val MAX_DOCUMENT_BYTES: Int = 1024 * 1024
    const val MAX_ID_LENGTH: Int = 128
    const val MAX_PATH_LENGTH: Int = 512
    const val MAX_TEXT_LENGTH: Int = 1024
    const val MAX_PHOTO_HISTORY: Int = 1024

    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,${MAX_ID_LENGTH - 1}}")

    fun isValidId(id: String): Boolean = idPattern.matches(id)

    /**
     * Schema-2 rules, stricter than [EditorProject.validate]. Migrated schema-1 documents must pass
     * them too; a failure is reported and the legacy reader still decides whether the old document
     * opens.
     */
    fun requireRules(project: EditorProject): EditorProject {
        project.validate()
        require(isValidId(project.id)) { "Invalid project ID" }
        requireText(project.title, "Project title")
        project.assets.forEach { asset ->
            require(isValidId(asset.id)) { "Invalid asset ID" }
            requireText(asset.displayName, "Asset name")
            require(
                asset.relativePath.length <= MAX_PATH_LENGTH &&
                    asset.relativePath.none { isControl(it) }
            ) {
                "Invalid asset path"
            }
        }
        require(
            project.assets.map { it.relativePath.lowercase() }.toSet().size == project.assets.size
        ) {
            "Two assets share one path"
        }
        val clipIds = mutableSetOf<String>()
        val assetKinds = project.assets.associate { it.id to it.kind }
        project.tracks.forEach { track ->
            require(isValidId(track.id)) { "Invalid track ID" }
            // V1 holds video ranges and held stills (TimelineSequence.kt).
            val allowed =
                when (track.kind) {
                    TrackKind.VIDEO -> setOf(AssetKind.VIDEO, AssetKind.PHOTO)
                    TrackKind.AUDIO -> setOf(AssetKind.AUDIO)
                    TrackKind.IMAGE -> setOf(AssetKind.PHOTO)
                    else -> null
                }
            require(allowed == null || track.clips.all { assetKinds[it.assetId] in allowed }) {
                "A ${track.kind} track can only hold matching media"
            }
            track.clips.forEach { clip ->
                require(isValidId(clip.id) && clipIds.add(clip.id)) {
                    "Invalid or duplicate clip ID"
                }
                require(clip.startUs <= Long.MAX_VALUE - clip.durationUs) {
                    "Clip end overflows the timeline"
                }
            }
        }
        require(project.photoEdits.size + project.redoEdits.size <= MAX_PHOTO_HISTORY) {
            "Photo history exceeds $MAX_PHOTO_HISTORY edits"
        }
        (project.photoEdits + project.redoEdits).forEach { requireEdit(it) }
        return project
    }

    private fun requireEdit(edit: PhotoEdit) {
        if (edit.kind == PhotoEditKind.CROP) {
            require(
                edit.x.toLong() + edit.width <= Int.MAX_VALUE &&
                    edit.y.toLong() + edit.height <= Int.MAX_VALUE
            ) {
                "Crop bounds overflow"
            }
        } else if (edit.kind == PhotoEditKind.RESIZE) {
            require(
                edit.x == 0 &&
                    edit.y == 0 &&
                    edit.resizePolicy != null &&
                    edit.width in 1..16_384 &&
                    edit.height in 1..16_384 &&
                    edit.width.toLong() * edit.height <= 12_000_000L
            ) {
                "Invalid resize geometry or policy"
            }
        } else if (edit.kind == PhotoEditKind.STRAIGHTEN) {
            require(
                edit.x == 0 && edit.y == 0 && edit.width in 1..16_384 && edit.height in 1..16_384
            ) {
                "Invalid straighten size"
            }
        } else {
            require(edit.x == 0 && edit.y == 0 && edit.width == 0 && edit.height == 0) {
                "Only a crop carries geometry"
            }
        }
    }

    private fun requireText(text: String, label: String) =
        require(text.length <= MAX_TEXT_LENGTH && text.none { isControl(it) }) {
            "$label is too long or has control characters"
        }

    private fun isControl(char: Char): Boolean = char < ' ' || char == '\u007f'
}
