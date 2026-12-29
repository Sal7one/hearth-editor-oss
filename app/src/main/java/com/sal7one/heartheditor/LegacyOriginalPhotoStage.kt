package com.sal7one.heartheditor

import dev.hearth.editor.core.LegacyOriginalPhotoCopyEligibility
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal sealed interface LegacyOriginalPhotoStageResult {
    /** A byte-copy of source media only. No native project, history or visual parity is implied. */
    data class Staged(val directory: File, val photo: File, val sha256: String, val bytes: Long) : LegacyOriginalPhotoStageResult
    data object SourceOwnershipUnavailable : LegacyOriginalPhotoStageResult
    data object NotEligible : LegacyOriginalPhotoStageResult
    data object SourceUnavailableOrChanged : LegacyOriginalPhotoStageResult
}

internal enum class LegacyOriginalStageState { INCOMPLETE_OR_UNKNOWN, READY_MARKER_UNVERIFIED }
internal data class LegacyOriginalStageIncident(val directory: File, val state: LegacyOriginalStageState)
internal data class LegacyOriginalStageInventory(val incidents: List<LegacyOriginalStageIncident>, val truncated: Boolean, val unreadable: Boolean)

/**
 * Future import prerequisite, not registered in UI. The caller supplies existing app-private
 * sibling roots. Production copy acquires the disabled migration lease before inspecting source;
 * external writers still require exclusion before the gate can ever be enabled. Metadata and
 * repeated hashes detect many changes but cannot prove an inode was never concurrently mutated.
 * Cancellation/failure attempts to remove only files created in this invocation, never source or
 * old stages. Process death or cleanup failure can leave a discoverable unclaimed staging folder;
 * an unverified ready marker is never itself a Craft project or permission to import.
 */
internal object LegacyOriginalPhotoStage {
    private const val MAX_PHOTO_BYTES = 64L * 1024 * 1024

    suspend fun copy(library: File, stagingRoot: File, reviewed: LegacyCraftSurvey.Observed): LegacyOriginalPhotoStageResult {
        val lease = LegacyWriterOwnership.tryMigrationLease()
            ?: return LegacyOriginalPhotoStageResult.SourceOwnershipUnavailable
        try { return copyUnderLease(library, stagingRoot, reviewed, ::openLegacyPinnedPhotoSource) } finally { lease.close() }
    }

    /** Isolated gate for source fixtures only; never used by the application workflow. */
    internal suspend fun copyWithGateForTest(library: File, stagingRoot: File, reviewed: LegacyCraftSurvey.Observed,
        gate: LegacyWriterGate, openSource: (Path) -> LegacyPinnedPhotoSource,
        afterReadyForTest: () -> Unit = {}): LegacyOriginalPhotoStageResult {
        val lease = gate.tryExclusive() ?: return LegacyOriginalPhotoStageResult.SourceOwnershipUnavailable
        try { return copyUnderLease(library, stagingRoot, reviewed, openSource, afterReadyForTest) } finally { lease.close() }
    }

