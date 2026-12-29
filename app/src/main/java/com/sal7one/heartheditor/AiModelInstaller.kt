package com.sal7one.heartheditor

import android.content.Context
import dev.hearth.core.ai.models.D3EdgeArtifacts
import dev.hearth.core.ai.models.D3EdgeDownload
import dev.hearth.core.ai.models.D3EdgeInstaller
import dev.hearth.core.ai.models.EmbeddingGemma2Model
import dev.hearth.core.ai.models.PinnedModelDownload
import dev.hearth.core.ai.models.ResumableDownloadProgress
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.CancellationException

/** Marker is discovery only. Inference and Verify both check the pinned hashes. */
internal fun d3PublishedDirectories(root: File): List<File> {
    if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) return emptyList()
    return root.listFiles()?.asSequence()?.filter { it.name.startsWith("d3-edge-") }
        ?.filter(D3EdgeInstaller::isPublished)?.sortedBy { it.name }?.take(256)?.toList().orEmpty()
}

/** The installer only accepts an existing private root; a fresh app install has none yet. */
private fun d3InstallRoot(root: File): File {
    check(Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) || root.mkdirs()) { "Cannot create D3 model storage" }
    return root
}

internal fun installAiModel(
    context: Context,
    transfer: AiModelTransfer,
    waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
    onStatus: (ResumableDownloadProgress) -> Unit = {},
    progress: (Long, Long) -> Unit,
) {
    val resolver = context.contentResolver
    val modelDirectory = File(context.filesDir, "decision-models")
    val d3Root = File(context.filesDir, "d3-models")
    val cancelled = transfer::isCancelled
    when (transfer.backend) {
        CraftAssistantBackend.EMBEDDING_GEMMA -> when (val input = transfer.input) {
            AiModelInput.Download -> PinnedModelDownload.embeddingGemma2(
                privateDirectory = modelDirectory,
                cancellation = transfer.network,
                waitForNetwork = waitForNetwork,
                onStatus = onStatus,
                progress = progress,
            )
            AiModelInput.Verify -> EmbeddingGemma2Model.verify(
                File(modelDirectory, EmbeddingGemma2Model.fileName), cancelled,
            )
            is AiModelInput.GemmaDocument -> {
                // Use the same owned provider stream as D3 so cancellation closes stalled reads.
                val source = D3OwnedDocumentStream(
                    checkNotNull(resolver.openInputStream(input.uri)) { "Cannot open model file" }
                )
                transfer.documents.attach(source)
                try {
                    source.use { stream ->
                        EmbeddingGemma2Model.install(object : java.io.InputStream() {
                            override fun read() = error("Use a bounded buffer to read model data")
                            override fun read(b: ByteArray, offset: Int, length: Int): Int =
                                stream.read(b, offset, length)
                        }, modelDirectory, cancelled, progress)
                    }
                } finally {
                    transfer.documents.detach(source)
                }
            }
            is AiModelInput.D3Documents -> error("Choose EmbeddingGemma model data")
        }
        CraftAssistantBackend.D3_EDGE -> when (val input = transfer.input) {
            AiModelInput.Download -> D3EdgeDownload.install(
                privateRoot = d3InstallRoot(d3Root),
                cancellation = transfer.network,
                waitForNetwork = waitForNetwork,
                onStatus = onStatus,
                progress = progress,
            )
            AiModelInput.Verify -> {
                val verified = d3PublishedDirectories(d3Root).any { candidate ->
                    if (cancelled()) throw CancellationException("Model verification cancelled")
                    try {
                        D3EdgeArtifacts.verify(candidate, cancelled)
                        true
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        false
                    }
                }
                check(verified) { "No D3 bundle passed integrity verification" }
            }
            is AiModelInput.D3Documents -> {
                D3DocumentPart(resolver, input.model, true, transfer.documents).use { model ->
                    D3DocumentPart(resolver, input.projector, false, transfer.documents).use { projector ->
                        D3EdgeInstaller.install(d3InstallRoot(d3Root), model, projector, cancelled, progress)
                    }
                }
            }
            is AiModelInput.GemmaDocument -> error("Choose both pinned D3 files")
        }
    }
}
