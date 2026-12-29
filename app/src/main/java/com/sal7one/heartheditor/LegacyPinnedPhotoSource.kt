package com.sal7one.heartheditor

import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.Closeable
import java.nio.file.Path

/** A source handle held through the copy and recheck. It does not exclude in-place writes. */
internal interface LegacyPinnedPhotoSource : Closeable {
    val size: Long
    fun readAt(buffer: ByteArray, offset: Long): Int
    fun verifyPathAndIdentity()
}

/** Final-component no-follow plus open-inode identity; parents still need exclusive app ownership. */
internal fun openLegacyPinnedPhotoSource(path: Path): LegacyPinnedPhotoSource {
    val name = path.toString()
    val fd = Os.open(name, OsConstants.O_RDONLY or OsConstants.O_CLOEXEC or
        OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK, 0)
    try {
        val opened = Os.fstat(fd)
        require(OsConstants.S_ISREG(opened.st_mode) && opened.st_size in 1L..64L * 1024 * 1024)
        fun same(observed: StructStat): Boolean = OsConstants.S_ISREG(observed.st_mode) &&
            observed.st_dev == opened.st_dev && observed.st_ino == opened.st_ino &&
            observed.st_size == opened.st_size && observed.st_mtim == opened.st_mtim && observed.st_ctim == opened.st_ctim
        require(same(Os.lstat(name))) { "Source changed while opening" }
        return object : LegacyPinnedPhotoSource {
            override val size = opened.st_size
            override fun readAt(buffer: ByteArray, offset: Long): Int {
                require(offset in 0..size)
                return Os.pread(fd, buffer, 0, minOf(buffer.size.toLong(), size - offset).toInt(), offset)
            }
            override fun verifyPathAndIdentity() {
                require(same(Os.fstat(fd)) && same(Os.lstat(name))) { "Source changed during copy" }
            }
            override fun close() { Os.close(fd) }
        }
    } catch (failure: Throwable) {
        runCatching { Os.close(fd) }
        throw failure
    }
}
