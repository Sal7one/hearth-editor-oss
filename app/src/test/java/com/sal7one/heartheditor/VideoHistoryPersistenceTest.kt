package com.sal7one.heartheditor

import dev.hearth.editor.core.*
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercises real checkpoint/journal/mirror files, without Android framework or a media decoder. */
class VideoHistoryPersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    private object Files : AtomicFiles {
        override fun read(file: File): ByteArray? = file.takeIf(File::isFile)?.readBytes()

        override fun write(file: File, bytes: ByteArray) {
            val next = File(file.path + ".tmp")
            next.writeBytes(bytes)
            check(next.renameTo(file))
        }
    }

    private val source =
        EditorProject(
            id = "video-history",
            title = "Timeline",
            kind = ProjectKind.VIDEO,
            assets =
                listOf(ProjectAsset("video", AssetKind.VIDEO, "assets/original", "source.mp4")),
            tracks =
                listOf(
                    TimelineTrack(
                        "v1",
                        TrackKind.VIDEO,
                        listOf(TimelineClip("clip", "video", 0, 0, 3_000_000)),
                    )
                ),
        )

    @Test
    fun trimHoldSecondSourceAndUndoSurviveFileAdapterReopen() {
        val directory = folder.newFolder()
        File(directory, "project.json").writeText(ProjectCodec.encode(source))
        fun open() = ProjectDocumentFiles(directory, Files) { 1_790_000_000_000 }
        var state = open().open().document
        val photo = ProjectAsset("photo", AssetKind.PHOTO, "assets/photo", "photo.png")
        val second = ProjectAsset("second", AssetKind.VIDEO, "assets/second", "second.mp4")
        val edits =
            listOf(
                AddStillClip(photo, "still", 1, 3_000_000),
                AddVideoClip(second, "second-clip", 2, 0, 2_000_000, 4_000_000),
                TrimSequenceClip("second-clip", 1_000_000, 3_000_000, 4_000_000),
                SetStillDuration("still", 1_000_000),
            )
        edits.forEach { command ->
            state = open().commit(state.project, state.revision, RecordVideoEdit(command)).document
            assertEquals(state, open().open().document)
        }
        assertEquals(
            listOf(0L, 3_000_000L, 4_000_000L),
            state.project.timelineSequencePlan().clips.map { it.startUs },
        )
        val beforeUndo = state
        state = open().commit(state.project, state.revision, UndoVideoEdit).document
        assertEquals(
            3_000_000L,
            open().open().document.project.timelineSequencePlan().clips[1].durationUs,
        )
        state = open().commit(state.project, state.revision, RedoVideoEdit).document
        assertEquals(beforeUndo.project.assets, state.project.assets)
        assertEquals(beforeUndo.project.tracks, state.project.tracks)
        assertEquals(state.project, ProjectCodec.decode(File(directory, "project.json").readText()))
    }

    @Test
    fun rotatedCheckpointRetainsBoundedUndoAndRefusesStaleCommits() {
        val directory = folder.newFolder()
        File(directory, "project.json").writeText(ProjectCodec.encode(source))
        fun open() = ProjectDocumentFiles(directory, Files) { 1_790_000_000_000 }
        var state = open().open().document
        repeat(34) { index ->
            state =
                open()
                    .commit(
                        state.project,
                        state.revision,
                        RecordVideoEdit(
                            TrimSequenceClip("clip", index.toLong() + 1, 3_000_000, 3_000_000)
                        ),
                    )
                    .document
        }
        assertEquals(34L, state.revision)
        assertEquals(
            VideoHistory.MAX_STATES,
            open().open().document.project.videoHistory!!.undo.size,
        )
        assertThrows(ProjectChangedException::class.java) {
            open().commit(source, 0, UndoVideoEdit)
        }
        state = open().commit(state.project, state.revision, UndoVideoEdit).document
        assertEquals(33L, state.project.timelineSequencePlan().clips.single().inUs)
        assertEquals(state, open().open().document)
    }
}
