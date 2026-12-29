package dev.hearth.craft

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.hearth.craft.nativebridge.ActiveSvgLayerInfo
import dev.hearth.craft.nativebridge.NativeImage
import dev.hearth.craft.nativebridge.PhotoSession
import dev.hearth.craft.nativebridge.PreparedSvgInput
import dev.hearth.craft.nativebridge.ProcessedSvg
import dev.hearth.craft.nativebridge.SvgEditabilityReport
import dev.hearth.craft.nativebridge.VideoSession
import dev.hearth.craft.nativebridge.VideoPreviewCancel
import dev.hearth.craft.nativebridge.engineCalls
import dev.hearth.craft.nativebridge.inspectSvgEditability as nativeInspectSvgEditability
import dev.hearth.craft.nativebridge.padPngForUnlimitedSvg
import dev.hearth.craft.nativebridge.processSvgMarkup
import dev.hearth.craft.nativebridge.rasterizeSvgToPng
import dev.hearth.craft.nativebridge.recolorSvgMarkup
import dev.hearth.craft.nativebridge.registerPhotoFontDir
import dev.hearth.craft.nativebridge.registerPhotoFontFile
import dev.hearth.craft.nativebridge.setSwitchedOff
import dev.hearth.craft.nativebridge.switchedOffCommands
import dev.hearth.craft.nativebridge.PreviewCancel
import java.io.Closeable
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class CraftPreviewCancellation(photo: Boolean = true) : Closeable {
    internal val native = if (photo) PreviewCancel() else null
    internal val videoNative = if (photo) null else VideoPreviewCancel()
    fun cancel() {
        native?.cancel()
        videoNative?.cancel()
    }
    override fun close() {
        try { native?.close() } finally { videoNative?.close() }
    }
}

/**
 * One call that went into a Rust engine through this class, as it happened. [revision] is the
 * engine's own revision number when its answer carried one: Kotlin cannot produce it.
 */
data class CraftEngineCall(
    val atMillis: Long,
    val photo: Boolean,
    val method: String,
    val commands: List<String>,
    val ok: Boolean,
    val millis: Long,
    val revision: String?,
    val message: String?,
)

/** What a Rust engine rendered, identified by a SHA-256 of the exact bytes it returned. */
data class CraftFrameDigest(val width: Int, val height: Int, val encoding: String, val sha256: String)

/** Thin language/lifecycle adapter. Documents and operations remain in the native engine. */
class CraftEngine(val photo: Boolean, directory: String) : Closeable {
    companion object {
        /**
         * Commands switched off for this run of the app. The set lives in the Rust bridge, which
         * refuses them before any engine sees them, so a feature that still works with its command
         * switched off is not being done by the engine.
         */
        val switchedOff: Set<String> get() = switchedOffCommands().toSet()

        fun switchOff(id: String) = setSwitchedOff((switchedOff + id).toList())
        fun switchOn(id: String) = setSwitchedOff((switchedOff - id).toList())
        fun switchAllOn() = setSwitchedOff(emptyList())

        /** The Rust bridge's own record of the calls that reached the engines, as JSON, oldest first. */
        fun bridgeCalls(): String = engineCalls()

        /** Register a directory of bundled or imported TTF/OTF fonts into PhotoCraft's Rust FontDb. */
        fun registerFontDir(directory: String): Int = registerPhotoFontDir(directory).toInt()

        /** Register one imported TTF/OTF font file immediately into PhotoCraft's live FontDb. */
        fun registerFontFile(path: String): List<String> = registerPhotoFontFile(path)

        /** Sanitize, unpad, optionally strip background / simplify, and extract palette from SVG markup in Rust. */
        fun processSvg(
            rawText: String,
            geometryJson: String,
            stripBackground: Boolean = false,
            simplifyDecimals: Boolean = false,
            minPathLen: Int = 0,
            partial: Boolean = false,
        ): ProcessedSvg = processSvgMarkup(
            rawText,
            geometryJson,
            stripBackground,
            simplifyDecimals,
            minPathLen.coerceAtLeast(0).toUInt(),
            partial,
        )

        /** Replace one hex color across SVG fills/strokes in Rust and recompute palette. */
        fun recolorSvg(svg: String, fromHex: String, toHex: String): ProcessedSvg =
            recolorSvgMarkup(svg, fromHex, toHex)

        /** Rasterize any SVG to a transparent RGBA PNG via PhotoCraft's Rust `usvg`/`resvg` renderer. */
        fun rasterizeSvgPng(svg: String, maxSide: Int = 1080): ByteArray =
            rasterizeSvgToPng(svg, maxSide.coerceIn(64, 2048).toUInt())

        /** Pad an arbitrary PNG to 2048×2048 gray canvas in Rust for Unlimited-SVG. */
        fun padPngForSvg(pngBytes: ByteArray): PreparedSvgInput =
            padPngForUnlimitedSvg(pngBytes)

        /** Inspect how an SVG maps into PhotoCraft editable ShapeLayers vs rasterized fallbacks. */
        fun inspectSvgEditability(svg: String): SvgEditabilityReport =
            nativeInspectSvgEditability(svg)

        private val calls = ArrayDeque<CraftEngineCall>()
        private const val KEPT_CALLS = 400

        /** The most recent engine calls, newest last. */
        fun recentCalls(): List<CraftEngineCall> = synchronized(calls) { calls.toList() }

        private fun keep(call: CraftEngineCall) = synchronized(calls) {
            calls.addLast(call)
            while (calls.size > KEPT_CALLS) calls.removeFirst()
        }

        private val revisionField = Regex("\"revision\"\\s*:\\s*\"?(\\d+)")
    }

