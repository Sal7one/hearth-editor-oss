package dev.hearth.core.ai.models

import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Resumable network downloader for declared pinned model DATA; editing inference never uses this helper. */
object PinnedModelDownload {
    private const val RESUME_DIR = ".resume-gemma2"

    fun partialBytes(privateDirectory: File): Long {
        val part = File(File(privateDirectory, RESUME_DIR), "${EmbeddingGemma2Model.fileName}.part")
        return if (part.isFile && !Files.isSymbolicLink(part.toPath())) {
            part.length().coerceIn(0L, EmbeddingGemma2Model.byteCount)
        } else {
            0L
        }
    }

    fun discardPartial(privateDirectory: File) {
        val dir = File(privateDirectory, RESUME_DIR)
        if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return
        dir.listFiles()?.forEach { runCatching { Files.deleteIfExists(it.toPath()) } }
        runCatching { Files.deleteIfExists(dir.toPath()) }
    }

    fun embeddingGemma2(
        privateDirectory: File,
        cancelled: () -> Boolean = { false },
        cancellation: D3DownloadCancellation? = null,
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
        onStatus: (ResumableDownloadProgress) -> Unit = {},
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): File {
        check(privateDirectory.isDirectory || privateDirectory.mkdirs()) {
            "Could not create private model directory"
        }
        val effectiveCancel = cancellation ?: D3DownloadCancellation()
        if (cancelled()) effectiveCancel.cancel()
        val stageDir = File(privateDirectory, RESUME_DIR)
        val partFile = File(stageDir, "${EmbeddingGemma2Model.fileName}.part")

        ResumableModelDownloader.downloadToPart(
            url = URL(EmbeddingGemma2Model.downloadUrl),
            partFile = partFile,
            expectedBytes = EmbeddingGemma2Model.byteCount,
            expectedSha256 = EmbeddingGemma2Model.sha256,
            label = "EmbeddingGemma 2",
            requireGgufMagic = false,
            cancellation = effectiveCancel,
            waitForNetwork = waitForNetwork,
        ) { p ->
            if (cancelled()) effectiveCancel.cancel()
            progress(p.doneBytes, p.totalBytes)
            onStatus(p)
        }
        effectiveCancel.check()

        val destination = File(privateDirectory, EmbeddingGemma2Model.fileName)
        Files.move(
            partFile.toPath(),
            destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
        discardPartial(privateDirectory)
        return destination
    }
}
