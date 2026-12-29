package com.sal7one.heartheditor

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Consistency of staged bytes only: this does not prove source identity, freshness or safety. */
internal sealed interface LegacyStageReview {
    data class Consistent(val projectId: String, val bytes: Long, val copySha256: String) : LegacyStageReview
    data object IncompleteOrUnsafe : LegacyStageReview
}

internal object LegacyStageReviewer {
    private val stageName = Regex("original-photo-[A-Za-z0-9_-]{1,80}")
    private val projectId = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private val sha256 = Regex("[a-f0-9]{64}")
    private const val MAX_BYTES = 64L * 1024 * 1024

    /** Caller runs off the UI thread. Never opens a legacy source or mutates any staged file. */
    suspend fun review(stagingRoot: File, name: String): LegacyStageReview {
        if (!stageName.matches(name)) return LegacyStageReview.IncompleteOrUnsafe
        val root = stagingRoot.toPath()
        val stage = root.resolve(name)
        if (!Files.isDirectory(root, NOFOLLOW_LINKS) || !Files.isDirectory(stage, NOFOLLOW_LINKS))
            return LegacyStageReview.IncompleteOrUnsafe
        return try {
            val pending = marker(stage.resolve("pending.json").toFile())
            val ready = marker(stage.resolve("ready.json").toFile())
            require(pending.keys == setOf("version", "kind", "sourceProject", "sourceMirrorSha256"))
            require(ready.keys == setOf("version", "kind", "sha256", "bytes"))
            fun JsonObject.versionValid() = this["version"]?.jsonPrimitive?.let { !it.isString && it.intOrNull == 1 } == true
            fun JsonObject.text(name: String): String = this[name]?.jsonPrimitive?.takeIf { it.isString }?.content ?: error("marker field")
            require(pending.versionValid() && ready.versionValid())
            require(pending.text("kind") == "original_photo_copy_only" && ready.text("kind") == "original_photo_copy_only")
            val id = pending.text("sourceProject")
            require(projectId.matches(id) && sha256.matches(pending.text("sourceMirrorSha256")))
            val expectedHash = ready.text("sha256")
            val expectedBytes = ready["bytes"]?.jsonPrimitive?.takeUnless { it.isString }?.longOrNull ?: error("marker size")
            require(sha256.matches(expectedHash) && expectedBytes in 1..MAX_BYTES)
            val path = stage.resolve("source")
            val before = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(before.isRegularFile && before.size() == expectedBytes)
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    count += n
                    require(count <= expectedBytes)
                    digest.update(buffer, 0, n)
                }
            }
            val after = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(after.isRegularFile && before.fileKey() == after.fileKey() && before.size() == after.size() &&
                before.lastModifiedTime() == after.lastModifiedTime() && count == expectedBytes)
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(actual == expectedHash)
            LegacyStageReview.Consistent(id, count, actual)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
          catch (_: Exception) { LegacyStageReview.IncompleteOrUnsafe }
    }

    private fun marker(file: File): JsonObject {
        val path = file.toPath()
        val before = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(before.isRegularFile && before.size() in 1L..4096L)
        val bytes = Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                require(out.size() + n <= 4096)
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        val after = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(after.isRegularFile && before.fileKey() == after.fileKey() && before.size() == after.size() &&
            before.lastModifiedTime() == after.lastModifiedTime() && bytes.size.toLong() == after.size())
        val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return Json.parseToJsonElement(text) as? JsonObject ?: error("marker object")
    }
}