    /** Every call that names commands goes through here, so it is counted and can be switched off. */
    private suspend fun <T> logged(method: String, commands: List<String>, block: suspend () -> T): T {
        val started = System.nanoTime()
        fun record(ok: Boolean, revision: String?, message: String?) = keep(CraftEngineCall(
            System.currentTimeMillis(), photo, method, commands, ok, (System.nanoTime() - started) / 1_000_000, revision, message))
        val result = try {
            block()
        } catch (failure: Throwable) {
            record(false, null, failure.message?.take(300))
            throw failure
        }
        record(true, (result as? String)?.let { revisionField.find(it.take(4096))?.groupValues?.get(1) }, null)
        return result
    }

    private val image = if (photo) PhotoSession(directory) else null
    private val video = if (!photo) VideoSession(directory) else null
    private val audition = AtomicReference<CraftGainAudition?>(null)
    private val auditionCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = CraftSessionGate {
        try {
            audition.getAndSet(null)?.let { active ->
                try {
                    active.disposeNative()
                    active.disposed.complete(Unit)
                } catch (failure: Throwable) {
                    active.disposed.completeExceptionally(failure)
                    throw failure
                }
            }
        } finally {
            try { image?.close() } finally { video?.close() }
        }
    }

    /**
     * Serialize a multi-call edit/inspection against every other operation on this engine.
     * Calls on this same engine can be nested. Do not nest transactions for different engines.
     * Keep the block short: do model inference and unrelated file work outside it.
     */
    suspend fun <T> transaction(block: suspend () -> T): T = gate.transaction(block)

    private suspend fun <T> call(block: () -> T): T = gate.call(block)

    suspend fun open(path: String): String = call { image?.open(path) ?: video!!.open(path) }

    suspend fun create(parameters: String): String = call {
        image?.create(parameters) ?: video!!.create(parameters)
    }

    suspend fun inspect(): String = call { image?.inspect() ?: video!!.inspect() }

    suspend fun addMedia(path: String): String = call {
        image?.addMedia(path) ?: video!!.addMedia(path)
    }

    /** Place a staged project image into PhotoCraft with explicit scale/smartObject options. */
    suspend fun placeMedia(path: String, parameters: String = "{}"): String = call {
        requireNotNull(image) { "Place media requires a photo project" }.placeMedia(path, parameters)
    }

    suspend fun addMediaMany(paths: List<String>): String = call {
        requireNotNull(video) { "Multiple media imports require a video project" }.addMediaMany(paths)
    }

    suspend fun commands(): List<CraftCommand> = call {
        CraftCommand.decode(image?.commands() ?: video!!.commands())
    }

    suspend fun inspectDemo(paths: List<String>, soundtrack: String?, vertical: Boolean, cancel: CraftPreviewCancellation) = call {
        requireNotNull(video).inspectDemo(paths, soundtrack, vertical, requireNotNull(cancel.videoNative))
    }

    fun demoSheet(sources: dev.hearth.craft.nativebridge.DemoSources): Bitmap =
        NativeImage(0u, 0u, "image/png", sources.sheet).bitmap()

    suspend fun bragStoryboard(params: String, revision: ULong): String = call {
        requireNotNull(video).bragStoryboard(params, revision)
    }

