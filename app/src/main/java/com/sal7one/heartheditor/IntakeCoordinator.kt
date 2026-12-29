package com.sal7one.heartheditor

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.core.content.FileProvider
import dev.hearth.core.data.HearthRepositories
import dev.hearth.core.data.getOrThrow
import dev.hearth.core.model.JobKind
import dev.hearth.core.model.JobRecord
import dev.hearth.core.model.JobState
import dev.hearth.editor.core.ProjectKind
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

internal data class DirectIntakeUi(
    val requestUrl: String? = null,
    val probe: DirectMp4Source.Probe? = null,
    val resolving: Boolean = false,
    val selectedFormatId: String? = null,
    val duplicateProjectId: String? = null,
    val duplicateRoutePending: Boolean = false,
    val job: JobRecord? = null,
    val projectId: String? = null,
    val stage: String = "Waiting",
    val bytes: Long = 0,
    val totalBytes: Long? = null,
    val error: String? = null,
    val cancelAllowed: Boolean = false,
)

/** Process-owned online job. A stopped process is recovered as Interrupted by JobRepository. */
internal class IntakeCoordinator(
    context: Context,
    private val projects: ProjectStore,
    private val repositories: () -> HearthRepositories?,
    private val onImported: suspend () -> Unit,
    private val source: DirectMp4Source = DirectMp4Source(),
) {
    private val app = context.applicationContext
    private val receipts = IntakeReceiptStore(File(app.filesDir, "intake"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(DirectIntakeUi())
    val ui = mutable.asStateFlow()
    private var resolveJob: Job? = null
    private var transferJob: Job? = null
    private var resolveGeneration = 0L
    private val commitLock = Any()
    private var cancellationRequested = false
    private var cancellationAllowed = false

    fun close() = scope.cancel()

    fun invalidate() {
        resolveGeneration++
        resolveJob?.cancel()
        mutable.value =
            mutable.value.copy(
                requestUrl = null,
                probe = null,
                resolving = false,
                selectedFormatId = null,
                duplicateProjectId = null,
                duplicateRoutePending = false,
                error = null,
            )
    }

    fun resolve(url: String) {
        invalidate()
        val generation = resolveGeneration
        val requestUrl = url.trim()
        mutable.value = mutable.value.copy(requestUrl = requestUrl, resolving = true)
        resolveJob = scope.launch {
            try {
                val task = currentCoroutineContext()
                val found =
                    withContext(Dispatchers.IO) { source.probe(url) { task.ensureActive() } }
                val duplicate = withContext(Dispatchers.IO) { findVerifiedCopy(requestUrl) }
                if (generation == resolveGeneration)
                    mutable.value =
                        mutable.value.copy(
                            probe = found,
                            resolving = false,
                            duplicateProjectId = duplicate,
                            duplicateRoutePending = duplicate != null,
                        )
            } catch (error: Exception) {
                if (error is CancellationException) return@launch
                if (generation == resolveGeneration)
                    mutable.value =
                        mutable.value.copy(
                            resolving = false,
                            error = error.message ?: "Cannot check this link",
                        )
            }
        }
    }

    fun selectFormat(id: String) {
        if (id == FORMAT_ID && mutable.value.probe != null)
            mutable.value = mutable.value.copy(selectedFormatId = id, error = null)
    }

    fun consumeDuplicateRoute() {
        mutable.value = mutable.value.copy(duplicateRoutePending = false)
    }

    fun startDownload(): Boolean {
        val probe = mutable.value.probe ?: return false
        val requestUrl = mutable.value.requestUrl ?: return false
        if (mutable.value.selectedFormatId != FORMAT_ID || transferJob?.isActive == true)
            return false
        val repo = repositories()?.jobs
        if (repo == null) {
            mutable.value = mutable.value.copy(error = "Jobs storage is unavailable")
            return false
        }
        mutable.value =
            mutable.value.copy(
                duplicateProjectId = null,
                duplicateRoutePending = false,
                job = null,
                projectId = null,
                stage = "Preparing download",
                error = null,
                bytes = 0,
                totalBytes = probe.estimatedBytes,
            )
        transferJob = scope.launch {
            val now = System.currentTimeMillis()
            val initial =
                JobRecord(
                    UUID.randomUUID().toString(),
                    JobKind.DOWNLOAD,
                    probe.title,
                    now,
                    state = JobState.QUEUED,
                )
            var recorded = false
            var importedId: String? = null
            var stageFile: File? = null
            try {
                withContext(Dispatchers.IO) {
                    receipts.writeAttempt(
                        initial.id,
                        IntakeReceiptStore.Attempt(requestUrl, probe),
                    )
                }
                repo.create(initial).getOrThrow()
                recorded = true
                mutable.value = mutable.value.copy(job = initial)
                val running =
                    repo
                        .transition(
                            initial.id,
                            JobState.QUEUED,
                            JobState.RUNNING,
                            System.currentTimeMillis(),
                        )
                        .getOrThrow()
                mutable.value = mutable.value.copy(job = running, stage = "Downloading video")
                synchronized(commitLock) {
                    cancellationRequested = false
                    cancellationAllowed = true
                }
                mutable.value = mutable.value.copy(cancelAllowed = true)
                val directory = withContext(Dispatchers.IO) { receipts.directory(initial.id) }
                val file = File(directory, safeMp4Name(probe.title))
                stageFile = file
                var lastRecordNs = 0L
                val task = currentCoroutineContext()
                val transfer =
                    withContext(Dispatchers.IO) {
                        source.download(
                            probe,
                            file,
                            progress = { bytes, total ->
                                task.ensureActive()
                                check(!synchronized(commitLock) { cancellationRequested }) {
                                    "Download cancelled"
                                }
                                check(file.usableSpace > IMPORT_FREE_SPACE_RESERVE_BYTES) {
                                    "Not enough free space for the download"
                                }
                                mutable.value =
                                    mutable.value.copy(bytes = bytes, totalBytes = total)
                                val time = System.nanoTime()
                                if (
                                    total != null &&
                                        total > 0 &&
                                        time - lastRecordNs >= 250_000_000L
                                ) {
                                    lastRecordNs = time
                                    val fraction = (bytes.toDouble() / total).coerceIn(0.0, 0.99)
                                    val updated = runBlocking {
                                        repo
                                            .transition(
                                                initial.id,
                                                JobState.RUNNING,
                                                JobState.RUNNING,
                                                System.currentTimeMillis(),
                                                progress = fraction,
                                            )
                                            .getOrThrow()
                                    }
                                    mutable.value = mutable.value.copy(job = updated)
                                }
                            },
                            cancelled = {
                                task.ensureActive()
                                check(!synchronized(commitLock) { cancellationRequested }) {
                                    "Download cancelled"
                                }
                            },
                        )
                    }
                mutable.value = mutable.value.copy(stage = "Checking video")
                withContext(Dispatchers.IO) { verifyTransfer(transfer) }
                synchronized(commitLock) {
                    if (cancellationRequested) throw CancellationException("Download cancelled")
                    cancellationAllowed = false
                }
                mutable.value =
                    mutable.value.copy(cancelAllowed = false, stage = "Saving to library")
                val imported =
                    withContext(NonCancellable + Dispatchers.IO) {
                        val uri =
                            FileProvider.getUriForFile(
                                app,
                                "${app.packageName}.shares",
                                transfer.file,
                            )
                        projects.import(uri, ProjectKind.VIDEO).also { project ->
                            importedId = project.id
                            receipts.write(
                                initial.id,
                                IntakeReceiptStore.Receipt(
                                    requestUrl,
                                    FORMAT_ID,
                                    project.id,
                                    transfer.bytes,
                                    transfer.sha256,
                                ),
                            )
                        }
                    }
                withContext(NonCancellable) {
                    val complete =
                        repo
                            .transition(
                                initial.id,
                                JobState.RUNNING,
                                JobState.SUCCEEDED,
                                System.currentTimeMillis(),
                                outputReference = "project:${imported.id}",
                                projectId = imported.id,
                            )
                            .getOrThrow()
                    mutable.value =
                        mutable.value.copy(
                            job = complete,
                            projectId = imported.id,
                            stage = "Ready",
                            cancelAllowed = false,
                        )
                    runCatching { onImported() }
                }
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    val cancelled =
                        error is CancellationException ||
                            synchronized(commitLock) { cancellationRequested }
                    val next =
                        if (cancelled && importedId == null) JobState.CANCELLED
                        else if (importedId != null) JobState.INTERRUPTED else JobState.FAILED
                    val detail = error.message ?: error.toString()
                    if (recorded) {
                        val old = repo.records.value.firstOrNull { it.id == initial.id }
                        if (old != null && !old.state.isTerminal) {
                            val updated =
                                runCatching {
                                        repo
                                            .transition(
                                                initial.id,
                                                old.state,
                                                next,
                                                System.currentTimeMillis(),
                                                error =
                                                    if (next == JobState.CANCELLED) null
                                                    else detail,
                                                projectId = importedId,
                                            )
                                            .getOrThrow()
                                    }
                                    .getOrNull()
                            mutable.value = mutable.value.copy(job = updated ?: old)
                        }
                    }
                    mutable.value =
                        mutable.value.copy(
                            error = if (next == JobState.CANCELLED) null else detail,
                            stage =
                                if (next == JobState.CANCELLED) "Cancelled" else "Import failed",
                            cancelAllowed = false,
                        )
                }
            } finally {
                synchronized(commitLock) { cancellationAllowed = false }
                withContext(NonCancellable + Dispatchers.IO) { stageFile?.delete() }
            }
        }
        return true
    }

    fun cancelDownload() {
        val allowed =
            synchronized(commitLock) {
                if (!cancellationAllowed) false
                else {
                    cancellationRequested = true
                    true
                }
            }
        if (allowed) transferJob?.cancel()
    }

    fun restore(jobId: String) {
        if (mutable.value.job?.id == jobId || transferJob?.isActive == true) return
        val job = repositories()?.jobs?.records?.value?.firstOrNull { it.id == jobId } ?: return
        scope.launch {
            val attempt = withContext(Dispatchers.IO) { receipts.attempt(jobId) }
            val verified =
                if (job.state == JobState.SUCCEEDED && attempt != null)
                    withContext(Dispatchers.IO) {
                        receipts.receipt(jobId)?.let {
                            it.url == attempt.requestUrl &&
                                it.projectId == job.projectId &&
                                verifiedCopy(it)
                        } == true
                    }
                else false
            mutable.value =
                mutable.value.copy(
                    requestUrl = attempt?.requestUrl,
                    probe = attempt?.resolved,
                    selectedFormatId = if (attempt == null) null else FORMAT_ID,
                    job = job,
                    projectId = if (verified) job.projectId else null,
                    stage = if (verified) "Ready" else "Interrupted",
                    error =
                        if (job.state == JobState.SUCCEEDED && !verified)
                            "The saved project needs verification before opening"
                        else job.error,
                    cancelAllowed = false,
                )
        }
    }

    private fun findVerifiedCopy(url: String): String? {
        for (receipt in receipts.matching(url, FORMAT_ID)) {
            if (verifiedCopy(receipt)) return receipt.projectId
        }
        return null
    }

    private fun verifiedCopy(receipt: IntakeReceiptStore.Receipt): Boolean =
        runCatching {
                val project = projects.load(receipt.projectId)
                val original =
                    projects.assetFile(project, project.assets.single { it.id == "source" })
                original.length() == receipt.bytes && sha256(original) == receipt.sha256
            }
            .getOrDefault(false)

    private fun verifyTransfer(transfer: DirectMp4Source.Transfer) {
        check(
            transfer.file.length() == transfer.bytes && sha256(transfer.file) == transfer.sha256
        ) {
            "Downloaded bytes changed before verification"
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(transfer.file.absolutePath)
            val duration =
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
            check(duration != null && duration > 0) { "Downloaded MP4 has no usable duration" }
            checkNotNull(
                    retriever.getScaledFrameAtTime(
                        0,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        160,
                        90,
                    )
                ) {
                    "Downloaded MP4 has no decodable video frame"
                }
                .recycle()
        } finally {
            retriever.release()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun safeMp4Name(title: String): String {
        val stem =
            title
                .substringBeforeLast('.')
                .take(80)
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.', '_')
                .ifBlank { "direct-video" }
        return stem + ".mp4"
    }

    companion object {
        const val FORMAT_ID = "direct-mp4"
    }
}
