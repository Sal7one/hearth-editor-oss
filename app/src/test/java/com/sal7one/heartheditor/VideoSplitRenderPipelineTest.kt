package com.sal7one.heartheditor

import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectKind
import dev.hearth.editor.core.TimelineClip
import dev.hearth.editor.core.TimelineTrack
import dev.hearth.editor.core.TrackKind
import dev.hearth.editor.core.singleVideoTrimPlan
import dev.hearth.editor.core.splitVideoClip
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoSplitRenderPipelineTest {
    @get:Rule val folder = TemporaryFolder()

    private val split =
        EditorProject(
                id = "video-project",
                title = "Split",
                kind = ProjectKind.VIDEO,
                assets =
                    listOf(ProjectAsset("source", AssetKind.VIDEO, "assets/original", "clip.mp4")),
                tracks =
                    listOf(
                        TimelineTrack(
                            "v1",
                            TrackKind.VIDEO,
                            listOf(TimelineClip("clip", "source", 0, 510_000, 1_730_000)),
                        )
                    ),
            )
            .splitVideoClip("v1", "clip", "right", 1_010_000)

    private fun artifact(project: EditorProject, name: String): RenderedVideoTrim =
        RenderedVideoTrim(
            project,
            folder.newFile(name).also { it.writeBytes(byteArrayOf(1, 2, 3)) },
        )

    @Test
    fun rendersEachHalfWithTheExistingSingleTrimPlanAndReturnsOnlyACompletePair() {
        val ranges = mutableListOf<Pair<Long, Long>>()
        val progress = mutableListOf<Double>()
        val output =
            renderSplitParts(split, { false }, progress::add) { segment, _, notify ->
                val plan = segment.singleVideoTrimPlan()
                ranges += plan.inUs to plan.outUs
                notify(0.5)
                artifact(segment, "part-${ranges.size}.mp4")
            }
        assertEquals(listOf(510_000L to 1_010_000L, 1_010_000L to 1_730_000L), ranges)
        assertEquals(listOf(0.25, 0.75, 1.0), progress)
        assertEquals(split, output.project)
        assertTrue(output.left.file.isFile && output.right.file.isFile)
        output.discard()
        assertFalse(output.left.file.exists())
        assertFalse(output.right.file.exists())
    }

    @Test
    fun secondRenderFailureDeletesTheCompletedFirstPart() {
        var first: File? = null
        var count = 0
        assertThrows(IllegalStateException::class.java) {
            renderSplitParts(split, { false }, {}) { segment, _, _ ->
                count++
                if (count == 2) error("native second segment failed")
                artifact(segment, "first.mp4").also { first = it.file }
            }
        }
        assertEquals(2, count)
        assertFalse(first!!.exists())
    }

    @Test
    fun cancellationBetweenPartsDeletesTheFirstAndNeverStartsTheSecond() {
        var cancel = false
        var count = 0
        var first: File? = null
        assertThrows(CancellationException::class.java) {
            renderSplitParts(split, { cancel }, {}) { segment, _, _ ->
                count++
                val rendered = artifact(segment, "first.mp4")
                first = rendered.file
                cancel = true
                rendered
            }
        }
        assertEquals(1, count)
        assertFalse(first!!.exists())
    }

    @Test
    fun incompleteSecondArtifactDeletesBothSides() {
        val files = mutableListOf<File>()
        assertThrows(IllegalStateException::class.java) {
            renderSplitParts(split, { false }, {}) { segment, _, _ ->
                val file = folder.newFile("part-${files.size}.mp4")
                if (files.isEmpty()) file.writeBytes(byteArrayOf(1))
                files += file
                RenderedVideoTrim(segment, file)
            }
        }
        assertEquals(2, files.size)
        files.forEach { assertFalse(it.exists()) }
    }
}
