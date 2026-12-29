package com.sal7one.heartheditor

import dev.hearth.editor.core.AddStillClip
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.DocumentCommand
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.RecordVideoEdit
import dev.hearth.editor.core.SetStillDuration
import dev.hearth.editor.core.TimelineClip
import dev.hearth.editor.core.TimelineTrack
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.TrimSequenceClip
import dev.hearth.editor.core.timelineSequencePlan
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Preview uses real document commands, but an injected renderer so no Android decoder is needed.
 */
class VideoDraftPreviewTest {
    @get:Rule val folder = TemporaryFolder()

    private object Files : AtomicFiles {
        override fun read(file: File) = file.takeIf { it.isFile }?.readBytes()

        override fun write(file: File, bytes: ByteArray) {
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(bytes)
            check(temporary.renameTo(file))
        }
    }

    private val source =
        EditorProject(
            id = "draft-video",
            title = "Draft video",
            kind = ProjectKind.VIDEO,
            assets = listOf(ProjectAsset("video", AssetKind.VIDEO, "assets/source", "video.mp4")),
            tracks =
                listOf(
                    TimelineTrack(
                        "v1",
                        TrackKind.VIDEO,
                        listOf(TimelineClip("clip", "video", 0, 0, 4_000_000)),
                    )
                ),
        )

    private fun directory(project: EditorProject = source): File =
        folder.newFolder().also { File(it, "project.json").writeText(ProjectCodec.encode(project)) }

    private fun snapshot(directory: File): Map<String, ByteArray> =
        directory
            .walkTopDown()
            .filter { it.isFile }
            .associate {
                it.relativeTo(directory).path to it.readBytes()
            }

    private fun assertUnchanged(before: Map<String, ByteArray>, directory: File) {
        val after = snapshot(directory)
        assertEquals(before.keys, after.keys)
        before.forEach { (path, bytes) -> assertArrayEquals(path, bytes, after.getValue(path)) }
    }

    private fun rendered(project: EditorProject): RenderedVideoTrim =
        RenderedVideoTrim(project, folder.newFile().apply { writeText("bounded fake MP4") })

    private suspend fun VideoDraftPreview.ready() =
        withTimeout(5_000) {
            state.first { it is VideoPreviewState.Ready } as VideoPreviewState.Ready
        }

    @Test
    fun pendingReplacementRetainsLastFrameButCannotSaveItAsTheNewRequest() = runBlocking {
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val preview =
            VideoDraftPreview(
                this,
                { it == source },
                { p, _, _ ->
                    if (++calls == 2) release.await()
                    rendered(p)
                },
                dispatcher = Dispatchers.Unconfined,
                coalesceMs = 0,
            )
        try {
            preview.request(source, DocumentCommand.TrimVideo(0, 2_000_000, 4_000_000))
            val first = preview.ready()
            val next = DocumentCommand.TrimVideo(1_000_000, 4_000_000, 4_000_000)
            preview.request(source, next)
            assertEquals(first, preview.displayed.value)
            assertTrue(first.rendered.file.isFile)
            assertNull(preview.take(source, next))
            release.complete(Unit)
            val second = preview.ready()
            assertEquals(second, preview.displayed.value)
            assertFalse(first.rendered.file.exists())
            preview.clear()
            assertNull(preview.displayed.value)
            assertFalse(second.rendered.file.exists())
        } finally {
            release.complete(Unit)
            preview.clear()
        }
    }

