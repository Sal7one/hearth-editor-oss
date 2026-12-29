package com.sal7one.heartheditor

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class CraftPersistedDraftEntry(
    val key: String,
    val id: String,
    val paramsJson: String,
)

internal data class CraftPersistedWorkspaceDraft(
    val version: Int = 1,
    val revision: String,
    val panel: String? = null,
    val dockItem: String? = null,
    val selectedTool: String? = null,
    val parameters: Map<String, String> = emptyMap(),
    val drafts: List<CraftPersistedDraftEntry> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Atomic, crash-proof per-project workspace draft store (`<projectDir>/workspace-draft.json`).
 *
 * Persists in-progress strokes (Draw/Brush/Sketch/Pencil/Ink/Eraser), Pen/Free Paths,
 * Shapes, Text, Retouch/Heal, Liquify, Adjustments, Filters, Crop, and Layer FX drafts so
 * switching apps, locking the phone, or Android background process death NEVER discards work.
 */
internal object CraftWorkspaceDraftStore {
    private const val FILE_NAME = "workspace-draft.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun draftFile(projectDir: File): File = File(projectDir, FILE_NAME)

    fun save(projectDir: File, snapshot: CraftPersistedWorkspaceDraft) {
        projectDir.mkdirs()
        val payload =
            buildJsonObject {
                put("version", snapshot.version)
                put("revision", snapshot.revision)
                snapshot.panel?.let { put("panel", it) }
                snapshot.dockItem?.let { put("dockItem", it) }
                snapshot.selectedTool?.let { put("selectedTool", it) }
                put(
                    "parameters",
                    buildJsonObject {
                        snapshot.parameters.forEach { (k, v) -> put(k, v) }
                    },
                )
                put(
                    "drafts",
                    buildJsonArray {
                        snapshot.drafts.forEach { entry ->
                            add(
                                buildJsonObject {
                                    put("key", entry.key)
                                    put("id", entry.id)
                                    put("paramsJson", entry.paramsJson)
                                }
                            )
                        }
                    },
                )
                put("updatedAtMs", snapshot.updatedAtMs)
            }.toString()
        writeAtomically(draftFile(projectDir), payload)
    }

    fun load(projectDir: File): CraftPersistedWorkspaceDraft? {
        val file = draftFile(projectDir)
        if (!file.isFile) return null
        return runCatching {
            val obj = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val revision = obj["revision"]?.jsonPrimitive?.contentOrNull ?: return null
            val paramsObj = obj["parameters"] as? JsonObject
            val parameters =
                buildMap<String, String> {
                    paramsObj?.forEach { (k, v) ->
                        val text = (v as? JsonPrimitive)?.contentOrNull
                        if (text != null) put(k, text)
                    }
                }
            val draftsArr = obj["drafts"] as? JsonArray
            val drafts =
                draftsArr?.mapNotNull { elem ->
                    val item = elem as? JsonObject ?: return@mapNotNull null
                    val key = item["key"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val paramsJson = item["paramsJson"]?.jsonPrimitive?.contentOrNull ?: "{}"
                    CraftPersistedDraftEntry(key = key, id = id, paramsJson = paramsJson)
                }.orEmpty()
            CraftPersistedWorkspaceDraft(
                version = obj["version"]?.jsonPrimitive?.intOrNull ?: 1,
                revision = revision,
                panel = obj["panel"]?.jsonPrimitive?.contentOrNull,
                dockItem = obj["dockItem"]?.jsonPrimitive?.contentOrNull,
                selectedTool = obj["selectedTool"]?.jsonPrimitive?.contentOrNull,
                parameters = parameters,
                drafts = drafts,
                updatedAtMs = obj["updatedAtMs"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }.getOrNull()
    }

    fun clear(projectDir: File) {
        val file = draftFile(projectDir)
        runCatching { file.delete() }
        runCatching { File(projectDir, "$FILE_NAME.tmp").delete() }
    }

    private fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
