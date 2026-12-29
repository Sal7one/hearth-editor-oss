package com.sal7one.heartheditor

import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LegacyPreservedInventoryTest {
    private val id = "11111111-1111-1111-1111-111111111111"

    @Test fun distinguishesMirrorReferenceFromUncertainWithoutChangingFiles() {
        val root = Files.createTempDirectory("legacy-inventory").toFile()
        try {
            val project = root.resolve(id).apply { mkdir() }
            val assets = project.resolve("assets").apply { mkdir() }
            val original = assets.resolve("original").apply { writeText("original") }
            val retained = assets.resolve("still-pending").apply { writeText("keep") }
            val document = EditorProject(id = id, title = "Photo", kind = ProjectKind.PHOTO,
                assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Photo")))
            val mirror = project.resolve("project.json").apply { writeText(ProjectCodec.encode(document)) }
            val journal = project.resolve("document.journal").apply { writeText("uncertain") }
            val before = listOf(original, retained, mirror, journal).map { it.readBytes().toList() }
            val result = LegacyPreservedInventoryReader.inspect(root).projects.single()
            assertTrue(result.mirrorReadable)
            assertEquals(LegacyAssetObservation.MIRROR_REFERENCED, result.assets.single { it.name == "original" }.observation)
            assertEquals(LegacyAssetObservation.UNCERTAIN, result.assets.single { it.name == "still-pending" }.observation)
            assertEquals(before, listOf(original, retained, mirror, journal).map { it.readBytes().toList() })
        } finally { root.deleteRecursively() }
    }

    @Test fun incompleteMirrorAndSymlinkAreNeverTreatedAsSafe() {
        val root = Files.createTempDirectory("legacy-inventory-unsafe").toFile()
        try {
            val project = root.resolve(id).apply { mkdir() }
            val assets = project.resolve("assets").apply { mkdir() }
            assets.resolve("saved").writeText("keep")
            val outside = root.resolve("external").apply { writeText("outside") }
            Files.createSymbolicLink(assets.resolve("link").toPath(), outside.toPath())
            val result = LegacyPreservedInventoryReader.inspect(root).projects.single { it.directory == id }
            assertFalse(result.mirrorReadable)
            assertEquals(LegacyAssetObservation.UNCERTAIN, result.assets.single { it.name == "saved" }.observation)
            assertEquals(LegacyAssetObservation.UNREADABLE, result.assets.single { it.name == "link" }.observation)
            assertEquals("outside", outside.readText())
        } finally { root.deleteRecursively() }
    }

    @Test fun reportsTruncatedAssetLists() {
        val root = Files.createTempDirectory("legacy-inventory-bound").toFile()
        try {
            val assets = root.resolve(id).apply { mkdir() }.resolve("assets").apply { mkdir() }
            repeat(101) { assets.resolve("file-$it").writeText("x") }
            val result = LegacyPreservedInventoryReader.inspect(root).projects.single()
            assertEquals(100, result.assets.size)
            assertTrue(result.assetsIncomplete)
        } finally { root.deleteRecursively() }
    }
}
