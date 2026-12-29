package com.sal7one.heartheditor

import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftSvgTraceStoreTest {
    @Test
    fun draftCheckpointPersistsAndClearsCleanly() {
        val dir = Files.createTempDirectory("hearth-svg-trace-draft").toFile()
        try {
            val png = byteArrayOf(137.toByte(), 80, 78, 71, 1, 2, 3, 4)
            val meta = CraftSvgTraceCheckpointMeta(
                layerName = "Vector Poster",
                modeId = "poster",
                scopeId = "canvas",
                budgetId = "detailed",
                temperature = 0.65f,
                stripBackground = false,
                simplifyPaths = true,
                geometryJson = """{"doc_w":1024,"doc_h":1024}""",
                streamedTokens = 3200,
                elementCount = 24,
                byteCount = 8192,
                complete = false,
                stopReason = "user_paused",
                canContinue = true,
                contextUsed = 3480,
                contextMax = 16384,
            )
            CraftSvgTraceStore.saveDraft(
                projectDir = dir,
                meta = meta,
                rawSvg = "<svg viewBox=\"0 0 2048 2048\"><path d=\"M0 0 L10 10\"/>",
                processedSvg = "<svg viewBox=\"0 0 1024 1024\"><path d=\"M0 0 L5 5\"/></svg>",
                inputPngBytes = png,
            )
            val loaded = CraftSvgTraceStore.loadDraft(dir)
            assertNotNull(loaded)
            assertEquals(3200, loaded!!.meta.streamedTokens)
            assertEquals("user_paused", loaded.meta.stopReason)
            assertTrue(loaded.meta.canContinue)
            assertArrayEquals(png, loaded.inputPngBytes)
            assertTrue(loaded.rawSvg.startsWith("<svg"))

            CraftSvgTraceStore.clearDraft(dir)
            assertNull(CraftSvgTraceStore.loadDraft(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun layerCheckpointSurvivesReloadAndInPlaceUpdates() {
        val dir = Files.createTempDirectory("hearth-svg-trace-layer").toFile()
        try {
            val png = byteArrayOf(137.toByte(), 80, 78, 71, 9, 8, 7, 6)
            val initialMeta = CraftSvgTraceCheckpointMeta(
                layerId = "42",
                layerName = "Vector Poster",
                modeId = "poster",
                streamedTokens = 5600,
                elementCount = 30,
                complete = false,
                stopReason = "token_limit",
                canContinue = true,
                contextUsed = 5900,
                contextMax = 16384,
            )
            CraftSvgTraceStore.saveLayerCheckpoint(
                projectDir = dir,
                layerId = "42",
                meta = initialMeta,
                rawSvg = "<svg><path d=\"M1 1\"/>",
                processedSvg = "<svg><path d=\"M1 1\"/></svg>",
                inputPngBytes = png,
            )

            // Update checkpoint in place without re-passing PNG -> existing input.png stays preserved!
            CraftSvgTraceStore.saveLayerCheckpoint(
                projectDir = dir,
                layerId = "42",
                meta = initialMeta.copy(
                    streamedTokens = 11200,
                    elementCount = 78,
                    complete = true,
                    stopReason = "complete",
                    canContinue = false,
                    contextUsed = 11500,
                ),
                rawSvg = "<svg><path d=\"M1 1\"/><path d=\"M2 2\"/></svg>",
                processedSvg = "<svg><path d=\"M1 1\"/><path d=\"M2 2\"/></svg>",
                inputPngBytes = null,
            )

            val loaded = CraftSvgTraceStore.loadLayerCheckpoint(dir, "42")
            assertNotNull(loaded)
            assertEquals("42", loaded!!.meta.layerId)
            assertEquals(11200, loaded.meta.streamedTokens)
            assertEquals(78, loaded.meta.elementCount)
            assertTrue(loaded.meta.complete)
            assertArrayEquals(png, loaded.inputPngBytes)
            assertEquals(1, CraftSvgTraceStore.listLayerMetas(dir).size)

            CraftSvgTraceStore.deleteLayerCheckpoint(dir, "42")
            assertNull(CraftSvgTraceStore.loadLayerCheckpoint(dir, "42"))
            assertTrue(CraftSvgTraceStore.listLayerMetas(dir).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
