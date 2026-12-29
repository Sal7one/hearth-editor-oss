package com.sal7one.heartheditor

import dev.hearth.editor.core.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PhotoPreviewTransactionTest {
    private val base =
        EditorProject(
            id = "preview-photo",
            title = "Original",
            kind = ProjectKind.PHOTO,
            assets =
                listOf(ProjectAsset("original", AssetKind.PHOTO, "assets/original", "image.png")),
        )

    private fun adjustment(amount: Int) =
        PhotoEditBatch(listOf(PhotoEdit(PhotoEditKind.CONTRAST, amount = amount)))

    @Test
    fun onlyTheExactSuccessfullyRenderedCandidateCanAuthorizeApply() {
        val first = adjustment(20)
        val second = adjustment(30)
        val document = first.applyTo(base)
        val ready = PhotoDraftFrame(base, document, document, "pixels")
        assertTrue(PhotoDraftContract.reviewed(base, first, ready))
        assertFalse(PhotoDraftContract.reviewed(base, second, ready))
        assertFalse(PhotoDraftContract.reviewed(base, first, ready.copy(pending = true)))
        assertFalse(PhotoDraftContract.reviewed(base, first, ready.copy(error = "failed")))
        assertFalse(PhotoDraftContract.reviewed(base, first, ready.copy(image = null)))
        assertFalse(PhotoDraftContract.reviewed(base.copy(title = "changed"), first, ready))
    }

    @Test
    fun temporaryDocumentsCannotReplaceOriginalOrIntroduceMediaPaths() {
        PhotoDraftContract.validate(base, adjustment(20).applyTo(base))
        val changedAsset = base.assets.single().copy(relativePath = "assets/replacement")
        assertThrows(IllegalArgumentException::class.java) {
            PhotoDraftContract.validate(base, base.copy(assets = listOf(changedAsset)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PhotoDraftContract.validate(base, base.copy(id = "other"))
        }
    }

    @Test
    fun sliderFloodKeepsOneRendererAndOnlyTheLatestQueuedDraft() = runBlocking {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = mutableListOf<Int>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val queue =
            LatestPhotoPreview<Int>(
                this,
                { it == base },
                render = { document, _ ->
                    val count = active.incrementAndGet()
                    peak.accumulateAndGet(count, ::maxOf)
                    val amount = requireNotNull(document.photoEdits.last().amount)
                    synchronized(calls) { calls += amount }
                    if (amount == 10) {
                        started.countDown()
                        check(finish.await(3, TimeUnit.SECONDS))
                    }
                    active.decrementAndGet()
                    amount
                },
                dispose = {},
                coalesceMs = 0,
            )
        val originalBytes = ProjectCodec.encode(base)
        queue.request(base, adjustment(10).applyTo(base))
        withContext(Dispatchers.IO) { check(started.await(3, TimeUnit.SECONDS)) }
        (11..50).forEach { queue.request(base, adjustment(it).applyTo(base)) }
        assertTrue(queue.state.value.pending)
        finish.countDown()
        withTimeout(3_000) { while (!queue.state.value.ready) delay(5) }
        assertEquals(listOf(10, 50), synchronized(calls) { calls.toList() })
        assertEquals(1, peak.get())
        assertEquals(50, queue.state.value.image)
        assertEquals(originalBytes, ProjectCodec.encode(base))
        queue.clear()
        assertNull(queue.state.value.image)
        assertFalse(queue.state.value.pending)
    }

    @Test
    fun cancelAfterAllocationDisposesUnpublishedPixelsAndDoesNotPublish() = runBlocking {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val disposed = AtomicInteger()
        val queue =
            LatestPhotoPreview<String>(
                this,
                { it == base },
                render = { _, _ ->
                    started.countDown()
                    check(finish.await(3, TimeUnit.SECONDS))
                    "allocated"
                },
                dispose = { disposed.incrementAndGet() },
                coalesceMs = 0,
            )
        queue.request(base, adjustment(20).applyTo(base))
        withContext(Dispatchers.IO) { check(started.await(3, TimeUnit.SECONDS)) }
        queue.clear()
        finish.countDown()
        withTimeout(3_000) { while (disposed.get() != 1) delay(5) }
        assertNull(queue.state.value.image)
        assertFalse(queue.state.value.ready)
    }

    @Test
    fun failedPreviewCannotAuthorizeSaveAndCanBeRetriedWithoutChangingTheBase() = runBlocking {
        var fail = true
        val queue =
            LatestPhotoPreview<Int>(
                this,
                { it == base },
                render = { document, _ ->
                    if (fail) error("decoder failure")
                    requireNotNull(document.photoEdits.last().amount)
                },
                dispose = {},
                coalesceMs = 0,
            )
        val command = adjustment(20)
        queue.request(base, command.applyTo(base))
        withTimeout(3_000) { while (queue.state.value.error == null) delay(5) }
        assertFalse(PhotoDraftContract.reviewed(base, command, queue.state.value))
        assertTrue(base.photoEdits.isEmpty())
        fail = false
        queue.request(base, command.applyTo(base))
        withTimeout(3_000) { while (!queue.state.value.ready) delay(5) }
        assertTrue(PhotoDraftContract.reviewed(base, command, queue.state.value))
        queue.clear()
    }
}
