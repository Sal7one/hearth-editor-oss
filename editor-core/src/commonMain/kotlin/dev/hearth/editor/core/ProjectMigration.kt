package dev.hearth.editor.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * One committed document state. [revision] counts committed commands; a migrated schema-1 document
 * starts at 0. [project]'s own `schemaVersion` is the legacy body version (always 1); the
 * checkpoint is written as [DocumentSchema.CURRENT].
 */
data class ProjectCheckpoint(val revision: Long, val project: EditorProject) {
    init {
        require(revision >= 0) { "Revision cannot be negative" }
        DocumentSchema.requireRules(project)
    }
}

/** Outcome of reading any supported document version. Nothing here rewrites the source bytes. */
sealed interface DocumentRead {
    /** [migratedFrom] is the older schema that was upgraded in memory, or null for current. */
    data class Opened(val checkpoint: ProjectCheckpoint, val migratedFrom: Int?) : DocumentRead

    /** Written by a newer build. Leave the bytes untouched; do not fall back to another reader. */
    data class Unsupported(val schemaVersion: Int) : DocumentRead

    /**
     * Decodes under [fromSchema] rules but cannot enter schema 2. The legacy reader may still open
     * it.
     */
    data class MigrationRefused(val fromSchema: Int, val reason: String) : DocumentRead

    /** Malformed, oversized or invalid for its declared schema. */
    data class Invalid(val reason: String) : DocumentRead
}

/** Explicit, ordered upgrades from each older schema to [DocumentSchema.CURRENT]. */
object ProjectMigration {
    /** Schema 1 has no revision, so its saved state becomes revision 0. */
    fun fromSchema1(project: EditorProject): ProjectCheckpoint = ProjectCheckpoint(0, project)
}

/**
 * Versioned reader/writer for schema 2. The legacy [ProjectCodec] pair neither reads nor writes it.
 */
object ProjectDocumentCodec {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = false
    }

    fun encode(checkpoint: ProjectCheckpoint): String {
        val project = checkpoint.project
        val text =
            json.encodeToString(
                DocumentV2.serializer(),
                DocumentV2(
                    DocumentSchema.CURRENT,
                    checkpoint.revision,
                    project.id,
                    project.title,
                    project.kind,
                    project.assets,
                    project.photoEdits,
                    project.redoEdits,
                    project.tracks,
                    project.videoHistory,
                    project.photoUndoGroups,
                    project.photoRedoGroups,
                ),
            )
        require(text.encodeToByteArray().size <= DocumentSchema.MAX_DOCUMENT_BYTES) {
            "Document exceeds its size limit"
        }
        return text
    }

    fun read(text: String): DocumentRead {
        if (
            text.length > DocumentSchema.MAX_DOCUMENT_BYTES ||
                text.encodeToByteArray().size > DocumentSchema.MAX_DOCUMENT_BYTES
        )
            return DocumentRead.Invalid("Document exceeds its size limit")
        val root =
            try {
                json.parseToJsonElement(text) as? JsonObject
            } catch (error: IllegalArgumentException) {
                null
            } ?: return DocumentRead.Invalid("Document is not a JSON object")
        // The legacy reader treats a missing version as schema 1, so this reader must too.
        val schema =
            when (val version = root["schemaVersion"]) {
                null -> DocumentSchema.LEGACY
                is JsonPrimitive -> version.takeUnless { it.isString }?.intOrNull
                else -> null
            } ?: return DocumentRead.Invalid("Document schema version is not an integer")
        return when {
            schema > DocumentSchema.CURRENT -> DocumentRead.Unsupported(schema)
            schema == DocumentSchema.CURRENT -> readCurrent(root)
            schema == DocumentSchema.LEGACY -> readSchema1(text)
            else -> DocumentRead.Invalid("Unknown document schema $schema")
        }
    }

    private fun readSchema1(text: String): DocumentRead {
        val legacy =
            try {
                ProjectCodec.decode(text)
            } catch (error: IllegalArgumentException) {
                return DocumentRead.Invalid(error.message ?: "Invalid schema-1 document")
            }
        return try {
            DocumentRead.Opened(ProjectMigration.fromSchema1(legacy), DocumentSchema.LEGACY)
        } catch (error: IllegalArgumentException) {
            DocumentRead.MigrationRefused(
                DocumentSchema.LEGACY,
                error.message ?: "Schema-2 rules rejected the document",
            )
        }
    }

    private fun readCurrent(root: JsonObject): DocumentRead =
        try {
            val wire = json.decodeFromJsonElement(DocumentV2.serializer(), root)
            val project =
                EditorProject(
                    id = wire.id,
                    title = wire.title,
                    kind = wire.kind,
                    assets = wire.assets,
                    photoEdits = wire.photoEdits,
                    redoEdits = wire.redoEdits,
                    tracks = wire.tracks,
                    videoHistory = wire.videoHistory,
                    photoUndoGroups = wire.photoUndoGroups,
                    photoRedoGroups = wire.photoRedoGroups,
                )
            DocumentRead.Opened(ProjectCheckpoint(wire.revision, project), null)
        } catch (error: IllegalArgumentException) {
            DocumentRead.Invalid(error.message ?: "Invalid schema-2 document")
        }

    /**
     * Schema-2 wire form. Every field is required so a truncated writer cannot pass as a default.
     */
    @Serializable
    private data class DocumentV2(
        val schemaVersion: Int,
        val revision: Long,
        val id: String,
        val title: String,
        val kind: ProjectKind,
        val assets: List<ProjectAsset>,
        val photoEdits: List<PhotoEdit>,
        val redoEdits: List<PhotoEdit>,
        val tracks: List<TimelineTrack>,
        @OptIn(ExperimentalSerializationApi::class)
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val videoHistory: VideoHistoryState? = null,
        @OptIn(ExperimentalSerializationApi::class)
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val photoUndoGroups: List<Int>? = null,
        @OptIn(ExperimentalSerializationApi::class)
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val photoRedoGroups: List<Int>? = null,
    )
}
