package com.sal7one.heartheditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerGenClientTest {
    @Test
    fun parsesComfyAndMlxHealthResponses() {
        val cudaRaw =
            """{"device":"NVIDIA GeForce RTX 4090","memory_profile":"auto","gpu_bytes":1024,"rss_bytes":2048,"speeds":["exact","fast"]}"""
        val cuda = parseLayerGenHealthJson(cudaRaw, 18L)
        assertEquals("NVIDIA GeForce RTX 4090", cuda.device)
        assertEquals("auto", cuda.memoryProfile)
        assertTrue(cuda.supportsFast)
        assertEquals(listOf("exact", "fast"), cuda.speeds)

        val mlxRaw =
            """{"device":"Apple Metal (MLX)","memory_profile":"auto","gpu_bytes":null,"rss_bytes":4096,"speeds":["exact"]}"""
        val mlx = parseLayerGenHealthJson(mlxRaw, 42L)
        assertEquals("Apple Metal (MLX)", mlx.device)
        assertFalse(mlx.supportsFast)
        assertEquals(listOf("exact"), mlx.speeds)
    }

    @Test
    fun parsesQueuedDoneAndErrorJobResponses() {
        val doneRaw =
            """
            {
              "id": "550e8400-e29b-41d4-a716-446655440000",
              "layers": 3,
              "width": 576,
              "height": 416,
              "seed": 42,
              "speed": "fast",
              "names": ["Layer 01", "Layer 02", "Layer 03"],
              "state": "done",
              "images": [
                {"name": "Layer 01", "url": "/view?filename=layer_01.png&subfolder=ming/550e&type=output"},
                {"name": "Layer 02", "url": "/view?filename=layer_02.png&subfolder=ming/550e&type=output"},
                {"name": "Layer 03", "url": "/view?filename=layer_03.png&subfolder=ming/550e&type=output"}
              ],
              "zip": "/studio/jobs/550e8400-e29b-41d4-a716-446655440000/layers.zip"
            }
            """.trimIndent()
        val done = parseLayerGenJobJson(doneRaw)
        assertEquals("done", done.state)
        assertEquals(576, done.width)
        assertEquals(416, done.height)
        assertEquals(3, done.images.size)
        assertEquals("Layer 01", done.images.first().name)
        assertTrue(done.images.first().url.startsWith("/view?"))

        val errRaw = """{"id":"abc","layers":6,"width":512,"height":512,"state":"error","error":"CUDA out of memory"}"""
        val err = parseLayerGenJobJson(errRaw)
        assertEquals("error", err.state)
        assertEquals("CUDA out of memory", err.error)
    }

    @Test
    fun resolvesRelativeUrlsAndDerivesLabelsAndPlacementScale() {
        assertEquals(
            "http://192.168.1.50:8188/view?filename=layer_01.png&type=output",
            resolveLayerGenUrl("http://192.168.1.50:8188/", "/view?filename=layer_01.png&type=output"),
        )
        assertEquals(
            "https://layergen.example.com/studio/health",
            resolveLayerGenUrl("https://layergen.example.com", "/studio/health"),
        )

        val assets = listOf(
            LayerGenLayerAsset("Layer 01", "/view?1"),
            LayerGenLayerAsset("Layer 02", "/view?2"),
            LayerGenLayerAsset("Layer 03", "/view?3"),
        )
        assertEquals(
            listOf("Layer 01", "Layer 02", "Layer 03 (BG)"),
            deriveLayerGenLabels(emptyList(), assets),
        )
        assertEquals(
            listOf("Tree logo", "Ashjar text", "Dark wall"),
            deriveLayerGenLabels(listOf("Tree logo", "Ashjar text", "Dark wall"), assets),
        )

        // 1200x896 canvas with 576x416 bucket scales up cleanly to cover canvas
        val scale = computeLayerGenPlaceScalePercent(1200, 896, 576, 416)
        assertTrue("Expected scale ~215%, got $scale", scale in 215.0..216.0)
    }
}
