package com.sal7one.heartheditor

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.hearth.editor.core.AssetKind
import dev.hearth.editor.core.EditorProject
import dev.hearth.editor.core.ProjectAsset
import dev.hearth.editor.core.ProjectCodec
import dev.hearth.editor.core.ProjectKind
import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android AtomicFile/filesystem boundaries, with no imported user media. */
@RunWith(AndroidJUnit4::class)
class ProjectStoreBoundaryTest {
    @Test
    fun projectAndOwnedAssetRoundTripThroughStorage() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            store.save(project)
            val expected =
                File(fixture.application.filesDir, "projects/${project.id}/assets/original")
                    .canonicalFile
            expected.parentFile!!.mkdirs()
            expected.writeBytes(byteArrayOf(1, 2, 3))
            assertEquals(project, store.load(project.id))
            assertEquals(expected, store.assetFile(store.load(project.id), project.assets.single()))
            assertArrayEquals(
                byteArrayOf(1, 2, 3),
                store.assetFile(project, project.assets.single()).readBytes(),
            )
        }

    @Test
    fun malformedProjectIdsCannotReadOrCreateStorage() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            listOf(
                    "../outside",
                    "-".repeat(36),
                    "f".repeat(36),
                    "ABCDEFAB-0000-4000-8000-000000000001",
                    "0000000-00000-4000-8000-000000000001",
                )
                .forEach { id ->
                    expectEditorFailure<IllegalArgumentException> { store.load(id) }
                    expectEditorFailure<IllegalArgumentException> {
                        store.save(project.copy(id = id))
                    }
                    expectEditorFailure<IllegalArgumentException> {
                        store.assetFile(project.copy(id = id), project.assets.single())
                    }
                }
            assertTrue(
                File(fixture.application.filesDir, "projects").listFiles().orEmpty().isEmpty()
            )
        }

    @Test
    fun scanPreservesHealthyProjectsAndReportsEachDamagedDocument() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val healthy = photo()
            val identityMismatch = photo()
            val corrupt = photo()
            val missing = photo()
            listOf(healthy, identityMismatch, corrupt).forEach(store::save)
            document(fixture, identityMismatch.id)
                .writeText(
                    ProjectCodec.encode(identityMismatch.copy(id = UUID.randomUUID().toString()))
                )
            document(fixture, corrupt.id).writeText("{broken")
            document(fixture, missing.id).parentFile!!.mkdirs()

            expectEditorFailure<IllegalStateException> { store.load(identityMismatch.id) }
            val scan = store.scan()
            assertEquals(listOf(healthy), scan.projects)
            assertEquals(
                setOf(identityMismatch.id, corrupt.id, missing.id),
                scan.issues.map { it.id }.toSet(),
            )
            assertTrue(scan.issues.all { it.message.isNotBlank() })
            assertTrue(document(fixture, corrupt.id).exists())
            assertEquals(listOf(healthy), store.list())
        }

    @Test
    fun unsafeAssetPathsInSavedJsonAreRejectedOnRead() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            store.save(project)
            listOf(
                    "../outside",
                    "/outside",
                    "assets/../outside",
                    "assets/./original",
                    "assets//original",
                    "assets\\original",
                    "content://outside",
                )
                .forEach { path ->
                    val json = JSONObject(ProjectCodec.encode(project))
                    json.getJSONArray("assets").getJSONObject(0).put("relativePath", path)
                    document(fixture, project.id).writeText(json.toString())
                    expectEditorFailure<IllegalArgumentException> { store.load(project.id) }
                }
        }

    @Test
    fun matchingAssetIdCannotSubstituteADifferentPathOrMetadata() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            val asset = project.assets.single()
            store.save(project)
            listOf(
                    asset.copy(relativePath = "assets/other"),
                    asset.copy(displayName = "Other"),
                    asset.copy(id = "foreign"),
                )
                .forEach { substituted ->
                    expectEditorFailure<IllegalArgumentException> {
                        store.assetFile(project, substituted)
                    }
                }
        }

    @Test
    fun assetDirectorySymlinkCannotEscapeProjectStorage() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            store.save(project)
            val outside = File(fixture.directory, "outside").apply { mkdirs() }
            val sentinel = File(outside, "original").apply { writeText("do not read or overwrite") }
            val link = File(document(fixture, project.id).parentFile, "assets")
            Os.symlink(outside.path, link.path)
            try {
                expectEditorFailure<IllegalArgumentException> {
                    store.assetFile(project, project.assets.single())
                }
                assertEquals("do not read or overwrite", sentinel.readText())
            } finally {
                check(link.delete())
            }
        }

    @Test
    fun projectDirectorySymlinkCannotReadOrOverwriteOutsideLibrary() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val project = photo()
            val outside = File(fixture.directory, "outside-project").apply { mkdirs() }
            val sentinel =
                File(outside, "project.json").apply { writeText(ProjectCodec.encode(project)) }
            val original = sentinel.readText()
            val link = document(fixture, project.id).parentFile!!
            Os.symlink(outside.path, link.path)
            try {
                expectEditorFailure<IllegalArgumentException> { store.load(project.id) }
                expectEditorFailure<IllegalArgumentException> {
                    store.save(project.copy(title = "Changed"))
                }
                expectEditorFailure<IllegalArgumentException> {
                    store.assetFile(project, project.assets.single())
                }
                assertEquals(original, sentinel.readText())
                assertTrue(store.scan().projects.isEmpty())
                assertEquals(project.id, store.scan().issues.single().id)
            } finally {
                check(link.delete())
            }
        }

    @Test
    fun siblingProjectAliasCannotOverwriteAnotherIdentity() =
        EditorTestFixture().use { fixture ->
            val store = ProjectStore(fixture.application)
            val original = photo()
            val alias = original.copy(id = UUID.randomUUID().toString(), title = "Alias")
            store.save(original)
            val link = document(fixture, alias.id).parentFile!!
            Os.symlink(document(fixture, original.id).parentFile!!.path, link.path)
            try {
                expectEditorFailure<IllegalArgumentException> { store.load(alias.id) }
                expectEditorFailure<IllegalArgumentException> { store.save(alias) }
                expectEditorFailure<IllegalArgumentException> {
                    store.assetFile(alias, alias.assets.single())
                }
                assertEquals(original, store.load(original.id))
                assertEquals(listOf(original), store.scan().projects)
                assertEquals(alias.id, store.scan().issues.single().id)
            } finally {
                check(link.delete())
            }
        }

    private fun photo() =
        EditorProject(
            id = UUID.randomUUID().toString(),
            title = "Boundary fixture",
            kind = ProjectKind.PHOTO,
            assets = listOf(ProjectAsset("source", AssetKind.PHOTO, "assets/original", "Fixture")),
        )

    private fun document(fixture: EditorTestFixture, id: String) =
        File(fixture.application.filesDir, "projects/$id/project.json")
}
