package dev.hearth.core.automation

import kotlinx.serialization.json.*
import kotlin.test.*

class BragStoryTest {
    private val story = BragStory(listOf("Too many taps?", "Hearth", "Trim a clip", "Place a title", "Try it"), "app-store")

    private fun reply(data: JsonObject, photo: Boolean = false): WorkshopReply? {
        val args = buildJsonObject {
            put("template", "launch_story")
            put("data", data)
            put("fallback", "Review the script.")
        }
        return WorkshopCards.readReply(buildJsonObject {
            putJsonArray("tool_calls") { addJsonObject {
                putJsonObject("function") { put("name", WorkshopCards.TOOL); put("arguments", args.toString()) }
            } }
        }, photo)
    }

    private val data = buildJsonObject {
        put("title", "Launch Hearth")
        put("style", story.style)
        putJsonArray("beats") { story.beats.forEach { add(it) } }
    }

    @Test fun explicitLaunchCommandPreservesScriptOrder() {
        val local = BragStory.fromCommand("/brag " + story.beats.joinToString(" | "))
        assertEquals(story.copy(style = "polished"), local)
        assertNull(BragStory.fromCommand("/brag one||three|four|five"))
        assertNull(BragStory.fromCommand("one|two|three|four|five"))
    }

    @Test fun cloudCanSupplyOnlyACheckedVideoBrief() {
        val card = WorkshopCard.Launch("Launch Hearth", story)
        assertEquals(card, reply(data)!!.cards.single())
        assertTrue(reply(data, photo = true)!!.cards.isEmpty())
        assertTrue(reply(JsonObject(data + ("command" to JsonPrimitive("file.save"))))!!.cards.isEmpty())
        assertTrue(reply(JsonObject(data + ("beats" to JsonArray(listOf(JsonPrimitive(42))))))!!.cards.isEmpty())
        assertTrue("launch_story" in WorkshopSystemPrompt.tool(false).toString())
        assertFalse("launch_story" in WorkshopSystemPrompt.tool(true).toString())
        val raw = Json.encodeToString(WorkshopCard.serializer(), card)
        assertEquals(card, Json.decodeFromString(WorkshopCard.serializer(), raw))
    }

    @Test fun theModelCanOnlyChooseAStyleOrAbstain() {
        val request = story.request("project", 42uL, "request-id")
        assertEquals(BragStory.styles + "keep_current", request.candidates.map { it.id })
        assertFalse("hearth.video" in DecisionProtocol.encode(request))
        assertEquals("42", request.baseRevision)
        val edit = story.edit(9007199254740993uL)
        assertEquals("9007199254740993", edit.parameters["sequence"].toString())
        assertEquals(setOf("sequence","style","beats"), edit.parameters.keys)
        assertEquals("hearth.video.brag", edit.commandId)
    }

    @Test fun unknownStylesAndMalformedScenesCannotBecomeEdits() {
        assertFailsWith<IllegalArgumentException> { story.copy(style = "effects.apply").edit(4uL) }
        assertFalse(story.copy(beats = story.beats.drop(1)).valid())
        for (bad in listOf("", " x", "text\nmore", "x".repeat(49), "x|y")) {
            assertFalse(story.copy(beats = story.beats.dropLast(1) + bad).valid())
        }
        assertTrue(story.copy(beats = listOf("جرّب", "Hearth", "剪辑", "编辑", "ابدأ")).valid())
    }
}
