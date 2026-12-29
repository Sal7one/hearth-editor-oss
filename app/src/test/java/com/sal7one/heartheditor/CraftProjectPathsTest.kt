package com.sal7one.heartheditor

import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CraftProjectPathsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val id = UUID.randomUUID().toString()

    @Test
    fun createsProjectAndAssetsInsidePrivateRoot() {
        val root = File(temporary.root, "craft-projects")
        val paths = CraftProjectPaths(root)
        val assets = paths.assets(id)
        assertEquals(File(root, "$id/assets"), assets)
        assertTrue(assets.isDirectory)
        assertEquals(assets, paths.assets(id))
    }

    @Test
    fun rejectsSymlinkedProjectAndPreservesTarget() {
        val root = temporary.newFolder("craft-projects")
        val outside = temporary.newFolder("outside")
        val marker = File(outside, "existing.txt").apply { writeText("keep") }
        Files.createSymbolicLink(File(root, id).toPath(), outside.toPath())
        assertThrows(IllegalStateException::class.java) { CraftProjectPaths(root).assets(id) }
        assertEquals("keep", marker.readText())
        assertTrue(!File(outside, "assets").exists())
    }

    @Test
    fun rejectsSymlinkedAssetsAndPreservesTarget() {
        val root = temporary.newFolder("craft-projects")
        val project = File(root, id).apply { mkdir() }
        val outside = temporary.newFolder("outside")
        val marker = File(outside, "existing.txt").apply { writeText("keep") }
        Files.createSymbolicLink(File(project, "assets").toPath(), outside.toPath())
        assertThrows(IllegalStateException::class.java) { CraftProjectPaths(root).assets(id) }
        assertEquals(listOf("existing.txt"), outside.list()!!.toList())
        assertEquals("keep", marker.readText())
    }

    @Test
    fun rejectsSymlinkedExportDirectoryAndPreservesTarget() {
        val root = temporary.newFolder("craft-projects")
        val project = File(root, id).apply { mkdir() }
        val outside = temporary.newFolder("outside")
        val marker = File(outside, "existing.txt").apply { writeText("keep") }
        Files.createSymbolicLink(File(project, "exports").toPath(), outside.toPath())
        assertThrows(IllegalStateException::class.java) { CraftProjectPaths(root).exports(id) }
        assertEquals(listOf("existing.txt"), outside.list()!!.toList())
        assertEquals("keep", marker.readText())
    }

    @Test
    fun rejectsRootLinkAndInvalidProjectIds() {
        val outside = temporary.newFolder("outside")
        val root = File(temporary.root, "craft-projects")
        Files.createSymbolicLink(root.toPath(), outside.toPath())
        assertThrows(IllegalStateException::class.java) { CraftProjectPaths(root).root() }
        assertThrows(IllegalArgumentException::class.java) {
            CraftProjectPaths(root).project("../outside")
        }
        assertTrue(outside.list()!!.isEmpty())
    }

    @Test
    fun rejectsFilesAtDirectoryBoundariesWithoutReplacingThem() {
        val root = temporary.newFolder("craft-projects")
        val project = File(root, id).apply { mkdir() }
        val assets = File(project, "assets").apply { writeText("keep") }
        assertThrows(IllegalStateException::class.java) { CraftProjectPaths(root).assets(id) }
        assertEquals("keep", assets.readText())
    }
}
