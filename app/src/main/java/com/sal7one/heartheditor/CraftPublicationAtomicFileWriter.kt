package com.sal7one.heartheditor

import android.util.AtomicFile
import java.io.File

/** Android implementation of the publication journal's injected atomic write boundary. */
internal object CraftPublicationAtomicFileWriter : CraftPublicationAtomicWriter {
    override fun write(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }
}
