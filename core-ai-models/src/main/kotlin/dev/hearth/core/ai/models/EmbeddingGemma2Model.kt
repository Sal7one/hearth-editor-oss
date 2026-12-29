package dev.hearth.core.ai.models

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException

/** This descriptor is one reviewed model artifact, not a mutable Hugging Face HEAD. */
object EmbeddingGemma2Model {
    const val fileName = "embeddinggemma-2-text-vision-440m.litertlm"
    const val repository = "litert-community/embeddinggemma-2-text-vision-440m-litert-lm"
    const val revision = "e301f74d5551b0c2641bd5cb4652a76239d5c5f8"
    const val byteCount = 387710976L
    const val sha256 = "92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0"
    const val license = "Apache-2.0"
    const val downloadUrl = "https://huggingface.co/$repository/resolve/$revision/$fileName"

    /** Android owns the source SAF permission; this utility never opens a URL. */
    fun install(
        source: InputStream,
        privateDirectory: File,
        cancelled: () -> Boolean = { false },
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): File {
        check(privateDirectory.isDirectory || privateDirectory.mkdirs()) {
            "Could not create private model directory"
        }
        require(privateDirectory.usableSpace > byteCount + 64L * 1024 * 1024) {
            "Not enough space to stage the verified model"
        }
        val temporary = File(privateDirectory, ".${UUID.randomUUID()}.partial")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var copied = 0L
            FileOutputStream(temporary).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancelled()) throw CancellationException("Model installation cancelled")
                    val size = source.read(buffer)
                    if (size < 0) break
                    if (size == 0) continue
                    require(copied + size <= byteCount) {
                        "Model is larger than the pinned artifact"
                    }
                    digest.update(buffer, 0, size)
                    output.write(buffer, 0, size)
                    copied += size
                    progress(copied, byteCount)
                }
                require(copied == byteCount) { "Model length does not match the pinned artifact" }
                require(digest.digest().hex() == sha256) {
                    "Model SHA-256 does not match the pinned artifact"
                }
                output.fd.sync()
            }
            if (cancelled()) throw CancellationException("Model installation cancelled")
            val destination = File(privateDirectory, fileName)
            Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return destination
        } finally {
            temporary.delete()
        }
    }

    fun verify(file: File, cancelled: () -> Boolean = { false }) {
        require(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() == byteCount) {
            "Install the exact pinned EmbeddingGemma 2 text/vision model first"
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            var read = 0L
            while (true) {
                if (cancelled()) throw CancellationException("Model verification cancelled")
                val count = input.read(buffer)
                if (count < 0) break
                read += count
                require(read <= byteCount) { "Model changed while verifying" }
                if (count > 0) digest.update(buffer, 0, count)
            }
            require(read == byteCount) { "Model changed while verifying" }
        }
        require(digest.digest().hex() == sha256) { "Installed model SHA-256 changed" }
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
}
