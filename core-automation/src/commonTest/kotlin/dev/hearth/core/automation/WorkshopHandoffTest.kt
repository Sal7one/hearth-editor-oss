package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopHandoffTest {
    private val receipt = "private-session-and-revision"
    private fun snapshot(photo: Boolean = false, customize: JsonObjectBuilder.() -> Unit = {}) =
        buildJsonObject {
            putJsonObject("_tools") { put("target", receipt) }
            put("nativeReady", true)
            put("pendingReview", false)
            put("busy", false)
            put("previewBusy", false)
            put("hasDraft", false)
            if (!photo) {
                put("durationSeconds", 9.25)
                put("selectedDurationSeconds", 1)
                put("playing", false)
            }
            customize()
        }

    private fun WorkshopToolRegistry.reject(name: String, params: String) {
        val result = dispatch(name, Json.parseToJsonElement(params).jsonObject)
        assertNull(result.card, params)
        assertTrue("error" in result.output, params)
        assertFalse(receipt in result.output.toString())
    }

    private fun checkCard(result: WorkshopToolRegistry.Result, photo: Boolean): WorkshopCard {
        assertEquals(buildJsonObject { put("review_required", true) }, result.output)
        val card = assertNotNull(result.card)
        assertTrue(WorkshopCards.accepts(card, photo))
        assertFalse(WorkshopCards.accepts(card, !photo))
        val json = Json.encodeToString(WorkshopCard.serializer(), card)
        assertEquals(card, Json.decodeFromString(WorkshopCard.serializer(), json))
        return card
    }

    @Test fun playbackIsAbsoluteAndSubjectToExplicitConfirmation() {
        val registry = WorkshopToolRegistry(false, snapshot())
        for ((seconds, play) in listOf(0.0 to false, 4.25 to true)) {
            val response = registry.dispatch("review_playback", buildJsonObject {
                put("seconds", seconds)
                put("play", play)
            })
            val card = assertIs<WorkshopCard.Playback>(checkCard(response, false))
            assertEquals(receipt, card.target)
            assertEquals(seconds, card.seconds)
            assertEquals(play, card.play)
            assertFalse(WorkshopCards.accepts(card.copy(seconds = Double.NaN), false))
            assertFalse(WorkshopCards.accepts(card.copy(target = ""), false))
        }
        val prompt = WorkshopSystemPrompt.text(false, snapshot(), true)
        assertTrue("review_playback" in prompt && "prepare_export" in prompt)
        assertFalse(receipt in prompt)
        assertFalse(receipt in registry.tools.toString())
        assertFalse(receipt in registry.call("inspect_project", buildJsonObject {}).toString())
    }

    @Test fun separateHandoffReceiptsStayLocalWithoutAnEditableClip() {
        val args = buildJsonObject { put("format", "format_flac") }
        for (menu in listOf(true, false)) {
            val context = snapshot {
                putJsonObject("_tools") {
                    if (menu) put("target", "private-menu")
                    put("handoffTarget", receipt)
                    putJsonArray("recipes") {}
                }
            }
            val registry = WorkshopToolRegistry(false, context)
            val card = assertIs<WorkshopCard.Export>(checkCard(registry.dispatch("prepare_export", args), false))
            assertEquals(receipt, card.target)
            val playback = registry.dispatch("review_playback", buildJsonObject {
                put("seconds", 2)
                put("play", false)
            })
            assertEquals(receipt, assertIs<WorkshopCard.Playback>(checkCard(playback, false)).target)
            assertFalse("private-" in WorkshopSystemPrompt.text(false, context, true))
            assertFalse("private-" in registry.tools.toString())
            assertFalse("private-" in registry.call("inspect_project", buildJsonObject {}).toString())
        }
    }

    @Test fun seekBoundsAndTypesAreEnforcedEvenWhenTheProviderSkipsSchemaValidation() {
        val registry = WorkshopToolRegistry(false, snapshot())
        for (params in listOf(
            """{"seconds":-1,"play":false}""",
            """{"seconds":9.25,"play":true}""",
            """{"seconds":100,"play":false}""",
            """{"seconds":"1","play":true}""",
            """{"seconds":1,"play":"true"}""",
            """{"seconds":null,"play":true}""",
            """{"seconds":2}""",
            """{"seconds":2,"play":true,"target":"override"}""",
        )) registry.reject("review_playback", params)
    }

    @Test fun exportUsesOnlyTheReviewedFormatsForThisEditor() {
        val videoIds = setOf(
            "original", "share", "full_hd", "compact", "master", "gif", "audio",
            "format_h264", "format_hevc", "format_prores", "format_dnxhr", "format_apv", "format_mjpeg",
            "format_mxf-op1a", "format_gif", "format_wav", "format_aiff", "format_aac", "format_flac",
        )
        val photoIds = setOf("png", "jpg", "webp", "tiff", "psd", "psb", "ora", "pdf", "pcraft")
        for (photo in listOf(false, true)) {
            val registry = WorkshopToolRegistry(photo, snapshot(photo))
            val ids = if (photo) photoIds else videoIds
            val function = registry.tools.map { it.jsonObject.getValue("function").jsonObject }
                .single { it["name"] == JsonPrimitive("prepare_export") }
            val properties = function.getValue("parameters").jsonObject.getValue("properties").jsonObject
            val formats = properties.getValue("format").jsonObject.getValue("enum").jsonArray
            assertEquals(ids, formats.map { it.jsonPrimitive.content }.toSet())
            for (format in ids) {
                val result = registry.dispatch("prepare_export", buildJsonObject { put("format", format) })
                val card = assertIs<WorkshopCard.Export>(checkCard(result, photo))
                assertEquals(receipt, card.target)
                assertEquals(format, card.format)
                assertFalse(WorkshopCards.accepts(card.copy(format = "unknown"), photo))
            }
            registry.reject("prepare_export", if (photo) """{"format":"audio"}""" else """{"format":"jpg"}""")
        }
    }

    @Test fun noDestinationsCommandsOrSideEffectsAreAccepted() {
        val registry = WorkshopToolRegistry(false, snapshot())
        for (params in listOf(
            """{"format":"master","destination":"file:///out.mov"}""",
            """{"format":"original","apply":true}""",
            """{"format":"format_aac","command":"file.write"}""",
            """{"format":"share","target":"override"}""",
            """{"format":["full_hd"]}""",
            """{"format":"share "}""",
            """{"format":"format_unknown"}""",
        )) registry.reject("prepare_export", params)
        registry.reject("show_ui", """{"template":"prepare_export","data":{"title":"Fake","format":"share"},"fallback":"No"}""")
        registry.reject("export", """{"format":"share"}""")
        val photo = WorkshopToolRegistry(true, snapshot(true))
        assertFalse("review_playback" in photo.tools.toString())
        photo.reject("review_playback", """{"seconds":0,"play":true}""")
    }

    @Test fun noOffersForMissingReceiptsPendingEditsOrInvalidTimelineState() {
        val contexts = listOf(
            snapshot { putJsonObject("_tools") {} },
            snapshot { putJsonObject("_tools") { put("target", " ") } },
            snapshot { putJsonObject("_tools") { put("target", receipt); put("handoffTarget", "") } },
            snapshot { putJsonObject("_tools") { put("target", receipt); put("handoffTarget", false) } },
            snapshot { put("playing", true) },
            snapshot { put("pendingReview", true) },
            snapshot { put("previewBusy", true) },
            snapshot { put("busy", true) },
            snapshot { put("hasDraft", true) },
            snapshot { put("nativeReady", false) },
            snapshot { put("durationSeconds", 0) },
            snapshot { put("durationSeconds", 86401) },
            snapshot { put("durationSeconds", "3") },
        )
        for (context in contexts) {
            val registry = WorkshopToolRegistry(false, context)
            assertFalse("review_playback" in registry.tools.toString())
            assertFalse("prepare_export" in registry.tools.toString())
            registry.reject("review_playback", """{"seconds":0,"play":true}""")
            registry.reject("prepare_export", """{"format":"original"}""")
        }
        val prompt = WorkshopSystemPrompt.text(false, snapshot { put("hasDraft", true) }, true)
        assertFalse("review_playback" in prompt)
        assertFalse("prepare_export" in prompt)
    }
}
