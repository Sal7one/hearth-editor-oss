package com.sal7one.heartheditor

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Private assistant previews only. Each live copy keeps a process-visible exclusive file lock. */
internal object CraftAssistantPreviewFiles {
    private val localLock = Any()
    private val initialized = mutableSetOf<String>()
    private val lockName = Regex("preview-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.lock")
    private val markerBytes = "hearth-assistant-preview-v1\n".toByteArray(Charsets.UTF_8)

    class Lease internal constructor(val file: File, private val marker: File, private val channel: FileChannel,
        private val lock: FileLock) : Closeable {
        private val closed = AtomicBoolean(false)
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            synchronized(localLock) {
                val removed = runCatching {
                    check(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || Files.notExists(file.toPath(), NOFOLLOW_LINKS))
                    Files.deleteIfExists(file.toPath())
                    Files.notExists(file.toPath(), NOFOLLOW_LINKS)
                }.getOrDefault(false)
                if (removed) runCatching { Files.deleteIfExists(marker.toPath()) }
                runCatching { lock.release() }
                runCatching { channel.close() }
            }
        }
    }

    /** Call off Main. Old root-cache files are intentionally not touched. */
    fun create(cache: File): Lease = synchronized(localLock) {
        val root = File(cache, "craft-assistant-previews")
        if (!root.exists()) check(root.mkdir() || root.isDirectory) { "Cannot create preview storage" }
        check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) { "Unsafe preview storage" }
        val setup = root.toPath().resolve(".setup.lock")
        FileChannel.open(setup, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
            channel.lock().use {
                val key = root.absolutePath
                if (key !in initialized) {
                    cleanup(root)
                    initialized += key
                }
                val name = "preview-${UUID.randomUUID()}"
                val marker = File(root, "$name.lock")
                val image = File(root, "$name.png")
                val previewChannel = FileChannel.open(marker.toPath(), CREATE_NEW, WRITE, NOFOLLOW_LINKS)
                var imageCreated = false
                try {
                    val previewLock = previewChannel.lock()
                    try {
                        val signature = ByteBuffer.wrap(markerBytes)
                        while (signature.hasRemaining()) check(previewChannel.write(signature) > 0)
                        previewChannel.force(true)
                        Files.createFile(image.toPath())
                        imageCreated = true
                        Lease(image, marker, previewChannel, previewLock)
                    } catch (failure: Throwable) {
                        previewLock.release()
                        throw failure
                    }
                } catch (failure: Throwable) {
                    val imageRemoved = !imageCreated || runCatching {
                        Files.deleteIfExists(image.toPath())
                        Files.notExists(image.toPath(), NOFOLLOW_LINKS)
                    }.getOrDefault(false)
                    runCatching { previewChannel.close() }
                    if (imageRemoved) runCatching { Files.deleteIfExists(marker.toPath()) }
                    throw failure
                }
            }
        }
    }

    // Runs under a cross-process setup lock, before this process creates its first new preview.
    // A preview whose marker is locked by any live process is skipped. Unknown entries are kept.
    private fun cleanup(root: File) {
        Files.newDirectoryStream(root.toPath()).use { entries ->
            var visited = 0
            for (path in entries) {
                if (++visited > 512) break
                val name = path.fileName.toString()
                if (!lockName.matches(name) || !Files.isRegularFile(path, NOFOLLOW_LINKS)) continue
                val image = root.toPath().resolve(name.removeSuffix(".lock") + ".png")
                try {
                    FileChannel.open(path, READ, WRITE, NOFOLLOW_LINKS).use { channel ->
                        val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
                        lock?.use preview@{
                            if (channel.size() != markerBytes.size.toLong()) return@preview
                            val signature = ByteBuffer.allocate(markerBytes.size)
                            while (signature.hasRemaining()) if (channel.read(signature) <= 0) return@preview
                            if (!signature.array().contentEquals(markerBytes)) return@preview
                            if (!Files.isRegularFile(image, NOFOLLOW_LINKS) && !Files.notExists(image, NOFOLLOW_LINKS)) return@preview
                            if (Files.isRegularFile(image, NOFOLLOW_LINKS)) Files.deleteIfExists(image)
                            Files.deleteIfExists(path)
                        }
                    }
                } catch (_: Exception) { /* Preserve entries that cannot safely be inspected. */ }
            }
        }
    }
}
