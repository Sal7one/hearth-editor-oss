package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopFilmLookTest {
    private val second = 254_016_000_000L
    private val capabilities = setOf("effects.apply", "effects.setParam", "effects.remove", "timeline.razor")
    private val clip = CraftTimelineClip(11, "Beach", second, 5 * second, 1.0, false,
        setOf("motion", "opacity", "time_remap", "lumetri"), 12)
    private val timeline = CraftTimeline(7uL, 2 * second, second / 30, listOf(clip))

    private fun card(
        look: String,
        intensity: JsonPrimitive? = null,
        photo: Boolean = false,
        additional: JsonObject = buildJsonObject {},
    ): WorkshopCard.Timeline? {
        val args = buildJsonObject {
            put("template", "timeline_recipe")
            putJsonObject("data") {
                put("title", "Beach look")
                put("look", look)
                put("from_seconds", 2.0)
                put("to_seconds", 4.0)
                if (intensity != null) put("intensity", intensity)
                additional.forEach { (key, value) -> put(key, value) }
            }
        }
        return reply(args, photo) as? WorkshopCard.Timeline
    }

    private fun reply(args: JsonObject, photo: Boolean): WorkshopCard? {
        val message = buildJsonObject {
            putJsonArray("tool_calls") {
                addJsonObject {
                    putJsonObject("function") {
                        put("name", WorkshopCards.TOOL)
                        put("arguments", args.toString())
                    }
                }
            }
        }
        return WorkshopCards.readReply(message, photo)?.cards?.singleOrNull()
    }

    @Test fun reusableLookRequestsNeedAnExplicitPresetAndAWholeIntensity() {
        fun read(option: String?, strength: Double) = reply(buildJsonObject {
            put("template", "edit_workflow")
            putJsonObject("data") {
                put("title", "Saved film")
                putJsonArray("steps") { addJsonObject {
                    put("tool", "film_look")
                    if (option != null) put("option", option)
                    put("amount", strength)
                } }
            }
        }, false)
        assertNull(read(null, 100.0))
        assertNull(read("unsupported", 100.0))
        for (value in listOf(0.0, 201.0, 80.5)) assertNull(read("night", value))
        val valid = assertIs<WorkshopCard.Workflow>(read("night", 122.0))
        assertEquals(122.0, valid.recipe?.steps?.single()?.amount)
        assertEquals("night", valid.recipe?.steps?.single()?.option)
    }

    @Test fun videoToolDeclaresAllNativeLooksAndPreservesSavedCards() {
        val schema = WorkshopSystemPrompt.tool(false).toString()
        val prompt = WorkshopSystemPrompt.text(false, buildJsonObject {}, true)
        assertTrue("timeline_recipe" in schema && "timeline_recipe" in prompt)
        assertFalse("timeline_recipe" in WorkshopSystemPrompt.tool(true).toString())
        assertEquals(CraftFilmLook.entries.toSet(), WorkshopLook.entries.mapNotNull { it.film }.toSet())
        for (item in WorkshopLook.entries) {
            assertTrue(item.wireId in schema)
            assertTrue(item.wireId in prompt)
            val rendered = assertNotNull(card(item.wireId))
            assertEquals(item, rendered.look)
            assertEquals(100, rendered.intensity)
            val raw = Json.encodeToString(WorkshopCard.serializer(), rendered)
            assertEquals(rendered, Json.decodeFromString(WorkshopCard.serializer(), raw))
        }
    }

    @Test fun filmCardsExpandIntoOneReviewableIntervalWithTheChosenStrength() {
        val toolbox = assertNotNull(CraftVideoTools.toolbox(capabilities, timeline))
        for (film in CraftFilmLook.entries) {
            val offered = assertNotNull(card(film.wireId, JsonPrimitive(65)))
            val step = WorkshopNativeRecipes.timeline(toolbox, timeline,
                WorkshopAction.Timeline(offered.look, offered.from, offered.to, offered.intensity))
            val range = assertNotNull(CraftVideoTools.reviewRange(step, timeline))
            assertEquals(2 * second, range.fromTicks)
            assertEquals(4 * second, range.toExclusiveTicks)
            val commands = CraftVideoTools.commands(listOf(step), timeline)
            val set = commands.filter { it.commandId == "effects.setParam" }
            assertEquals(listOf("look", "look_intensity"), set.map { it.parameters.getValue("param").jsonPrimitive.content })
            assertEquals(listOf(film.nativeId, 65), set.map { it.parameters.getValue("value").jsonPrimitive.int })
            assertTrue(set.all { it.parameters["effect"] == JsonPrimitive(4) })
            assertEquals(2, commands.count { it.commandId == "timeline.razor" })
        }
    }

    @Test fun malformedAndUnreviewableLooksAreRefused() {
        assertNull(card("film_look"))
        assertNull(card("warm_film", photo = true))
        for (bad in listOf(JsonPrimitive(0), JsonPrimitive(201), JsonPrimitive("50"), JsonPrimitive(99.5)))
            assertNull(card("warm_film", bad))
        assertNull(card("invert", JsonPrimitive(65)))
        assertNull(card("night", additional = buildJsonObject { put("command", "file.save") }))
        val action = WorkshopAction.Timeline(WorkshopLook.NIGHT, 2.0, 4.0, 150)
        val tools = assertNotNull(CraftVideoTools.toolbox(capabilities, timeline))
        assertFails { WorkshopNativeRecipes.timeline(tools, timeline, action.copy(from = 0.0)) }
        assertFails { WorkshopNativeRecipes.timeline(tools, timeline, action.copy(to = 7.0)) }
        assertFails { WorkshopNativeRecipes.timeline(tools, timeline, action.copy(intensity = 0)) }
        for (required in listOf("effects.setParam", "effects.remove", "timeline.razor")) {
            val limited = assertNotNull(CraftVideoTools.toolbox(capabilities - required, timeline))
            assertFails { WorkshopNativeRecipes.timeline(limited, timeline, action) }
        }
    }
}
