package com.sal7one.heartheditor

import dev.hearth.core.automation.WorkshopCards
import dev.hearth.core.automation.WorkshopMessage
import dev.hearth.core.automation.WorkshopTranscript
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** The project-local transcript is a sidecar. It contains display content, never live receipts. */
internal class WorkshopThreadStore(private val projects: CraftProjectStore) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun read(projectId: String, photo: Boolean): List<WorkshopMessage> =
        withContext(Dispatchers.IO) {
            val file = file(projectId)
            if (!file.exists()) return@withContext emptyList()
            check(
                Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1L..MAX_BYTES
            )
            val bytes =
                Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { input ->
                    java.io.DataInputStream(input).use { data ->
                        ByteArray(file.length().toInt()).also {
                            data.readFully(it)
                            check(data.read() == -1)
                        }
                    }
                }
            val thread =
                json.decodeFromString(
                    WorkshopTranscript.serializer(),
                    bytes.decodeToString(throwOnInvalidSequence = true),
                )
            check(thread.version == 1 && thread.messages.size <= WorkshopCards.MAX_MESSAGES)
            check(
                thread.messages.zipWithNext().all { (a, b) -> a.id < b.id } &&
                    thread.messages.all {
                        it.id in 1L until Long.MAX_VALUE &&
                            it.text.length <= WorkshopCards.MAX_REPLY
                    }
            )
            thread.messages.map { entry ->
                val cards = entry.cards.take(2).filter { WorkshopCards.accepts(it, photo) }
                entry.copy(
                    cards = cards,
                    workflows =
                        entry.workflows.take(2 - cards.size).filter {
                            WorkshopCards.accepts(it, photo)
                        },
                    modelName = entry.modelName?.take(120),
                )
            }
        }

    suspend fun write(projectId: String, messages: List<WorkshopMessage>) =
        withContext(Dispatchers.IO) {
            val bytes =
                json
                    .encodeToString(
                        WorkshopTranscript.serializer(),
                        WorkshopTranscript(messages = messages),
                    )
                    .encodeToByteArray()
            check(bytes.size <= MAX_BYTES)
            CraftPublicationAtomicFileWriter.write(file(projectId), bytes)
        }

    private fun file(projectId: String): File =
        File(projects.directory(projectId), "workshop-chat.json").also { target ->
            check(
                listOf("", ".new", ".bak").none {
                    Files.isSymbolicLink(File(target.path + it).toPath())
                }
            )
        }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}
