package dev.hearth.editor.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VideoHistoryTest {
    private val photo = ProjectAsset("still", AssetKind.PHOTO, "assets/still", "photo.png")
    private val add = AddStillClip(photo, "still-clip", 1, 3_000_000)

    @Test
    fun oneEditUndoRedoPersistsThroughCodecAndJournal() {
        val base = ProjectCheckpoint(0, fixtureVideo)
        val commands =
            listOf(
                RecordVideoEdit(add),
                RecordVideoEdit(SetStillDuration("still-clip", 1_000_000)),
                UndoVideoEdit,
                RedoVideoEdit,
            )
        var state = base
        var bytes = ByteArray(0)
        commands.forEach { command ->
            val ready =
                assertIs<AppendResult.Ready>(
                    AutosaveJournal.prepareAppend(state, state.revision, command)
                )
            state = ready.next
            bytes += ready.record
        }
        val result =
            assertIs<ReplayResult.Recovered>(AutosaveJournal.replay(base, bytes)).state.project
        assertEquals(state.project, result)
        assertEquals(2, result.videoHistory!!.undo.size)
        assertEquals(1_000_000L, result.timelineSequencePlan().clips[1].durationUs)
        assertEquals(result, ProjectCodec.decode(ProjectCodec.encode(result)))
        assertFalse("videoHistory" in ProjectCodec.encode(fixtureVideo))
        assertTrue(
            ProjectBundleFormat.CAPABILITY_VIDEO_HISTORY in
                ProjectBundleCodec.requiredCapabilities(result)
        )
        assertFalse(
            ProjectBundleFormat.CAPABILITY_VIDEO_HISTORY in
                ProjectBundleCodec.requiredCapabilities(fixtureVideo)
        )
    }

    @Test
    fun removedAssetRemainsAvailableToUndoAndRedo() {
        val inserted = RecordVideoEdit(add).applyTo(fixtureVideo)
        val removed = RecordVideoEdit(RemoveSequenceClip("still-clip")).applyTo(inserted)
        assertTrue(removed.assets.none { it.id == photo.id })
        assertTrue(photo in VideoHistory.retainedAssets(removed))
        val restored = UndoVideoEdit.applyTo(removed)
        assertEquals(inserted.assets, restored.assets)
        assertEquals(inserted.tracks, restored.tracks)
        assertEquals(removed.assets, RedoVideoEdit.applyTo(restored).assets)
        assertTrue(photo in VideoHistory.retainedAssets(UndoVideoEdit.applyTo(inserted)))
    }

    @Test
    fun newEditClearsRedoAndOldestHistoryIsBounded() {
        var state = RecordVideoEdit(add).applyTo(fixtureVideo)
        repeat(VideoHistory.MAX_STATES + 4) { index ->
            state =
                RecordVideoEdit(SetStillDuration("still-clip", 200_000L + index * 10_000L))
                    .applyTo(state)
        }
        assertEquals(VideoHistory.MAX_STATES, state.videoHistory!!.undo.size)
        state = UndoVideoEdit.applyTo(state)
        assertEquals(1, state.videoHistory!!.redo.size)
        state = RecordVideoEdit(SetStillDuration("still-clip", 1_000_000)).applyTo(state)
        assertTrue(state.videoHistory!!.redo.isEmpty())
        assertEquals(VideoHistory.MAX_STATES, state.videoHistory!!.undo.size)
    }

    @Test
    fun noOpDoesNotCreateAnUndoAndHistoryCommandsCannotBeWrapped() {
        assertEquals(
            fixtureVideo,
            RecordVideoEdit(DocumentCommand.TrimVideo(510_000, 1_730_000, 3_000_000))
                .applyTo(fixtureVideo),
        )
        assertEquals(fixtureVideo, UndoVideoEdit.applyTo(fixtureVideo))
        listOf(UndoVideoEdit, RedoVideoEdit, RecordVideoEdit(add)).forEach {
            assertFailsWith<IllegalArgumentException> { RecordVideoEdit(it).applyTo(fixtureVideo) }
        }
        assertFailsWith<IllegalArgumentException> { RecordVideoEdit(add).applyTo(fixturePhoto) }
    }

    @Test
    fun historyGrowthIsRefusedBeforeAnUncheckpointableJournalRecordExists() {
        val metadata = "測".repeat(1_000)
        val base =
            fixtureVideo.copy(
                assets =
                    fixtureVideo.assets +
                        (1..95).map {
                            ProjectAsset("extra-$it", AssetKind.VIDEO, "assets/extra-$it", metadata)
                        }
            )
        var state = ProjectCheckpoint(0, base)
        var rejected = false
        repeat(VideoHistory.MAX_STATES) { index ->
            if (!rejected) {
                when (
                    val result =
                        AutosaveJournal.prepareAppend(
                            state,
                            state.revision,
                            RecordVideoEdit(
                                TrimSequenceClip("clip-1", 510_001L + index, 1_730_000, 3_000_000)
                            ),
                        )
                ) {
                    is AppendResult.Ready -> {
                        state = result.next
                        assertTrue(
                            ProjectDocumentCodec.encode(state).encodeToByteArray().size <=
                                DocumentSchema.MAX_DOCUMENT_BYTES
                        )
                    }
                    is AppendResult.Rejected -> {
                        assertTrue(
                            result.reason.contains("Document exceeds its size limit"),
                            result.reason,
                        )
                        rejected = true
                    }
                    else -> error("Unexpected append result $result")
                }
            }
        }
        assertTrue(rejected, "Long metadata should hit the byte bound before the state-count bound")
        assertTrue(state.revision in 1 until VideoHistory.MAX_STATES.toLong())
        assertIs<DocumentRead.Opened>(ProjectDocumentCodec.read(ProjectDocumentCodec.encode(state)))
    }

    @Test
    fun malformedHistoryCannotRebindAnAssetOrRestoreBrokenTracks() {
        val changed = RecordVideoEdit(add).applyTo(fixtureVideo)
        val original = changed.videoHistory!!.undo.single()
        val rebound =
            original.copy(assets = original.assets.map { it.copy(relativePath = "assets/other") })
        assertFailsWith<IllegalArgumentException> {
            ProjectCodec.encode(
                changed.copy(videoHistory = VideoHistoryState(undo = listOf(rebound)))
            )
        }
        val priorAsset = original.assets.single()
        val aliased =
            original.copy(
                assets = listOf(priorAsset.copy(id = "other-id")),
                tracks =
                    original.tracks.map { track ->
                        track.copy(clips = track.clips.map { it.copy(assetId = "other-id") })
                    },
            )
        assertFailsWith<IllegalArgumentException> {
            ProjectCodec.encode(
                changed.copy(videoHistory = VideoHistoryState(undo = listOf(aliased)))
            )
        }
        val dangling = original.copy(assets = emptyList())
        assertFailsWith<IllegalArgumentException> {
            DocumentSchema.requireRules(
                changed.copy(videoHistory = VideoHistoryState(undo = listOf(dangling)))
            )
        }
    }
}
