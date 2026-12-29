package com.sal7one.heartheditor

import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.SplitVideoClip
import dev.hearth.editor.core.TimelineClip
import dev.hearth.editor.core.TimelineTrack
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.UndoVideoSplit
import dev.hearth.editor.core.videoSplitSegments
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoSplitPersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    private object PlainFiles : AtomicFiles {
        override fun read(file: File): ByteArray? = if (file.isFile) file.readBytes() else null

        override fun write(file: File, bytes: ByteArray) {
            val temporary = File(file.path + ".tmp")
            temporary.writeBytes(bytes)
            check(temporary.renameTo(file))
        }
    }

    private val clip = TimelineClip("clip", "video", 0, 510_000, 1_730_000)
    private val source =
        EditorProject(
            id = "video-split-project",
            title = "Split fixture",
            kind = ProjectKind.VIDEO,
            assets =
                listOf(ProjectAsset("video", AssetKind.VIDEO, "assets/original", "source.mp4")),
            tracks = listOf(TimelineTrack("v1", TrackKind.VIDEO, listOf(clip))),
        )

    @Test
    fun splitAndInverseSurviveReopenThroughTheActualFileAdapter() {
        val directory =
            folder.newFolder().also {
                File(it, "project.json").writeText(ProjectCodec.encode(source))
            }
        fun adapter() = ProjectDocumentFiles(directory, PlainFiles) { 1_790_000_000_000 }

        val split =
            adapter().commit(source, 0, SplitVideoClip("v1", "clip", "right", 1_010_000)).document
        assertEquals(1L, split.revision)
        assertEquals(500_000L, split.project.videoSplitSegments().left.durationUs)
        assertEquals(split.project, ProjectCodec.decode(File(directory, "project.json").readText()))
        assertEquals(split, adapter().open().document)

        assertThrows(ProjectChangedException::class.java) {
            adapter().commit(source, 0, UndoVideoSplit("v1", clip, "right", 1_010_000))
        }
        val undone =
            adapter()
                .commit(
                    split.project,
                    split.revision,
                    UndoVideoSplit("v1", clip, "right", 1_010_000),
                )
                .document
        assertEquals(2L, undone.revision)
        assertEquals(source, undone.project)
        assertEquals(source, adapter().open().document.project)
        assertEquals(source, ProjectCodec.decode(File(directory, "project.json").readText()))
    }
}
