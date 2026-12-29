package dev.hearth.core.ai.models

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.json.JSONObject

/** Saved partial pinned download on disk that can resume byte-for-byte via HTTP Range. */
data class UnlimitedSvgPartialDownload(
    val profile: UnlimitedSvgQuantProfile,
    val downloadedBytes: Long,
    val totalBytes: Long,
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 99) else 0
}

/**
 * Downloads or imports `baidu/Unlimited-SVG` GGUF + `deepseekocr` vision projector files into an
 * app-private directory with resumable HTTP Range staging, GGUF magic validation, SHA-256
 * verification, atomic publication, and cleanup of superseded bundles.
 */
object UnlimitedSvgLocalInstaller {
    const val READY_FILE = "READY"
    const val MANIFEST_FILE = "manifest.json"
    private const val BUNDLE_PREFIX = "unlimited-svg-"
    private const val RESUME_ROOT_NAME = ".resume"
    private const val RESUME_META_FILE = "resume.json"
    private const val MODEL_STORAGE_NAME = "model.gguf"
    private const val PROJECTOR_STORAGE_NAME = "mmproj.gguf"

    /** Inspects persistent staging for any resumable partial Unlimited-SVG download on disk. */
    fun findPartialResume(privateRoot: File): UnlimitedSvgPartialDownload? {
        val resumeRoot = File(privateRoot, RESUME_ROOT_NAME)
        if (!resumeRoot.isDirectory || Files.isSymbolicLink(resumeRoot.toPath())) return null
        val best =
            resumeRoot.listFiles()
                ?.asSequence()
                ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) }
                ?.mapNotNull { dir ->
                    val profile = UnlimitedSvgQuantProfile.entries.firstOrNull { it.id == dir.name }
                        ?: return@mapNotNull null
                    val meta = File(dir, RESUME_META_FILE)
                    if (!meta.isFile) return@mapNotNull null
                    val validMeta =
                        runCatching {
                            val obj = JSONObject(meta.readText(Charsets.UTF_8))
                            obj.optString("modelSha256") == profile.modelSha256 &&
                                obj.optString("projectorSha256") == UnlimitedSvgLocalModel.projectorSha256
                        }.getOrDefault(false)
                    if (!validMeta) return@mapNotNull null
                    val modelPart = File(dir, "$MODEL_STORAGE_NAME.part")
                    val projPart = File(dir, "$PROJECTOR_STORAGE_NAME.part")
                    val mBytes = if (modelPart.isFile) modelPart.length().coerceIn(0L, profile.modelBytes) else 0L
                    val pBytes = if (projPart.isFile) projPart.length().coerceIn(0L, UnlimitedSvgLocalModel.projectorBytes) else 0L
                    val totalDone = mBytes + pBytes
                    if (totalDone <= 0L) return@mapNotNull null
                    UnlimitedSvgPartialDownload(
                        profile = profile,
                        downloadedBytes = totalDone,
                        totalBytes = profile.totalBytesWithProjector,
                    ) to maxOf(modelPart.lastModified(), projPart.lastModified(), dir.lastModified())
                }
                ?.maxByOrNull { it.second }
                ?.first
        return best
    }

    /** Deletes saved partial staging files (either one profile or all profiles). */
    fun discardPartialResume(privateRoot: File, profileId: String? = null) {
        val resumeRoot = File(privateRoot, RESUME_ROOT_NAME)
        if (!resumeRoot.isDirectory || Files.isSymbolicLink(resumeRoot.toPath())) return
        if (profileId != null) {
            deleteBundleDir(File(resumeRoot, profileId))
        } else {
            resumeRoot.listFiles()?.forEach { child ->
                if (child.isDirectory) deleteBundleDir(child)
                else runCatching { Files.deleteIfExists(child.toPath()) }
            }
        }
    }

    /**
     * Resumable, retry-hardened download of a pinned Unlimited-SVG GGUF + vision projector.
     * Partial bytes are preserved in `privateRoot/.resume/<profile.id>/` on pause, cancel, or
     * network drop so the next call continues from the exact byte offset via HTTP `Range`.
     */
    fun downloadPinned(
        privateRoot: File,
        profile: UnlimitedSvgQuantProfile = UnlimitedSvgLocalModel.defaultProfile,
        cancellation: D3DownloadCancellation = D3DownloadCancellation(),
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
        onStatus: (ResumableDownloadProgress) -> Unit = {},
    ): UnlimitedSvgInstalledBundle {
        ensureRoot(privateRoot)
        cancellation.check()

        val resumeRoot = File(privateRoot, RESUME_ROOT_NAME)
        ensureRoot(resumeRoot)
        // Remove partial staging from any OTHER profile so we never waste 2+ GB of phone storage.
        resumeRoot.listFiles()?.forEach { sibling ->
            if (sibling.name != profile.id) {
                if (sibling.isDirectory) deleteBundleDir(sibling)
                else runCatching { Files.deleteIfExists(sibling.toPath()) }
            }
        }

        val stageDir = File(resumeRoot, profile.id)
        ensureRoot(stageDir)
        val metaFile = File(stageDir, RESUME_META_FILE)
        val modelPart = File(stageDir, "$MODEL_STORAGE_NAME.part")
        val projPart = File(stageDir, "$PROJECTOR_STORAGE_NAME.part")

        // If staging metadata belongs to an older pinned revision, clear stale .part files first.
        val metaMatches =
            metaFile.isFile &&
                runCatching {
                    val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
                    obj.optString("modelSha256") == profile.modelSha256 &&
                        obj.optString("projectorSha256") == UnlimitedSvgLocalModel.projectorSha256
                }.getOrDefault(false)
        if (!metaMatches) {
            runCatching { Files.deleteIfExists(modelPart.toPath()) }
            runCatching { Files.deleteIfExists(projPart.toPath()) }
            val meta =
                JSONObject().apply {
                    put("profileId", profile.id)
                    put("modelSha256", profile.modelSha256)
                    put("modelBytes", profile.modelBytes)
                    put("projectorSha256", UnlimitedSvgLocalModel.projectorSha256)
                    put("projectorBytes", UnlimitedSvgLocalModel.projectorBytes)
                }
            runCatching { Files.deleteIfExists(metaFile.toPath()) }
            writeSmallFileSynced(metaFile.toPath(), meta.toString(2).toByteArray(Charsets.UTF_8))
        }

        val totalExpected = profile.totalBytesWithProjector
        val existingProjBytes =
            if (projPart.isFile) projPart.length().coerceIn(0L, UnlimitedSvgLocalModel.projectorBytes) else 0L

        // 1. Download (or resume) main GGUF LLM
        ResumableModelDownloader.downloadToPart(
            url = URL(profile.modelUrl),
            partFile = modelPart,
            expectedBytes = profile.modelBytes,
            expectedSha256 = profile.modelSha256,
            label = "Unlimited-SVG ${profile.shortLabel} model",
            requireGgufMagic = true,
            cancellation = cancellation,
            waitForNetwork = waitForNetwork,
        ) { p ->
            val combinedDone = (p.doneBytes + existingProjBytes).coerceAtMost(totalExpected)
            onStatus(
                ResumableDownloadProgress(
                    doneBytes = combinedDone,
                    totalBytes = totalExpected,
                    speedBytesPerSec = p.speedBytesPerSec,
                    statusNote = p.statusNote?.let { "Model · $it" },
                )
            )
        }
        cancellation.check()

        // 2. Download (or resume) vision projector GGUF
        ResumableModelDownloader.downloadToPart(
            url = URL(UnlimitedSvgLocalModel.projectorUrl),
            partFile = projPart,
            expectedBytes = UnlimitedSvgLocalModel.projectorBytes,
            expectedSha256 = UnlimitedSvgLocalModel.projectorSha256,
            label = "Unlimited-SVG vision projector",
            requireGgufMagic = true,
            cancellation = cancellation,
            waitForNetwork = waitForNetwork,
        ) { p ->
            val combinedDone = (profile.modelBytes + p.doneBytes).coerceAtMost(totalExpected)
            onStatus(
                ResumableDownloadProgress(
                    doneBytes = combinedDone,
                    totalBytes = totalExpected,
                    speedBytesPerSec = p.speedBytesPerSec,
                    statusNote = p.statusNote?.let { "Vision · $it" },
                )
            )
        }
        cancellation.check()

        onStatus(ResumableDownloadProgress(totalExpected, totalExpected, 0L, "Publishing verified model…"))

        // 3. Atomically promote verified .part files into a fresh published bundle directory.
        val directory = Files.createTempDirectory(privateRoot.toPath(), BUNDLE_PREFIX)
        val modelTarget = directory.resolve(MODEL_STORAGE_NAME)
        val projTarget = directory.resolve(PROJECTOR_STORAGE_NAME)
        val manifestTarget = directory.resolve(MANIFEST_FILE)
        val pendingReady = directory.resolve(".READY.pending")
        val readyTarget = directory.resolve(READY_FILE)
        var published = false
        try {
            Files.move(modelPart.toPath(), modelTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Files.move(projPart.toPath(), projTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)

            val manifestJson =
                JSONObject().apply {
                    put("version", 1)
                    put("modelFile", MODEL_STORAGE_NAME)
                    put("projectorFile", PROJECTOR_STORAGE_NAME)
                    put("modelDisplayName", profile.modelName)
                    put("projectorDisplayName", UnlimitedSvgLocalModel.projectorName)
                    put("modelBytes", profile.modelBytes)
                    put("projectorBytes", UnlimitedSvgLocalModel.projectorBytes)
                    put("modelSha256", profile.modelSha256)
                    put("projectorSha256", UnlimitedSvgLocalModel.projectorSha256)
                    put("pinned", true)
                    put("profileId", profile.id)
                    put("projectorOptimizedQ8", true)
                }
            writeSmallFileSynced(manifestTarget, manifestJson.toString(2).toByteArray(Charsets.UTF_8))
            writeSmallFileSynced(pendingReady, "hearth-unlimited-svg-v1\n".toByteArray(Charsets.UTF_8))
            Files.move(pendingReady, readyTarget, StandardCopyOption.ATOMIC_MOVE)
            published = true

            val publishedDir = directory.toFile()
            // Clean up older bundles and completed staging folder now that publish is atomic on disk.
            privateRoot.listFiles()?.forEach { sibling ->
                if (sibling.name.startsWith(BUNDLE_PREFIX) && sibling.absolutePath != publishedDir.absolutePath) {
                    deleteBundleDir(sibling)
                }
            }
            deleteBundleDir(stageDir)

            return UnlimitedSvgInstalledBundle(
                directory = publishedDir,
                modelFile = modelTarget.toFile(),
                projectorFile = projTarget.toFile(),
                modelDisplayName = profile.modelName,
                projectorDisplayName = UnlimitedSvgLocalModel.projectorName,
                modelBytes = profile.modelBytes,
                projectorBytes = UnlimitedSvgLocalModel.projectorBytes,
                modelSha256 = profile.modelSha256,
                projectorSha256 = UnlimitedSvgLocalModel.projectorSha256,
                pinned = true,
                profileId = profile.id,
                projectorOptimizedQ8 = true,
            )
        } finally {
            if (!published) {
                // If publish failed mid-move, move any moved files back to stageDir so zero bytes are lost.
                if (Files.isRegularFile(modelTarget, NOFOLLOW_LINKS) && !modelPart.exists()) {
                    runCatching { Files.move(modelTarget, modelPart.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                }
                if (Files.isRegularFile(projTarget, NOFOLLOW_LINKS) && !projPart.exists()) {
                    runCatching { Files.move(projTarget, projPart.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                }
                deleteBundleDir(directory.toFile())
            }
        }
    }

    fun importCustom(
        privateRoot: File,
        modelDisplayName: String,
        modelExpectedBytes: Long,
        openModel: () -> InputStream,
        projectorDisplayName: String,
        projectorExpectedBytes: Long,
        openProjector: () -> InputStream,
        cancelled: () -> Boolean = { false },
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): UnlimitedSvgInstalledBundle {
        ensureRoot(privateRoot)
        val safeModelName = sanitizeDisplayName(modelDisplayName, "Unlimited-SVG.gguf")
        val safeProjName = sanitizeDisplayName(projectorDisplayName, "mmproj-Unlimited-SVG.gguf")
        val totalHint =
            if (modelExpectedBytes > 0 && projectorExpectedBytes > 0) {
                modelExpectedBytes + projectorExpectedBytes
            } else {
                0L
            }
        return installPair(
            privateRoot = privateRoot,
            modelDisplayName = safeModelName,
            projectorDisplayName = safeProjName,
            pinned = false,
            profileId = null,
            expectedModelBytes = null,
            expectedModelSha = null,
            expectedProjectorBytes = null,
            expectedProjectorSha = null,
            totalExpectedBytes = totalHint,
            openModel = openModel,
            openProjector = openProjector,
            cancelled = cancelled,
            progress = progress,
        )
    }

    fun findInstalled(privateRoot: File): UnlimitedSvgInstalledBundle? {
        val rootPath = privateRoot.toPath()
        if (!Files.isDirectory(rootPath, NOFOLLOW_LINKS) || Files.isSymbolicLink(rootPath)) {
            return null
        }
        val candidates =
            privateRoot
                .listFiles()
                ?.asSequence()
                ?.filter { it.name.startsWith(BUNDLE_PREFIX) && isPublished(it) }
                ?.sortedByDescending { it.lastModified() }
                ?.toList()
                .orEmpty()
        for (dir in candidates) {
            val bundle = readManifestBundle(dir) ?: continue
            if (isRegularNonSymlink(bundle.modelFile) &&
                isRegularNonSymlink(bundle.projectorFile) &&
                bundle.modelFile.length() == bundle.modelBytes &&
                bundle.projectorFile.length() == bundle.projectorBytes
            ) {
                return bundle
            }
        }
        return null
    }

    fun verifyInstalled(
        bundle: UnlimitedSvgInstalledBundle,
        cancelled: () -> Boolean = { false },
        progress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        if (cancelled()) throw CancellationException("Verification cancelled")
        require(isPublished(bundle.directory)) { "Unlimited-SVG bundle is incomplete" }
        val total = bundle.totalBytes.coerceAtLeast(1L)
        val pinnedProfile =
            if (bundle.pinned) {
                UnlimitedSvgQuantProfile.entries.firstOrNull { it.id == bundle.profileId }
                    ?: UnlimitedSvgQuantProfile.entries.firstOrNull { it.modelName == bundle.modelDisplayName }
            } else {
                null
            }
        val expectedModelSha = pinnedProfile?.modelSha256 ?: bundle.modelSha256
        val expectedProjSha =
            when {
                !bundle.pinned -> bundle.projectorSha256
                bundle.projectorSha256 == UnlimitedSvgLocalModel.projectorSha256 ->
                    UnlimitedSvgLocalModel.projectorSha256
                bundle.projectorSha256 == UnlimitedSvgLocalModel.legacyF16ProjectorSha256 ->
                    UnlimitedSvgLocalModel.legacyF16ProjectorSha256
                bundle.projectorOptimizedQ8 -> bundle.projectorSha256
                else -> UnlimitedSvgLocalModel.projectorSha256
            }
        val modelSha =
            hashAndCheckGguf(
                bundle.modelFile,
                bundle.modelBytes,
                expectedModelSha,
                "Unlimited-SVG model",
                cancelled,
            ) { done -> progress(done, total) }
        val projSha =
            hashAndCheckGguf(
                bundle.projectorFile,
                bundle.projectorBytes,
                expectedProjSha,
                "Unlimited-SVG vision projector",
                cancelled,
            ) { done -> progress(bundle.modelBytes + done, total) }
        check(modelSha == expectedModelSha && projSha == expectedProjSha) {
            "Unlimited-SVG files failed integrity check"
        }
    }

    fun removeAll(privateRoot: File) {
        val rootPath = privateRoot.toPath()
        if (!Files.isDirectory(rootPath, NOFOLLOW_LINKS) || Files.isSymbolicLink(rootPath)) return
        privateRoot.listFiles()?.forEach { child ->
            if (child.name.startsWith(BUNDLE_PREFIX)) {
                deleteBundleDir(child)
            }
        }
    }

    /**
     * Downloads the premade, `libmtmd`-verified `Q8_0` vision projector (~460 MB) with resumable
     * HTTP Range + SHA-256 verification and atomically replaces an existing legacy F16 projector
     * without re-downloading the 2+ GB LLM weights.
     */
    fun upgradeProjectorToPremadeQ8(
        privateRoot: File,
        bundle: UnlimitedSvgInstalledBundle,
        cancellation: D3DownloadCancellation = D3DownloadCancellation(),
        waitForNetwork: ((onStatus: (String) -> Unit) -> Boolean)? = null,
        onStatus: (ResumableDownloadProgress) -> Unit = {},
    ): UnlimitedSvgInstalledBundle {
        require(isPublished(bundle.directory)) { "Unlimited-SVG bundle is incomplete" }
        ensureRoot(privateRoot)
        cancellation.check()

        val stageDir = File(File(privateRoot, RESUME_ROOT_NAME), "vision-q8")
        ensureRoot(stageDir)
        val projPart = File(stageDir, "$PROJECTOR_STORAGE_NAME.part")

        ResumableModelDownloader.downloadToPart(
            url = URL(UnlimitedSvgLocalModel.projectorUrl),
            partFile = projPart,
            expectedBytes = UnlimitedSvgLocalModel.projectorBytes,
            expectedSha256 = UnlimitedSvgLocalModel.projectorSha256,
            label = "Unlimited-SVG Vision Q8_0",
            requireGgufMagic = true,
            cancellation = cancellation,
            waitForNetwork = waitForNetwork,
            onProgress = onStatus,
        )
        cancellation.check()

        onStatus(
            ResumableDownloadProgress(
                UnlimitedSvgLocalModel.projectorBytes,
                UnlimitedSvgLocalModel.projectorBytes,
                0L,
                "Updating vision projector…",
            )
        )

        val updated =
            replaceProjectorWithQuantized(
                bundle = bundle,
                quantizedTempFile = projPart,
                newDisplayName = UnlimitedSvgLocalModel.projectorName,
            )
        deleteBundleDir(stageDir)
        return updated
    }

    /**
     * Atomically swaps the bundle's `mmproj.gguf` with an on-device quantized `Q8_0` projector,
     * computing its SHA-256 and atomically updating `manifest.json` so future verification succeeds.
     */
    fun replaceProjectorWithQuantized(
        bundle: UnlimitedSvgInstalledBundle,
        quantizedTempFile: File,
        newDisplayName: String = UnlimitedSvgLocalModel.projectorOptimizedName,
    ): UnlimitedSvgInstalledBundle {
        require(isPublished(bundle.directory)) { "Unlimited-SVG bundle is incomplete" }
        require(isRegularNonSymlink(quantizedTempFile) && quantizedTempFile.length() >= 1024L) {
            "Quantized vision projector output is missing or truncated"
        }
        val newBytes = quantizedTempFile.length()
        val digest = MessageDigest.getInstance("SHA-256")
        quantizedTempFile.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) digest.update(buf, 0, n)
            }
        }
        val newSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val safeDisplayName = sanitizeDisplayName(newDisplayName, UnlimitedSvgLocalModel.projectorOptimizedName)

        // Atomically replace mmproj.gguf inside the bundle directory.
        Files.move(
            quantizedTempFile.toPath(),
            bundle.projectorFile.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )

        val manifestPending = bundle.directory.toPath().resolve(".manifest.pending")
        val manifestTarget = bundle.directory.toPath().resolve(MANIFEST_FILE)
        val manifestJson =
            JSONObject().apply {
                put("version", 1)
                put("modelFile", bundle.modelFile.name)
                put("projectorFile", bundle.projectorFile.name)
                put("modelDisplayName", bundle.modelDisplayName)
                put("projectorDisplayName", safeDisplayName)
                put("modelBytes", bundle.modelBytes)
                put("projectorBytes", newBytes)
                put("modelSha256", bundle.modelSha256)
                put("projectorSha256", newSha)
                put("pinned", bundle.pinned)
                if (bundle.profileId != null) put("profileId", bundle.profileId)
                put("projectorOptimizedQ8", true)
            }
        Files.deleteIfExists(manifestPending)
        writeSmallFileSynced(manifestPending, manifestJson.toString(2).toByteArray(Charsets.UTF_8))
        Files.move(
            manifestPending,
            manifestTarget,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )

        return bundle.copy(
            projectorDisplayName = safeDisplayName,
            projectorBytes = newBytes,
            projectorSha256 = newSha,
            projectorOptimizedQ8 = true,
        )
    }

    private fun isPublished(dir: File): Boolean {
        val p = dir.toPath()
        val ready = File(dir, READY_FILE).toPath()
        val manifest = File(dir, MANIFEST_FILE).toPath()
        return !Files.isSymbolicLink(p) &&
            Files.isDirectory(p, NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(ready) &&
            Files.isRegularFile(ready, NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(manifest) &&
            Files.isRegularFile(manifest, NOFOLLOW_LINKS)
    }

    private fun isRegularNonSymlink(file: File): Boolean {
        val p = file.toPath()
        return !Files.isSymbolicLink(p) && Files.isRegularFile(p, NOFOLLOW_LINKS)
    }

    private fun readManifestBundle(dir: File): UnlimitedSvgInstalledBundle? =
        runCatching {
            val obj = JSONObject(File(dir, MANIFEST_FILE).readText(Charsets.UTF_8))
            val modelStorage = obj.optString("modelFile", MODEL_STORAGE_NAME)
            val projStorage = obj.optString("projectorFile", PROJECTOR_STORAGE_NAME)
            require(isSafeFileName(modelStorage) && isSafeFileName(projStorage))
            val modelFile = File(dir, modelStorage)
            val projFile = File(dir, projStorage)
            val modelBytes = obj.getLong("modelBytes")
            val projBytes = obj.getLong("projectorBytes")
            require(modelBytes > 0 && projBytes > 0)
            UnlimitedSvgInstalledBundle(
                directory = dir,
                modelFile = modelFile,
                projectorFile = projFile,
                modelDisplayName = obj.optString("modelDisplayName", UnlimitedSvgLocalModel.modelName),
                projectorDisplayName =
                    obj.optString("projectorDisplayName", UnlimitedSvgLocalModel.projectorName),
                modelBytes = modelBytes,
                projectorBytes = projBytes,
                modelSha256 = obj.getString("modelSha256"),
                projectorSha256 = obj.getString("projectorSha256"),
                pinned = obj.optBoolean("pinned", false),
                profileId = obj.optString("profileId").takeIf { it.isNotBlank() },
                projectorOptimizedQ8 = obj.optBoolean("projectorOptimizedQ8", false),
            )
        }.getOrNull()

    private fun ensureRoot(root: File) {
        val p = root.toPath()
        check(
            (!Files.isSymbolicLink(p) && Files.isDirectory(p, NOFOLLOW_LINKS)) || root.mkdirs()
        ) {
            "Cannot create Unlimited-SVG model storage directory"
        }
    }

    private fun installPair(
        privateRoot: File,
        modelDisplayName: String,
        projectorDisplayName: String,
        pinned: Boolean,
        profileId: String?,
        expectedModelBytes: Long?,
        expectedModelSha: String?,
        expectedProjectorBytes: Long?,
        expectedProjectorSha: String?,
        totalExpectedBytes: Long,
        openModel: () -> InputStream,
        openProjector: () -> InputStream,
        cancelled: () -> Boolean,
        progress: (Long, Long) -> Unit,
    ): UnlimitedSvgInstalledBundle {
        if (cancelled()) throw CancellationException("Unlimited-SVG installation cancelled")
        val directory = Files.createTempDirectory(privateRoot.toPath(), BUNDLE_PREFIX)
        val modelTarget = directory.resolve(MODEL_STORAGE_NAME)
        val projTarget = directory.resolve(PROJECTOR_STORAGE_NAME)
        val manifestTarget = directory.resolve(MANIFEST_FILE)
        val pendingReady = directory.resolve(".READY.pending")
        val readyTarget = directory.resolve(READY_FILE)
        var completed = false

        try {
            val (modelCount, modelSha) =
                openModel().use { stream ->
                    copyValidateAndHash(
                        source = stream,
                        destination = modelTarget,
                        label = "Unlimited-SVG model",
                        expectedBytes = expectedModelBytes,
                        expectedSha256 = expectedModelSha,
                        cancelled = cancelled,
                    ) { written ->
                        progress(written, totalExpectedBytes)
                    }
                }
            if (cancelled()) throw CancellationException("Unlimited-SVG installation cancelled")

            val (projCount, projSha) =
                openProjector().use { stream ->
                    copyValidateAndHash(
                        source = stream,
                        destination = projTarget,
                        label = "Unlimited-SVG vision projector",
                        expectedBytes = expectedProjectorBytes,
                        expectedSha256 = expectedProjectorSha,
                        cancelled = cancelled,
                    ) { written ->
                        val effectiveTotal =
                            if (totalExpectedBytes > 0) totalExpectedBytes
                            else modelCount + written
                        progress(modelCount + written, effectiveTotal)
                    }
                }
            if (cancelled()) throw CancellationException("Unlimited-SVG installation cancelled")

            val manifestJson =
                JSONObject().apply {
                    put("version", 1)
                    put("modelFile", MODEL_STORAGE_NAME)
                    put("projectorFile", PROJECTOR_STORAGE_NAME)
                    put("modelDisplayName", modelDisplayName)
                    put("projectorDisplayName", projectorDisplayName)
                    put("modelBytes", modelCount)
                    put("projectorBytes", projCount)
                    put("modelSha256", modelSha)
                    put("projectorSha256", projSha)
                    put("pinned", pinned)
                    if (profileId != null) put("profileId", profileId)
                }
            writeSmallFileSynced(manifestTarget, manifestJson.toString(2).toByteArray(Charsets.UTF_8))
            writeSmallFileSynced(pendingReady, "hearth-unlimited-svg-v1\n".toByteArray(Charsets.UTF_8))
            if (cancelled()) throw CancellationException("Unlimited-SVG installation cancelled")

            Files.move(pendingReady, readyTarget, StandardCopyOption.ATOMIC_MOVE)
            completed = true

            val publishedDir = directory.toFile()
            // Clean up any older bundles now that the new one is atomically published.
            privateRoot.listFiles()?.forEach { sibling ->
                if (sibling.name.startsWith(BUNDLE_PREFIX) && sibling.absolutePath != publishedDir.absolutePath) {
                    deleteBundleDir(sibling)
                }
            }

            return UnlimitedSvgInstalledBundle(
                directory = publishedDir,
                modelFile = modelTarget.toFile(),
                projectorFile = projTarget.toFile(),
                modelDisplayName = modelDisplayName,
                projectorDisplayName = projectorDisplayName,
                modelBytes = modelCount,
                projectorBytes = projCount,
                modelSha256 = modelSha,
                projectorSha256 = projSha,
                pinned = pinned,
                profileId = profileId,
            )
        } finally {
            if (!completed) {
                deleteBundleDir(directory.toFile())
            }
        }
    }

    private fun copyValidateAndHash(
        source: InputStream,
        destination: java.nio.file.Path,
        label: String,
        expectedBytes: Long?,
        expectedSha256: String?,
        cancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val magic = ByteArray(4)
        var magicRead = 0
        var count = 0L
        var emptyReads = 0
        val maxAllowed = expectedBytes ?: UnlimitedSvgLocalModel.maxImportBytes

        FileChannel.open(
            destination,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
            NOFOLLOW_LINKS,
        ).use { out ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                if (cancelled()) throw CancellationException("Unlimited-SVG installation cancelled")
                val read = source.read(buffer)
                if (read < 0) break
                if (read == 0) {
                    check(++emptyReads <= 32) { "$label stream stopped making progress" }
                    continue
                }
                emptyReads = 0
                if (magicRead < 4) {
                    val take = minOf(4 - magicRead, read)
                    System.arraycopy(buffer, 0, magic, magicRead, take)
                    magicRead += take
                    if (magicRead == 4) {
                        require(
                            magic[0] == 'G'.code.toByte() &&
                                magic[1] == 'G'.code.toByte() &&
                                magic[2] == 'U'.code.toByte() &&
                                magic[3] == 'F'.code.toByte()
                        ) {
                            "$label is not a valid GGUF file (missing GGUF magic header)"
                        }
                    }
                }
                count += read
                require(count <= maxAllowed) { "$label exceeds maximum supported file size" }
                digest.update(buffer, 0, read)
                val bb = ByteBuffer.wrap(buffer, 0, read)
                while (bb.hasRemaining()) {
                    check(out.write(bb) > 0) { "Failed writing $label to private storage" }
                }
                onBytes(count)
            }
            require(magicRead == 4 && count >= 1024L) { "$label file is empty or truncated" }
            if (expectedBytes != null) {
                require(count == expectedBytes) {
                    "$label length mismatch (got $count bytes, expected $expectedBytes)"
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (expectedSha256 != null) {
                require(actualSha == expectedSha256) {
                    "$label failed SHA-256 integrity verification"
                }
            }
            out.force(true)
            return count to actualSha
        }
    }

    private fun hashAndCheckGguf(
        file: File,
        expectedBytes: Long,
        expectedSha256: String,
        label: String,
        cancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): String {
        require(isRegularNonSymlink(file) && file.length() == expectedBytes) {
            "$label is missing or modified"
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var readTotal = 0L
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            var checkedMagic = false
            while (true) {
                if (cancelled()) throw CancellationException("Verification cancelled")
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                if (!checkedMagic && readTotal == 0L && n >= 4) {
                    require(
                        buf[0] == 'G'.code.toByte() &&
                            buf[1] == 'G'.code.toByte() &&
                            buf[2] == 'U'.code.toByte() &&
                            buf[3] == 'F'.code.toByte()
                    ) {
                        "$label does not have a valid GGUF header"
                    }
                    checkedMagic = true
                }
                readTotal += n
                require(readTotal <= expectedBytes) { "$label grew during verification" }
                digest.update(buf, 0, n)
                onBytes(readTotal)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        require(readTotal == expectedBytes && actual == expectedSha256) {
            "$label failed SHA-256 verification"
        }
        return actual
    }

    private fun writeSmallFileSynced(path: java.nio.file.Path, data: ByteArray) {
        FileChannel.open(
            path,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
            NOFOLLOW_LINKS,
        ).use { ch ->
            val bb = ByteBuffer.wrap(data)
            while (bb.hasRemaining()) check(ch.write(bb) > 0)
            ch.force(true)
        }
    }

    private fun deleteBundleDir(dir: File) {
        val p = dir.toPath()
        if (Files.isSymbolicLink(p) || !Files.isDirectory(p, NOFOLLOW_LINKS)) return
        dir.listFiles()?.forEach { child ->
            runCatching { Files.deleteIfExists(child.toPath()) }
        }
        runCatching { Files.deleteIfExists(p) }
    }

    private fun sanitizeDisplayName(raw: String, fallback: String): String =
        raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(120)
            .ifBlank { fallback }

    private fun isSafeFileName(name: String): Boolean =
        name.matches(Regex("[A-Za-z0-9._-]{1,128}")) && name != "." && name != ".."
}