    suspend fun timelineStrip(
        sequence: ULong, revision: ULong, clip: ULong, token: CraftPreviewCancellation,
    ): Bitmap = call {
        requireNotNull(video).timelineStrip(sequence, revision, clip, requireNotNull(token.videoNative)).bitmap()
    }

    suspend fun frame(time: Long, side: Int, cancellation: CraftPreviewCancellation? = null): Bitmap = call {
        (image?.frame(side.toUInt()) ?: if (cancellation != null)
            video!!.frameCancellable(time, side.toUInt(), requireNotNull(cancellation.videoNative))
        else video!!.frame(time, side.toUInt())).bitmap()
    }

    suspend fun preview(edits: List<CraftEdit>, revision: ULong, time: Long, side: Int, cancellation: CraftPreviewCancellation? = null): Bitmap =
        withContext(Dispatchers.Default) {
            previewNative(edits, revision, time, side, cancellation).bitmap()
        }

    /** The preview as the engine returned it, identified by its bytes; nothing is decoded in Kotlin. */
    suspend fun previewDigest(edits: List<CraftEdit>, revision: ULong, time: Long, side: Int, cancellation: CraftPreviewCancellation? = null): CraftFrameDigest =
        withContext(Dispatchers.Default) {
            previewNative(edits, revision, time, side, cancellation).digest()
        }

    /** The committed frame as the engine returned it, identified by its bytes. */
    suspend fun frameDigest(time: Long, side: Int): CraftFrameDigest = call {
        (image?.frame(side.toUInt()) ?: video!!.frame(time, side.toUInt())).digest()
    }

    private suspend fun previewNative(edits: List<CraftEdit>, revision: ULong, time: Long, side: Int, cancellation: CraftPreviewCancellation?): NativeImage =
        logged("preview", edits.map { it.id }) {
            call {
                if (image != null && cancellation != null)
                    image.previewCancellable(edits.nativeJson(), revision, side.toUInt(), requireNotNull(cancellation.native))
                else image?.preview(edits.nativeJson(), revision, side.toUInt())
                    ?: if (cancellation != null)
                        video!!.previewCancellable(edits.nativeJson(), revision, time, side.toUInt(), requireNotNull(cancellation.videoNative))
                    else video!!.preview(edits.nativeJson(), revision, time, side.toUInt())
            }
        }

    suspend fun apply(edits: List<CraftEdit>, revision: ULong): String = logged("apply", edits.map { it.id }) {
        call { image?.apply(edits.nativeJson(), revision) ?: video!!.apply(edits.nativeJson(), revision) }
    }

    suspend fun execute(id: String, parameters: String): String = logged("execute", listOf(id)) {
        call { image?.execute(id, parameters) ?: video!!.execute(id, parameters) }
    }

    suspend fun exportPhotoSnapshot(
        path: String, format: String, options: String, revision: ULong,
        layer: ULong? = null, trim: Boolean = false,
    ): String = call {
        requireNotNull(image).exportSnapshot(path, format, options, revision, layer, trim)
    }

    suspend fun export(path: String, format: String, options: String): String = call {
        image?.export(path, format, options) ?: video!!.export(path, options)
    }

    /** Prepare a 2048×2048 gray-padded PNG + unpad geometry in Rust for Unlimited-SVG. */
    suspend fun prepareSvgInput(scope: String = "canvas", videoTime: Long = 0L): PreparedSvgInput = call {
        image?.prepareSvgInput(scope)
            ?: requireNotNull(video) { "Open a project first" }.prepareFrameForSvg(videoTime)
    }

    /** Render a non-destructive live preview of an SVG placed over the current photo or isolated over a transparency grid. */
    suspend fun previewSvgOverlay(
        svg: String,
        geometryJson: String,
        maxSide: Int = 720,
        isolated: Boolean = false,
    ): Bitmap = call {
        requireNotNull(image) { "SVG preview overlay requires a photo project" }
            .previewSvgOverlay(svg, geometryJson, maxSide.coerceIn(128, 2048).toUInt(), isolated)
            .bitmap()
    }

    /** Commit a vectorized SVG as a Smart Object, Editable Shapes, or Vector Work Path in PhotoCraft. */
    suspend fun applySvgResult(svg: String, geometryJson: String, mode: String, layerName: String): String =
        logged("applySvgResult", listOf("svg.$mode")) {
            call {
                requireNotNull(image) { "Applying an SVG layer requires a photo project" }
                    .applySvgResult(svg, geometryJson, mode, layerName)
            }
        }

