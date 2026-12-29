package com.sal7one.heartheditor

import android.util.AtomicFile
import dev.hearth.core.automation.CraftCandidate
import dev.hearth.core.automation.CraftProposedEdit
import dev.hearth.core.model.CraftEditRecipe
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal data class CraftSavedAssistantReview(
    val candidateId: String,
    val signature: String,
    val documentHash: String,
    val target: String,
    val steps: List<CraftAssistantStep>,
    val recipe: CraftEditRecipe? = null,
)

/** Per-project review metadata. Only a fresh native offer can turn it back into edits. */
internal class CraftAssistantReviewStore(private val projects: CraftProjectStore) {
    private val digestPattern = Regex("[a-f0-9]{64}")

    suspend fun documentHash(project: CraftProject): String = withContext(Dispatchers.IO) {
        val file = File(projects.directory(project.id), if (project.photo) "document.pcraft" else "project.fcproj")
        val path = file.toPath()
        check(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "The saved Craft document could not be read" }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().hex()
    }

    fun signature(candidate: CraftCandidate): String = signature(candidate.edits)

    fun signature(edits: List<CraftProposedEdit>): String = MessageDigest.getInstance("SHA-256")
        .digest(buildJsonArray {
            edits.forEach { edit ->
                add(buildJsonObject {
                    put("command", edit.commandId)
                    put("parameters", edit.parameters)
                })
            }
        }.toString().encodeToByteArray())
        .hex()

    suspend fun read(project: CraftProject, applied: Boolean = false): CraftSavedAssistantReview? =
        withContext(Dispatchers.IO) {
            val file = fileFor(project, applied)
            if (!file.exists()) return@withContext null
            val path = file.toPath()
            check(Files.isRegularFile(path, NOFOLLOW_LINKS) && file.length() in 1..MAX_REVIEW_BYTES.toLong()) {
                "The saved assistant review could not be read"
            }
            val obj = Files.newInputStream(path, NOFOLLOW_LINKS).use { input ->
                val bytes = ByteArray(file.length().toInt())
                java.io.DataInputStream(input).readFully(bytes)
                require(input.read() == -1)
                Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            }
            require(obj.getValue("schema").jsonPrimitive.int == 1)
            val steps = obj.getValue("steps").jsonArray
            require(steps.size in 1..32)
            CraftSavedAssistantReview(
                obj.getValue("id").jsonPrimitive.content.also { require(it.length in 1..128) },
                obj.getValue("signature").jsonPrimitive.content.also { require(it.matches(digestPattern)) },
                obj.getValue("document").jsonPrimitive.content.also { require(it.matches(digestPattern)) },
                obj.getValue("target").jsonPrimitive.content.also { require(it.length in 1..128) },
                steps.mapIndexed { index, child ->
                    val step = child.jsonObject
                    CraftAssistantStep(index, step.getValue("label").jsonPrimitive.content.take(256),
                        step.getValue("enabled").jsonPrimitive.boolean)
                },
                obj["recipe"]?.let { raw -> runCatching { Json.decodeFromJsonElement(CraftEditRecipe.serializer(), raw) }.getOrNull() },
            )
        }

    suspend fun save(project: CraftProject, review: CraftSavedAssistantReview, applied: Boolean = false) =
        withContext(Dispatchers.IO) {
            val bytes = buildJsonObject {
                put("schema", 1)
                put("id", review.candidateId)
                put("signature", review.signature)
                put("document", review.documentHash)
                put("target", review.target)
                review.recipe?.let { put("recipe", Json.encodeToJsonElement(CraftEditRecipe.serializer(), it)) }
                put("steps", buildJsonArray {
                    review.steps.forEach { step ->
                        add(buildJsonObject {
                            put("label", step.label)
                            put("enabled", step.enabled)
                        })
                    }
                })
            }.toString().encodeToByteArray()
            require(bytes.size <= MAX_REVIEW_BYTES)
            CraftPublicationAtomicFileWriter.write(fileFor(project, applied), bytes)
        }

    suspend fun discard(project: CraftProject) = withContext(Dispatchers.IO) {
        AtomicFile(fileFor(project, applied = false)).delete()
    }

    private fun fileFor(project: CraftProject, applied: Boolean): File {
        val file = File(projects.directory(project.id), if (applied) "assistant-applied.json" else "assistant-draft.json")
        check(listOf("", ".new", ".bak").none { Files.isSymbolicLink(File(file.path + it).toPath()) }) {
            "The assistant review location is invalid"
        }
        return file
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private companion object { const val MAX_REVIEW_BYTES = 48 * 1024 }
}