    private suspend fun copyUnderLease(library: File, stagingRoot: File, reviewed: LegacyCraftSurvey.Observed,
        openSource: (Path) -> LegacyPinnedPhotoSource,
        afterReadyForTest: () -> Unit = {}): LegacyOriginalPhotoStageResult {
        val ownedStage = AtomicReference<Path?>(null)
        try {
            return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            context.ensureActive()
            val eligibility = reviewed.originalPhotoCopy as? LegacyOriginalPhotoCopyEligibility.Eligible
                ?: return@withContext LegacyOriginalPhotoStageResult.NotEligible
            if (LegacyCraftSurveyor.inspect(library, reviewed.projectId) != reviewed)
                return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            if (!Files.isDirectory(library.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                !Files.isDirectory(stagingRoot.toPath(), LinkOption.NOFOLLOW_LINKS))
                return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            val libraryPath = runCatching { library.canonicalFile.toPath() }.getOrNull()
                ?: return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            val stagePath = runCatching { stagingRoot.canonicalFile.toPath() }.getOrNull()
                ?: return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            if (stagePath.startsWith(libraryPath) || libraryPath.startsWith(stagePath))
                return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            val parts = eligibility.relativePath.split('/')
            if (parts.size != 2 || parts[0] != "assets" || parts[1].isBlank() || parts[1] in setOf(".", ".."))
                return@withContext LegacyOriginalPhotoStageResult.NotEligible
            val folder = File(library, reviewed.projectId)
            val assets = File(folder, "assets")
            if (!Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                !Files.isDirectory(assets.toPath(), LinkOption.NOFOLLOW_LINKS))
                return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            val source = File(assets, parts[1]).toPath()
            val stage = runCatching { Files.createTempDirectory(stagePath, "original-photo-") }.getOrNull()
                ?: return@withContext LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            ownedStage.set(stage)
            val partial = stage.resolve("source.partial")
            val complete = stage.resolve("source")
            var published = false
            try {
                writeMarker(stage.resolve("pending.json"), buildJsonObject {
                    put("version", 1); put("kind", "original_photo_copy_only")
                    put("sourceProject", reviewed.projectId); put("sourceMirrorSha256", reviewed.mirrorSha256)
                }.toString())
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                val sourceHash = openSource(source).use { input ->
                    require(input.size in 1..MAX_PHOTO_BYTES)
                    FileChannel.open(partial, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                        LinkOption.NOFOLLOW_LINKS).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (count < input.size) {
                            context.ensureActive()
                            val n = input.readAt(buffer, count)
                            require(n > 0 && n <= buffer.size && n.toLong() <= input.size - count)
                            count += n
                            digest.update(buffer, 0, n)
                            val chunk = ByteBuffer.wrap(buffer, 0, n)
                            while (chunk.hasRemaining()) check(output.write(chunk) > 0)
                        }
                        output.force(true)
                    }
                    val copiedHash = digest.digest()
                    input.verifyPathAndIdentity()
                    require(hashPinned(input, context).contentEquals(copiedHash))
                    input.verifyPathAndIdentity()
                    copiedHash
                }
                require(hash(partial.toFile(), count, context).contentEquals(sourceHash))
                require(LegacyCraftSurveyor.inspect(library, reviewed.projectId) == reviewed)
                context.ensureActive()
                val sha = sourceHash.joinToString("") { "%02x".format(it.toInt() and 255) }
                Files.move(partial, complete, StandardCopyOption.ATOMIC_MOVE)
                writeMarker(stage.resolve("ready.pending"), buildJsonObject {
                    put("version", 1); put("kind", "original_photo_copy_only"); put("sha256", sha); put("bytes", count)
                }.toString())
                context.ensureActive()
                Files.move(stage.resolve("ready.pending"), stage.resolve("ready.json"), StandardCopyOption.ATOMIC_MOVE)
                afterReadyForTest()
                context.ensureActive()
                published = true
                LegacyOriginalPhotoStageResult.Staged(stage.toFile(), complete.toFile(), sha, count)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LegacyOriginalPhotoStageResult.SourceUnavailableOrChanged
            } finally {
                if (!published) {
                    cleanupOwnedStage(stage)
                }
            }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // withContext may discard a successful result if cancellation wins at the handoff.
            // Until return to the caller, this invocation retains ownership of that stage.
            withContext(NonCancellable + Dispatchers.IO) { ownedStage.get()?.let(::cleanupOwnedStage) }
            throw cancelled
        }
    }

    /** Read-only recovery inventory; markers are not verified and no stage is auto-imported. */
    fun inventory(stagingRoot: File): LegacyOriginalStageInventory {
        if (!Files.isDirectory(stagingRoot.toPath(), LinkOption.NOFOLLOW_LINKS))
            return LegacyOriginalStageInventory(emptyList(), false,
                !Files.notExists(stagingRoot.toPath(), LinkOption.NOFOLLOW_LINKS))
        var enumerationTruncated = false
        val folders = try {
            Files.newDirectoryStream(stagingRoot.toPath()).use { entries ->
                val found = mutableListOf<File>()
                var visited = 0
                for (entry in entries) {
                    if (++visited > 1024) { enumerationTruncated = true; break }
                    if (!entry.fileName.toString().startsWith("original-photo-")) continue
                    found += entry.toFile()
                    if (found.size == 257) break
                }
                found.sortedBy { it.name }
            }
        } catch (_: Exception) { return LegacyOriginalStageInventory(emptyList(), false, true) }
        return LegacyOriginalStageInventory(folders.take(256).map { folder ->
            val ready = Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                Files.isRegularFile(File(folder, "ready.json").toPath(), LinkOption.NOFOLLOW_LINKS)
            LegacyOriginalStageIncident(folder, if (ready) LegacyOriginalStageState.READY_MARKER_UNVERIFIED
                else LegacyOriginalStageState.INCOMPLETE_OR_UNKNOWN)
        }, enumerationTruncated || folders.size > 256, false)
    }

    private fun writeMarker(path: Path, text: String) {
        val buffer = ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8))
        FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use {
            while (buffer.hasRemaining()) check(it.write(buffer) > 0)
            it.force(true)
        }
    }

    private fun cleanupOwnedStage(stage: Path) {
        // Do not traverse a stage directory that has visibly become a symlink. Parent ownership
        // is still required; this check alone does not make pathname races impossible.
        if (!Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS)) return
        listOf("source.partial", "source", "pending.json", "ready.pending", "ready.json").forEach {
            runCatching { Files.deleteIfExists(stage.resolve(it)) }
        }
        runCatching { Files.deleteIfExists(stage) }
    }

    private fun hash(file: File, expectedSize: Long, context: kotlin.coroutines.CoroutineContext): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        Files.newInputStream(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                count += n
                require(count <= expectedSize)
                digest.update(buffer, 0, n)
            }
        }
        require(count == expectedSize)
        return digest.digest()
    }

    private fun hashPinned(source: LegacyPinnedPhotoSource, context: kotlin.coroutines.CoroutineContext): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var count = 0L
        while (count < source.size) {
            context.ensureActive()
            val n = source.readAt(buffer, count)
            require(n > 0 && n <= buffer.size && n.toLong() <= source.size - count)
            digest.update(buffer, 0, n)
            count += n
        }
        return digest.digest()
    }
}
