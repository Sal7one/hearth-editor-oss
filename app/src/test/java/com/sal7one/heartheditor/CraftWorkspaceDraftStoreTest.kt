package com.sal7one.heartheditor

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CraftWorkspaceDraftStoreTest {
    @Test
    fun roundTripsSketchPenShapeAndToolParameters() {
        val dir = Files.createTempDirectory("hearth-workspace-draft-test").toFile()
        try {
            val snapshot =
                CraftPersistedWorkspaceDraft(
                    revision = "42",
                    panel = "PAINT",
                    dockItem = "DRAW",
                    selectedTool = "paint.stroke",
                    parameters =
                        mapOf(
                            "paint.stroke" to """{"size":24,"color":"#ff6b35","hardness":0.8}""",
                            "shape.create" to """{"kind":"roundedRect","fill":"#4e8cff"}""",
                        ),
                    drafts =
                        listOf(
                            CraftPersistedDraftEntry(
                                key = "hearth.auto_paint_layer:1",
                                id = "layer.new.layer",
                                paramsJson = "{}",
                            ),
                            CraftPersistedDraftEntry(
                                key = "paint.stroke:1",
                                id = "paint.stroke",
                                paramsJson = """{"points":[[10,20],[50,80]],"color":"#ff6b35"}""",
                            ),
                            CraftPersistedDraftEntry(
                                key = "path.set:2",
                                id = "path.set",
                                paramsJson = """{"name":"work","path":{"subpaths":[]}}""",
                            ),
                        ),
                    updatedAtMs = 1_700_000_000_000L,
                )

            CraftWorkspaceDraftStore.save(dir, snapshot)
            val loaded = CraftWorkspaceDraftStore.load(dir)
            assertNotNull(loaded)
            assertEquals("42", loaded!!.revision)
            assertEquals("PAINT", loaded.panel)
            assertEquals("DRAW", loaded.dockItem)
            assertEquals("paint.stroke", loaded.selectedTool)
            assertEquals(snapshot.parameters, loaded.parameters)
            assertEquals(3, loaded.drafts.size)
            assertEquals("layer.new.layer", loaded.drafts[0].id)
            assertEquals("paint.stroke", loaded.drafts[1].id)
            assertEquals("path.set", loaded.drafts[2].id)

            CraftWorkspaceDraftStore.clear(dir)
            assertNull(CraftWorkspaceDraftStore.load(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptFileReturnsNullCleanly() {
        val dir = Files.createTempDirectory("hearth-workspace-draft-corrupt").toFile()
        try {
            CraftWorkspaceDraftStore.draftFile(dir).writeText("{not valid json", Charsets.UTF_8)
            assertNull(CraftWorkspaceDraftStore.load(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