    @Test
    fun browsingAndCancelNeverWriteProjectOrHistory() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val preview =
            VideoDraftPreview(this, { it == source }, { p, _, _ -> rendered(p) }, coalesceMs = 0)
        try {
            val command = DocumentCommand.TrimVideo(1_000_000, 3_000_000, 4_000_000)
            preview.request(source, command)
            val ready = preview.ready()
            assertEquals(2_000_000L, ready.rendered.project.timelineSequencePlan().durationUs)
            assertNull(ready.rendered.project.videoHistory)
            assertUnchanged(before, directory)
            preview.clear()
            assertFalse(ready.rendered.file.exists())
            assertEquals(VideoPreviewState.Idle, preview.state.value)
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
        }
    }

    @Test
    fun selectedClipTrimAndPhotoHoldEvaluateWithoutCommitting() = runBlocking {
        val sequence =
            AddStillClip(
                    ProjectAsset("photo", AssetKind.PHOTO, "assets/photo", "photo.png"),
                    "still",
                    1,
                    3_000_000,
                )
                .applyTo(source)
        val directory = directory(sequence)
        val before = snapshot(directory)
        val preview =
            VideoDraftPreview(this, { it == sequence }, { p, _, _ -> rendered(p) }, coalesceMs = 0)
        try {
            preview.request(sequence, TrimSequenceClip("clip", 500_000, 2_000_000, 4_000_000))
            val trim = preview.ready().rendered
            assertEquals(1_500_000L, trim.project.timelineSequencePlan().clips[1].startUs)
            assertUnchanged(before, directory)
            preview.request(sequence, SetStillDuration("still", 1_000_000))
            val hold = preview.ready().rendered
            assertEquals(5_000_000L, hold.project.timelineSequencePlan().durationUs)
            assertFalse(trim.file.exists())
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
        }
    }

    @Test
    fun rapidFieldChangesRenderOnlyTheLatestCandidate() = runBlocking {
        val calls = AtomicInteger()
        val preview =
            VideoDraftPreview(
                this,
                { it == source },
                { p, _, _ ->
                    calls.incrementAndGet()
                    rendered(p)
                },
                coalesceMs = 100,
            )
        try {
            repeat(20) { index ->
                preview.request(
                    source,
                    DocumentCommand.TrimVideo(index * 1_000L, 3_000_000, 4_000_000),
                )
            }
            val ready = preview.ready()
            assertEquals(19_000L, ready.rendered.project.timelineSequencePlan().clips.single().inUs)
            assertEquals(1, calls.get())
        } finally {
            preview.clear()
        }
    }

    @Test
    fun cancelledLateNativeOutputIsDeletedAndRendersNeverOverlap() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val lateFile = CompletableDeferred<File>()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val calls = AtomicInteger()
        val preview =
            VideoDraftPreview(
                scope,
                { it == source },
                { p, cancel, _ ->
                    val count = active.incrementAndGet()
                    maxActive.updateAndGet { maxOf(it, count) }
                    try {
                        if (calls.incrementAndGet() == 1) {
                            entered.complete(Unit)
                            withContext(NonCancellable) { release.await() }
                            assertTrue(cancel())
                            rendered(p).also { lateFile.complete(it.file) }
                        } else rendered(p)
                    } finally {
                        active.decrementAndGet()
                    }
                },
                coalesceMs = 0,
            )
        try {
            preview.request(source, DocumentCommand.TrimVideo(0, 2_000_000, 4_000_000))
            withTimeout(5_000) { entered.await() }
            val latest = DocumentCommand.TrimVideo(1_000_000, 3_000_000, 4_000_000)
            preview.request(source, latest)
            release.complete(Unit)
            assertEquals(latest, preview.ready().request.command)
            assertFalse(lateFile.await().exists())
            assertEquals(1, maxActive.get())
        } finally {
            release.complete(Unit)
            preview.clear()
            scope.cancel()
        }
    }

    @Test
    fun changedSavedBaseRejectsCompletedDraftAndDeletesItsFile() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<RenderedVideoTrim>()
        var current = source
        val preview =
            VideoDraftPreview(
                this,
                { it == current },
                { p, _, _ ->
                    entered.complete(Unit)
                    release.await()
                    rendered(p).also { completed.complete(it) }
                },
                coalesceMs = 0,
            )
        try {
            preview.request(source, DocumentCommand.TrimVideo(0, 2_000_000, 4_000_000))
            entered.await()
            current = source.copy(title = "Changed")
            release.complete(Unit)
            val late = completed.await()
            withTimeout(5_000) { preview.state.first { it == VideoPreviewState.Idle } }
            assertFalse(late.file.exists())
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
        }
    }

    @Test
    fun saveJournalsExactlyOneEditAndCanPromoteOnlyMatchingPreview() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val files = ProjectDocumentFiles(directory, Files) { 1_790_000_000_000 }
        var current = source
        val preview =
            VideoDraftPreview(this, { it == current }, { p, _, _ -> rendered(p) }, coalesceMs = 0)
        var taken: RenderedVideoTrim? = null
        try {
            val command = TrimSequenceClip("clip", 500_000, 3_000_000, 4_000_000)
            preview.request(current, command)
            preview.ready()
            assertNull(preview.take(current, command.copy(inUs = 600_000)))
            taken = checkNotNull(preview.take(current, command))
            assertUnchanged(before, directory)
            val saved = files.commit(current, 0, RecordVideoEdit(command)).document
            current = saved.project
            assertEquals(1L, saved.revision)
            assertEquals(1, current.videoHistory!!.undo.size)
            assertEquals(current, taken.project.copy(videoHistory = current.videoHistory))
            preview.clear()
            assertTrue(taken.file.exists())
            assertEquals(saved, files.open().document)
        } finally {
            preview.clear()
            taken?.discard()
        }
    }

    @Test
    fun savedPreviewPreparationAndOwnershipTransferDoNotJournalAnEdit() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val preview =
            VideoDraftPreview(this, { it == source }, { p, _, _ -> rendered(p) }, coalesceMs = 0)
        var taken: RenderedVideoTrim? = null
        try {
            preview.request(source, null)
            assertEquals(source, preview.ready().rendered.project)
            taken = checkNotNull(preview.take(source, null))
            preview.clear()
            assertTrue(taken.file.exists())
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
            taken?.discard()
        }
    }

    @Test
    fun rendererFailureKeepsSavedMediaAndDoesNotWriteHistory() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val savedFile = rendered(source)
        val preview =
            VideoDraftPreview(
                this,
                { it == source },
                { _, _, _ -> error("decoder failed") },
                coalesceMs = 0,
            )
        try {
            preview.request(source, DocumentCommand.TrimVideo(0, 2_000_000, 4_000_000))
            val failed =
                withTimeout(5_000) { preview.state.first { it is VideoPreviewState.Failed } }
            assertEquals("decoder failed", (failed as VideoPreviewState.Failed).message)
            assertTrue(savedFile.file.exists())
            assertNull(preview.take(source, DocumentCommand.TrimVideo(0, 2_000_000, 4_000_000)))
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
            savedFile.discard()
        }
    }

    @Test
    fun invalidRangeNeverCallsRendererOrTouchesProject() = runBlocking {
        val directory = directory()
        val before = snapshot(directory)
        val calls = AtomicInteger()
        val preview =
            VideoDraftPreview(
                this,
                { true },
                { p, _, _ ->
                    calls.incrementAndGet()
                    rendered(p)
                },
                coalesceMs = 0,
            )
        try {
            preview.request(source, DocumentCommand.TrimVideo(3_000_000, 2_000_000, 4_000_000))
            assertTrue(preview.state.value is VideoPreviewState.Failed)
            assertEquals(0, calls.get())
            assertUnchanged(before, directory)
        } finally {
            preview.clear()
        }
    }
}
