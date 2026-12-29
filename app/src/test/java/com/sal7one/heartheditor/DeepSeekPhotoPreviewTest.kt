package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Stub only the provider and rendering. Exercise discovery, card persistence and the Apply gate. */
class DeepSeekPhotoPreviewTest {
    @Test fun discoveredLookSurvivesChatStorageAndAppliesOnlyToTheReviewedPhoto() = runBlocking {
        val inspection = """{
            "width":1280,"height":960,"revision":7,"mode":"Rgb","quickMask":false,"layerMaskView":null,
            "channels":{"compositeVisible":true,"target":{"kind":"composite"}},
            "activeLayer":15,"layers":[{"id":15,"visible":true,"name":"private-layer"}],
            "hasSelection":false
        }"""
        val catalog = CraftCatalog(
            CraftBackend.PHOTO, "build", "private-project", "private-session", "7", "photocraft:v1:1280:960:15",
            listOf(CraftCapability("image.adjustments.colorLookup", "LUT", emptyList(), "", true, null, true, true)),
        )
        val ready = CraftPhotoAgent.toolbox(catalog, inspection, workshopFormats = true) as CraftPhotoAgentToolbox.Ready
        val menu = WorkshopNativeMenu.photo("private-target", ready.toolbox)
        val context = buildJsonObject {
            put("editor", "PHOTO")
            put("_tools", menu.snapshot())
        }
        val model = WorkshopCloudModel.deepSeekDefaults.first()
        val chat = listOf(WorkshopMessage(1, WorkshopAuthor.USER, "Try a teal and orange look", model.provider))
        val calls = mutableListOf<String>()
        val turn = CloudWorkshopTurn(model, true, context) { calls.addAll(it) }
        var round = 0
        val reply = turn.reply(chat) { payload ->
            val wire = payload.toString()
            assertFalse(wire.contains("private-"))
            assertFalse(wire.contains("image.adjustments.colorLookup"))
            when (++round) {
                1 -> request("lookup", "list_presets", buildJsonObject { put("query", "teal") })
                2 -> {
                    val message = payload.getValue("messages").jsonArray.last().jsonObject
                    assertEquals("lookup", message.getValue("tool_call_id").jsonPrimitive.content)
                    val results = Json.parseToJsonElement(message.getValue("content").jsonPrimitive.content)
                    val choice = results.jsonObject.getValue("choices").jsonArray.single().jsonObject
                    assertEquals("Teal & orange", choice.getValue("label").jsonPrimitive.content)
                    request("preview", "preview_native", buildJsonObject {
                        put("title", "Teal and orange")
                        putJsonArray("choices") { addJsonObject { put("id", choice.getValue("id")) } }
                    })
                }
                else -> error("A preview should not require another completion.")
            }
        }
        assertEquals(listOf("list_presets", "preview_native"), calls)
        val saved = WorkshopMessage(2, WorkshopAuthor.DEEPSEEK, reply.text, model.provider, reply.cards)
        val restored = Json.decodeFromString(WorkshopMessage.serializer(),
            Json.encodeToString(WorkshopMessage.serializer(), saved))
        val card = restored.interactiveCards.single() as WorkshopCard.Native
        assertTrue(WorkshopCards.accepts(card, photo = true))
        assertFalse(WorkshopCards.accepts(card, photo = false))
        val step = menu.steps(card).single()
        val candidate = CraftCandidate("photo.workshop.native", card.title, step.edits)
        val plan = CraftPhotoAgent.offerPlan("request", card.title, catalog, ready, candidate, emptyList())
            as CraftPhotoAgentPlan.Ready
        val preview = plan.offer.previewEdits(candidate, catalog, setOf(0))
        assertEquals("image.adjustments.colorLookup", preview.single().commandId)
        assertEquals("tealOrange", preview.single().parameters.getValue("lut").jsonPrimitive.content)
        val receipt = plan.offer.renderedPreview(candidate, catalog, "test-render")
        assertEquals(preview, plan.offer.reviewedEdits(candidate, receipt, catalog, plan.policy))
        assertTrue(runCatching {
            plan.offer.reviewedEdits(candidate, receipt, catalog.copy(revision = "8"), plan.policy)
        }.isFailure)
        assertTrue(runCatching { WorkshopNativeMenu.photo("new-target", ready.toolbox).steps(card) }.isFailure)
    }

    private fun request(id: String, name: String, arguments: JsonObject): String = buildJsonObject {
        putJsonArray("choices") {
            addJsonObject {
                put("finish_reason", "tool_calls")
                putJsonObject("message") {
                    put("role", "assistant")
                    putJsonArray("tool_calls") {
                        addJsonObject {
                            put("id", id)
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", name)
                                put("arguments", arguments.toString())
                            }
                        }
                    }
                }
            }
        }
    }.toString()
}
