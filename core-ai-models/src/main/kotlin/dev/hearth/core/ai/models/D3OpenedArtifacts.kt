package dev.hearth.core.ai.models

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Keeps the verified inodes alive until the engine has closed. The proc paths reopen those same
 * inodes, including when the bundle or either pathname is renamed after verification. This does
 * not stop another writer from changing those inodes while they are open or memory mapped.
 * Caller must own the private bundle and prevent concurrent mutation until this lease closes.
 */
internal class D3OpenedArtifacts private constructor(
    private val directory: ParcelFileDescriptor,
    private val model: ParcelFileDescriptor,
    private val projector: ParcelFileDescriptor,
) : Closeable {
    val modelPath: File get() = File("/proc/self/fd/${model.fd}")
    val projectorPath: File get() = File("/proc/self/fd/${projector.fd}")

    fun verify(cancelled: () -> Boolean) {
        verifyD3Descriptor(model, D3EdgeModel.modelBytes, D3EdgeModel.modelSha256, cancelled)
        verifyD3Descriptor(projector, D3EdgeModel.projectorBytes, D3EdgeModel.projectorSha256, cancelled)
    }

    /**
     * Device, inode, size and change times of both files. A process that has hashed these exact
     * files once can recognise them again without reading 922 MB for every session.
     */
    fun identity(): String = listOf(model, projector).joinToString("|") { file ->
        val stat = Os.fstat(file.fileDescriptor)
        "${stat.st_dev}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}:${stat.st_ctime}"
    }

    override fun close() {
        try { projector.close() } finally {
            try { model.close() } finally { directory.close() }
        }
    }

    companion object {
        fun open(root: File): D3OpenedArtifacts {
            val dir = openD3Descriptor(root.absolutePath, directory = true)
            try {
                // Resolve all children relative to this still-open directory, not its old name.
                val prefix = "/proc/self/fd/${dir.fd}/"
                openD3Descriptor(prefix + D3EdgeInstaller.READY_FILE).use { marker ->
                    require(OsConstants.S_ISREG(Os.fstat(marker.fileDescriptor).st_mode)) {
                        "D3 model installation is incomplete"
                    }
                }
                val model = openD3Descriptor(prefix + D3EdgeModel.modelName)
                try {
                    val projector = openD3Descriptor(prefix + D3EdgeModel.projectorName)
                    return D3OpenedArtifacts(dir, model, projector)
                } catch (failure: Throwable) {
                    model.close()
                    throw failure
                }
            } catch (failure: Throwable) {
                dir.close()
                throw failure
            }
        }
    }
}

internal fun openD3Descriptor(path: String, directory: Boolean = false): ParcelFileDescriptor {
    // Avoid hanging on a FIFO before the subsequent regular-file/directory checks.
    val flags = OsConstants.O_RDONLY or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
    val raw = Os.open(path, flags, 0)
    try {
        if (directory) require(OsConstants.S_ISDIR(Os.fstat(raw).st_mode)) { "Invalid D3 model directory" }
        return ParcelFileDescriptor.dup(raw)
    } finally { Os.close(raw) }
}

internal fun verifyD3Descriptor(
    file: ParcelFileDescriptor,
    expectedSize: Long,
    expectedSha256: String,
    cancelled: () -> Boolean,
) {
    val fd = file.fileDescriptor
    val stat = Os.fstat(fd)
    require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size == expectedSize) { "Invalid D3 artifact" }
    Os.lseek(fd, 0, OsConstants.SEEK_SET)
    val digest = MessageDigest.getInstance("SHA-256")
    var count = 0L
    FileInputStream(Os.dup(fd)).use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            if (cancelled()) throw CancellationException("D3 verification cancelled")
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            count += n
            require(count <= expectedSize) { "D3 artifact changed while verifying" }
            digest.update(buffer, 0, n)
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    require(count == expectedSize && Os.fstat(fd).st_size == expectedSize && actual == expectedSha256) {
        "D3 artifact does not match the pinned SHA-256"
    }
    // dup shares the held descriptor's offset; do not leave it at EOF for a loader.
    Os.lseek(fd, 0, OsConstants.SEEK_SET)
}