    /** Read the active SVG Smart Object layer's markup & extracted color palette. */
    suspend fun inspectActiveSvgLayer(): ActiveSvgLayerInfo = call {
        requireNotNull(image) { "SVG layer inspection requires a photo project" }
            .inspectActiveSvgLayer()
    }

    /** Update the active SVG Smart Object layer's embedded SVG atomically (undoable). */
    suspend fun updateActiveSvgLayer(svg: String): String =
        logged("updateActiveSvgLayer", listOf("layer.smartObjects.updateSvg")) {
            call {
                requireNotNull(image) { "Updating an SVG layer requires a photo project" }
                    .updateActiveSvgLayer(svg)
            }
        }

    /** Write a standalone sanitized `.svg` file into the project's exports staging folder. */
    suspend fun exportSvgFile(path: String, svg: String): String = call {
        requireNotNull(image) { "SVG export requires a photo project" }
            .exportSvgFile(path, svg)
    }

    /** Write a standalone transparent RGBA `.png` rasterized from an SVG into the project's exports staging folder. */
    suspend fun exportSvgPngFile(path: String, svg: String, maxSide: Int = 2048): String = call {
        requireNotNull(image) { "SVG PNG export requires a photo project" }
            .exportSvgPngFile(path, svg, maxSide.coerceIn(64, 2048).toUInt())
    }

    /** Place a rasterized SVG PNG overlay onto an upper video track (`V2+`) at `tick`. */
    suspend fun addVideoOverlayMedia(path: String, tick: Long): String =
        logged("addVideoOverlayMedia", listOf("svg.overlay")) {
            call {
                requireNotNull(video) { "Video overlays require a video project" }
                    .addOverlayMedia(path, tick)
            }
        }

    /** Native versioned start envelope; transport failures remain an unknown outcome. */
    suspend fun startVideoExport(path: String, options: String): String = call {
        requireNotNull(video) { "Video export requires a video project" }.startExport(path, options)
    }

    /** Ask FilmCraft for its resolved single-file container before choosing a staging path. */
    suspend fun resolveVideoExport(options: String): String = call {
        requireNotNull(video) { "Video export resolution requires a video project" }
            .resolveExport(options)
    }

    suspend fun mix(start: Long, frames: Int): ByteArray = call {
        requireNotNull(video) { "Audio mixing requires a video project" }.mix(start, frames.toUInt())
    }

    /** Bounded native gain-draft mix. `startSample` is in sequence-rate samples, not ticks. */
    suspend fun previewGainAudio(
        draftJson: String,
        revision: ULong,
        startSample: Long,
        frames: Int,
    ): CraftDraftAudioChunk = call {
        require(startSample >= 0 && frames in 1..48_000)
        val native = requireNotNull(video) { "Draft audio requires a video project" }
            .previewGainAudio(draftJson, revision, startSample, frames.toUInt())
        val rate = native.sampleRate.toInt()
        val count = native.frames.toInt()
        require(rate in 8_000..192_000 && count == frames && count <= rate)
        require(native.channels == 2u && native.encoding == "f32le" && native.bytes.size.toLong() == count.toLong() * 8L)
        CraftDraftAudioChunk(rate, count, native.bytes)
    }

    /**
     * Create one bounded native gain draft owned by this exact session. The result must be closed;
     * engine disposal also releases it. Sample positions are absolute sequence-rate samples.
     */
    suspend fun gainAudition(
        draftJson: String,
        revision: ULong,
        startSample: Long,
        endSample: Long,
    ): CraftGainAudition {
        require(startSample >= 0 && endSample > startSample)
        require(draftJson.toByteArray(Charsets.UTF_8).size <= 1_048_576)
        val created = AtomicReference<CraftGainAudition?>(null)
        try {
            return call {
                check(audition.get() == null) { "Close the previous audio audition first" }
                val native = requireNotNull(video) { "Draft audio requires a video project" }
                    .gainAudition(draftJson, revision, startSample, endSample)
                val owned = try { CraftGainAudition(this, native) } catch (failure: Throwable) {
                    try { native.stop() } finally { native.close() }
                    throw failure
                }
                audition.set(owned)
                created.set(owned)
                owned
            }
        } catch (failure: Throwable) {
            // `withContext` may discard a just-created result when the caller is cancelled.
            created.get()?.close()
            throw failure
        }
    }

