package com.sal7one.heartheditor

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftEditedCopyTest {
    @get:Rule val temp = TemporaryFolder()

    private val project = CraftProject(UUID.randomUUID().toString(), "My video", false, 12L)
    private lateinit var library: File
    private lateinit var source: File

    @Before
    fun setUp() {
        library = temp.newFolder("craft-projects").canonicalFile
        source = File(library, project.id).apply { mkdir() }
        File(source, "library.json").writeText("original")
        File(source, "assets").mkdir()
        File(source, "assets/input.mp4").writeText("movie")
        File(source, "overlays").mkdir()
        File(source, "overlays/label.png").writeText("label")
        File(source, "project.fcproj").writeText(File(source, "assets/input.mp4").path)
        File(source, "exports").mkdir()
        File(source, "exports/output.mp4").writeText("private")
        File(source, "review.json").writeText("approval")
    }

    // Stand in for JNI. The native MediaRef rewrite has its own Rust tests.
    private fun stage() = runBlocking {
        CraftEditedCopy.stage(source, project, "Ramp", """{"kind":"retime"}""") { input, output, raw ->
            val args = Json.parseToJsonElement(raw).jsonObject
            val text = File(input).readText()
            val result = when (args.getValue("kind").jsonPrimitive.content) {
                "retime" -> "retimed $text"
                "relocate" -> text.replace(
                    args.getValue("sourceRoot").jsonPrimitive.content,
                    args.getValue("destinationRoot").jsonPrimitive.content,
                )
                else -> error("Unexpected operation")
            }
            check(File(output).createNewFile())
            File(output).writeText(result)
        }
    }

    private fun publish(copy: CraftEditedCopy) = copy.publish(library) { folder, saved ->
        assertFalse(File(library, saved.id).exists())
        File(folder, "library.json").writeText(saved.title)
    }

    @Test
    fun publishesAfterApprovalWithIndependentAssetNamesAndNoPriorApprovals() {
        val original = File(source, "project.fcproj").readText()
        val copy = stage()
        assertEquals(listOf(project.id), library.list()!!.toList())
        assertEquals("retimed ${copy.directory}/assets/input.mp4", File(copy.directory, "project.fcproj").readText())
        val saved = publish(copy)
        val target = File(library, saved.id)
        assertNotEquals(project.id, saved.id)
        assertEquals("My video · Ramp", File(target, "library.json").readText())
        assertEquals("retimed $target/assets/input.mp4", File(target, "project.fcproj").readText())
        assertEquals(original, File(source, "project.fcproj").readText())
        assertEquals("original", File(source, "library.json").readText())
        assertFalse(File(target, "review.json").exists())
        assertFalse(File(target, "exports").exists())
        assertThrows(IllegalStateException::class.java) { publish(copy) }
        copy.discard()
        assertFalse(copy.directory.exists())
        // Imports are immutable. Each project's directory entry survives deleting the other.
        assertTrue(File(source, "assets/input.mp4").delete())
        assertEquals("movie", File(target, "assets/input.mp4").readText())
        assertTrue(File(target, "overlays/label.png").delete())
        assertEquals("label", File(source, "overlays/label.png").readText())
    }

    @Test
    fun cancellationCannotDeleteOriginalOrPublish() {
        val pending = stage()
        pending.discard()
        pending.discard()
        assertFalse(pending.directory.exists())
        assertThrows(IllegalStateException::class.java) { publish(pending) }
        assertEquals("movie", File(source, "assets/input.mp4").readText())
        assertEquals(listOf(project.id), library.list()!!.toList())
    }

    @Test
    fun staleOriginalAndStalePreviewRequireFreshReview() {
        for (editOriginal in listOf(false, true)) {
            val pending = stage()
            File(if (editOriginal) source else pending.directory, "project.fcproj").appendText("change")
            assertThrows(IllegalStateException::class.java) { publish(pending) }
            pending.discard()
            assertEquals(listOf(project.id), library.list()!!.toList())
        }
    }

    @Test
    fun failedTransformAndMetadataWriteDoNotLeaveVisibleProjects() {
        assertThrows(IOException::class.java) {
            runBlocking {
                CraftEditedCopy.stage(source, project, "Reorder", """{"kind":"reorder"}""") { _, output, _ ->
                    File(output).writeText("incomplete")
                    throw IOException("native error")
                }
            }
        }
        assertEquals(listOf(library.name), temp.root.list()!!.toList())
        val pending = stage()
        assertThrows(IOException::class.java) {
            pending.publish(library) { _, _ -> throw IOException("out of space") }
        }
        pending.discard()
        assertEquals(listOf(project.id), library.list()!!.toList())
        assertEquals("original", File(source, "library.json").readText())
    }

    @Test
    fun cleansOnlyAbandonedPrivateReviewsAndPreservesLiveCopies() {
        val id = UUID.randomUUID().toString()
        val stale = temp.newFolder(".craft-edit-$id")
        File(stale, ".hearth-unpublished-edit-v1").writeText(id)
        val unknown = temp.newFolder(".craft-edit-${UUID.randomUUID()}")
        val unrelated = File(unknown, "keep").apply { writeText("keep") }
        Files.createSymbolicLink(File(stale, "trap").toPath(), unknown.toPath())
        val first = stage()
        assertFalse(stale.exists())
        val second = stage()
        assertTrue(first.directory.exists())
        assertEquals("keep", unrelated.readText())
        first.discard()
        second.discard()
    }

    @Test
    fun missingPreviewMediaCannotBePublished() {
        val copy = stage()
        assertTrue(File(copy.directory, "assets/input.mp4").delete())
        assertThrows(IllegalStateException::class.java) { publish(copy) }
        copy.discard()
        assertEquals("movie", File(source, "assets/input.mp4").readText())
    }

    @Test
    fun rejectsLinksAndPreservesCollidingDestination() {
        val outside = temp.newFile("keep").apply { writeText("keep") }
        val link = File(source, "assets/alias").toPath()
        Files.createSymbolicLink(link, outside.toPath())
        assertThrows(IllegalStateException::class.java) { stage() }
        Files.delete(link)
        val pending = stage()
        val existing = File(library, pending.project.id).apply { mkdir() }
        val marker = File(existing, "marker").apply { writeText("existing") }
        assertThrows(IllegalStateException::class.java) { publish(pending) }
        pending.discard()
        assertEquals("existing", marker.readText())
        assertEquals("keep", outside.readText())
    }
}
