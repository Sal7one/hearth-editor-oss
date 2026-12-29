package com.sal7one.heartheditor

import dev.hearth.core.automation.CraftBackend
import dev.hearth.craft.CraftCommand
import org.junit.Assert.*
import org.junit.Test

class CraftPhotoAssistantContextTest {
    private val inspection =
        """{
      "width":601,"height":401,"revision":4,"mode":"Rgb","activeLayer":7,
      "selectedLayers":[7],"hasSelection":false,"quickMask":false,"layerMaskView":null,
      "channels":{"target":{"kind":"composite"},"compositeVisible":true},
      "layers":[{"id":7,"kind":"Pixel","selected":true,"visible":true,"hasMask":false,
                 "hasVectorMask":false,"clipped":false,"blend":"Normal"}]
    }"""

    private fun command(id: String, enabled: Boolean = true) =
        CraftCommand(
            id,
            id,
            listOf("Image"),
            "{}",
            enabled,
            if (enabled) null else "Unavailable",
            true,
            true,
        )

    private fun capture(
        raw: String = inspection,
        commands: List<CraftCommand> = listOf(command("image.crop")),
        session: String = "session-1",
        project: String = "project-1",
        engine: String = "native-build-1",
    ) = CraftPhotoAssistantContextAdapter.capture(engine, project, session, raw, commands, raw)

    private fun ready(result: CraftPhotoContextCapture): CraftPhotoAssistantContext =
        (result as CraftPhotoContextCapture.Ready).context

    @Test
    fun derivesNativeTokenAndCopiesCapabilityStatus() {
        val ctx =
            ready(
                capture(
                    commands =
                        listOf(
                            command("image.crop"),
                            command("image.adjustments.desaturate", false),
                        )
                )
            )
        assertEquals(CraftBackend.PHOTO, ctx.catalog.backend)
        assertEquals("4", ctx.catalog.revision)
        assertEquals("photocraft:v1:601:401:7", ctx.catalog.contextToken)
        assertEquals(64, ctx.inspectionDigest.length)
        assertFalse(ctx.catalog.capabilities.single { it.id.endsWith("desaturate") }.enabled)
        assertEquals(
            "Unavailable",
            ctx.catalog.capabilities.single { it.id.endsWith("desaturate") }.disabledReason,
        )
    }

    @Test
    fun rejectsUnsafeAndInconsistentNativeReadingsAndDuplicateCommands() {
        val emptyLayers =
            """{
          "width":601,"height":401,"revision":4,"mode":"Rgb","activeLayer":7,
          "selectedLayers":[7],"hasSelection":false,"quickMask":false,"layerMaskView":null,
          "channels":{"target":{"kind":"composite"},"compositeVisible":true},
          "layers":[]
        }"""
        for (unsafe in listOf(
            inspection.replace("\"quickMask\":false", "\"quickMask\":true"),
            inspection.replace("\"compositeVisible\":true", "\"compositeVisible\":false"),
            inspection.replace("\"mode\":\"Rgb\"", "\"mode\":\"Grayscale\""),
            inspection.replace("\"activeLayer\":7", "\"activeLayer\":99"),
            emptyLayers,
        )) {
            assertNotEquals(inspection, unsafe)
            assertTrue(capture(raw = unsafe) is CraftPhotoContextCapture.Blocked)
        }
        assertTrue(
            capture(commands = listOf(command("image.crop"), command("image.crop")))
                is CraftPhotoContextCapture.Blocked
        )
        assertTrue(
            CraftPhotoAssistantContextAdapter.capture(
                "b",
                "p",
                "s",
                inspection,
                listOf(command("image.crop")),
                "$inspection ",
            ) is CraftPhotoContextCapture.Blocked
        )
        assertTrue(capture(session = "") is CraftPhotoContextCapture.Blocked)
    }

    @Test
    fun staleSessionInspectionAndCapabilitiesAllRequireNewReview() {
        val before = ready(capture())
        CraftPhotoAssistantContextAdapter.requireCurrent(before, ready(capture()))
        val stale =
            listOf(
                ready(capture(session = "session-2")),
                ready(capture(project = "project-2")),
                ready(capture(engine = "native-build-2")),
                ready(capture(raw = inspection.replace("\"revision\":4", "\"revision\":5"))),
                ready(capture(raw = inspection.replace("\"width\":601", "\"width\":602"))),
                ready(capture(raw = inspection.replace("\"hasSelection\":false", "\"hasSelection\":true"))),
                ready(
                    capture(
                        raw =
                            inspection.replace(
                                "\"blend\":\"Normal\"",
                                "\"blend\":\"Normal\",\"opacity\":0.5",
                            )
                    )
                ),
                ready(capture(commands = listOf(command("image.crop", false)))),
            )
        stale.forEach { changed ->
            try {
                CraftPhotoAssistantContextAdapter.requireCurrent(before, changed)
                fail("Expected changed native context to be rejected")
            } catch (_: IllegalArgumentException) {}
        }
    }
}