    internal suspend fun mixGainAudition(owner: CraftGainAudition, frames: Int): CraftDraftAudioChunk = call {
        require(frames in 1..48_000)
        check(audition.get() === owner) { "The audio audition no longer belongs to this session" }
        owner.requireOpen()
        val native = owner.native.mixNext(frames.toUInt())
        owner.requireOpen()
        val rate = native.sampleRate.toInt()
        val count = native.frames.toInt()
        require(rate in 8_000..192_000 && count == frames && count <= rate)
        require(native.channels == 2u && native.encoding == "f32le" && native.bytes.size.toLong() == count.toLong() * 8L)
        CraftDraftAudioChunk(rate, count, native.bytes)
    }

    internal fun releaseGainAudition(owner: CraftGainAudition) {
        auditionCleanup.launch {
            try {
                call {
                    if (audition.get() === owner) {
                        owner.disposeNative()
                        audition.compareAndSet(owner, null)
                    }
                    owner.disposed.complete(Unit)
                }
            } catch (failure: Throwable) {
                if (gate.isClosing()) {
                    try { gate.closeAndAwait() } catch (closeFailure: Throwable) {
                        owner.disposed.completeExceptionally(closeFailure)
                    }
                } else owner.disposed.completeExceptionally(failure)
            }
        }
    }

    internal suspend fun checkAuditionAwaitOutsideTransaction() {
        check(!gate.inCurrentTransaction()) { "Await audition cleanup outside the engine transaction" }
    }

    /** Stops admission immediately; native disposal happens after in-flight calls finish. */
    override fun close() = gate.close()

    /** Wait for native disposal; must not be called inside this engine's transaction. */
    suspend fun closeAndAwait() = gate.closeAndAwait()
}

/**
 * Session-owned gate. The lease is inherited by structured children, while a second lock ensures
 * their native calls cannot overlap. Revocation and draining prevent escaped child coroutines from
 * touching the native session after the outer transaction completes.
 */
internal class CraftSessionGate(private val dispose: () -> Unit) {
    private val transactionLock = Mutex()
    private val nativeLock = Mutex()
    private val closing = AtomicBoolean(false)
    private val disposed = CompletableDeferred<Unit>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Lease(val owner: CraftSessionGate) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Lease>
        val active = AtomicBoolean(true)
    }

    fun isClosing(): Boolean = closing.get()
    suspend fun inCurrentTransaction(): Boolean = currentCoroutineContext()[Lease]?.owner === this

    suspend fun <T> transaction(block: suspend () -> T): T {
        val inherited = currentCoroutineContext()[Lease]
        if (inherited != null) {
            check(inherited.owner === this && inherited.active.get()) {
                "Cannot use an expired transaction or nest different Craft engines"
            }
            check(!closing.get()) { "Craft session is closing" }
            return block()
        }
        // Reject immediately rather than queue behind a long-running closing transaction.
        check(!closing.get()) { "Craft session is closing" }
        return transactionLock.withLock {
            check(!closing.get()) { "Craft session is closing" }
            val lease = Lease(this)
            try {
                withContext(lease) { block() }
            } finally {
                lease.active.set(false)
                // An unstructured child may already be in native code. Keep ownership until it
                // exits, even when the transaction's caller was cancelled.
                withContext(NonCancellable) { nativeLock.withLock { } }
            }
        }
    }

    suspend fun <T> call(block: () -> T): T = transaction {
        val lease = requireNotNull(currentCoroutineContext()[Lease])
        withContext(Dispatchers.Default) {
            nativeLock.withLock {
                check(lease.active.get() && !closing.get()) { "Craft session is closing" }
                block()
            }
        }
    }

    fun close() {
        if (!closing.compareAndSet(false, true)) return
        cleanupScope.launch {
            try {
                transactionLock.withLock { dispose() }
                disposed.complete(Unit)
            } catch (failure: Throwable) {
                disposed.completeExceptionally(failure)
            }
        }
    }

    suspend fun closeAndAwait() {
        check(currentCoroutineContext()[Lease]?.owner !== this) {
            "Close must be awaited outside the transaction"
        }
        close()
        disposed.await()
    }
}

private fun NativeImage.digest(): CraftFrameDigest {
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    return CraftFrameDigest(width.toInt(), height.toInt(), encoding, hash)
}

private fun NativeImage.bitmap(): Bitmap {
    if (encoding == "image/png")
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) {
            "The native preview could not be decoded"
        }
    val w = width.toInt()
    val h = height.toInt()
    require(w > 0 && h > 0 && w.toLong() * h * 4 == bytes.size.toLong()) {
        "Invalid native frame dimensions"
    }
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        it.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
    }
}
