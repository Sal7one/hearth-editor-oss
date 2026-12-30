package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopToolsetTest {
    @Test fun fullEngineDiscoveryIsReadOnlyPagedAndPrivate() {
        val catalog = buildJsonObject {
            repeat(25) { put("filter.blur.gaussianBlur$it", 2) }
            put("filter.blur.gaussianBlur", 3)
            put("/user/file.blur", 3)
            put("bad.blur", "filename")
        }
        val tools = WorkshopToolset(true, buildJsonObject { putJsonObject("_tools") { put("catalog", catalog) } })
        val answer = tools.execute("find_editor_tools", buildJsonObject { put("query", "gaussian blur") })
        assertNull(answer.card)
        assertEquals(JsonPrimitive(26), answer.output["total"])
        assertEquals(JsonPrimitive(24), answer.output["next_offset"])
        assertEquals(JsonPrimitive(true), answer.output.getValue("results").jsonArray.first().jsonObject["enabled"])
        val page = tools.execute("find_editor_tools", buildJsonObject { put("query", "blur"); put("offset", 24) })
        assertEquals(2, page.output.getValue("results").jsonArray.size)
        assertFalse("catalog" in tools.execute("inspect_project", buildJsonObject {}).output)
        assertTrue("error" in tools.execute("find_editor_tools", buildJsonObject { put("query", "blur"); put("apply", true) }).output)
        assertNull(tools.execute("preview_native", buildJsonObject { put("id", "filter.blur.gaussianBlur") }).card)
    }

    private val frame = 8_467_200_000L
    private val duration = 90 * frame
    private val target = "device-only-target"
    private val commands = setOf(
        "effects.apply", "effects.setParam", "effects.remove", "timeline.razor", "clip.speedDuration",
        "graphics.newText", "clip.audioGain", "sequence.applyAudioTransition", "sequence.applyVideoTransition",
    )

    private fun photoMenu(): WorkshopNativeMenu {
        val commands = listOf(
            "image.adjustments.colorLookup", "image.adjustments.desaturate",
            "image.adjustments.brightnessContrast", "filter.gallery.watercolor", "filter.gallery.posterEdges",
            "shape.create", "image.crop",
        )
        val catalog = CraftCatalog(CraftBackend.PHOTO, "build", "project", "session", "4", "token",
            commands.map { CraftCapability(it, it.substringAfterLast('.'), emptyList(), "{}", true, null, true, true) })
        val toolbox = CraftPhotoTools.build(catalog, CraftPhotoAgentContext(600, 400, "7", "4", "token"))
        return WorkshopNativeMenu.photo(target, toolbox)
    }

    private fun timeline(audio: Boolean = false): CraftTimeline {
        val first = CraftTimelineClip(1, "private-name", 0, duration, 1.0, false, emptySet(), null)
        val last = CraftTimelineClip(2, "private-file.mp4", duration, duration, 1.0, false,
            setOf("motion", "time_remap"), null, speedSource = CraftSpeedSource(null, Long.MAX_VALUE / 4 - duration, 0, true))
        return CraftTimeline(1u, 0, frame, listOf(first, last),
            selectedClipId = if (audio) null else last.id,
            motion = if (audio) null else CraftMotionTarget(2, duration, 2 * duration, frame, 100.0, 320.0, 180.0, 640, 360),
            audio = if (audio) CraftAudioTarget(9, true, "A2", duration, 2 * duration, 0.0, duration, duration) else null)
    }

    private fun videoMenu(view: CraftTimeline): WorkshopNativeMenu {
        val effects = """[{"kind":"Video","id":"rgb_split"},{"kind":"Video","id":"light_leaks"}]"""
        return WorkshopNativeMenu.video(target, assertNotNull(CraftVideoTools.toolbox(commands, view, effects)), view)
    }

    private fun context(menu: WorkshopNativeMenu) = buildJsonObject {
        put("_tools", menu.snapshot())
        put("selectedDurationSeconds", 3.0)
        put("file", "private-file.mp4")
        put("session", "private-session")
    }

    private fun WorkshopToolset.request(name: String, args: String = "{}") =
        execute(name, Json.parseToJsonElement(args).jsonObject)

    private fun WorkshopToolset.reject(name: String, args: String) {
        val result = request(name, args)
        assertNull(result.card)
        assertTrue("error" in result.output, args)
    }

    private fun WorkshopToolset.native(vararg rows: String): WorkshopCard.Native {
        val result = request("preview_native", """{"title":"Preview","choices":[${rows.joinToString()}]}""")
        assertEquals(buildJsonObject { put("review_required", true) }, result.output)
        return assertIs<WorkshopCard.Native>(result.card)
    }

    @Test fun liveLutAndGalleryOptionsResolveToTheAdvertisedNativeEdits() {
        val menu = photoMenu()
        val tools = WorkshopToolset(true, context(menu))
        val matches = tools.request("list_presets", """{"group":"COLOR","query":"teal"}""").output
        assertEquals(1, matches.getValue("total").jsonPrimitive.int)
        assertEquals(JsonPrimitive("color_lookup.tealOrange"), matches.getValue("choices").jsonArray.single().jsonObject["id"])
        val card = tools.native("""{"id":"color_lookup.tealOrange"}""", """{"id":"style.watercolor"}""")
        val edits = menu.steps(card).flatMap { it.edits }
        assertEquals(listOf("image.adjustments.colorLookup", "filter.gallery.watercolor"), edits.map { it.commandId })
        assertEquals(JsonPrimitive("tealOrange"), edits.first().parameters["lut"])
        assertFails { menu.steps(card.copy(target = "changed")) }
        assertFails { menu.steps(card.copy(choices = listOf(card.choices.first().copy(label = "Unrelated")))) }
        assertFalse(WorkshopCards.accepts(card, false))
        assertEquals(card, Json.decodeFromString(WorkshopCard.serializer(), Json.encodeToString(WorkshopCard.serializer(), card)))
    }

    @Test fun nativeVideoCardsResolveOnTheSelectedPictureAndItsIncomingCut() {
        val view = timeline()
        val menu = videoMenu(view)
        val tools = WorkshopToolset(false, context(menu))
        fun edits(id: String) = CraftVideoTools.commands(menu.steps(tools.native("""{"id":"$id"}""")), view)
        val motion = edits("camera_move.slow_push")
        assertEquals(listOf(100.0, 108.0), motion.map { it.parameters.getValue("value").jsonPrimitive.double })
        assertTrue(motion.all { it.parameters["clip"] == JsonPrimitive(2) })
        val transition = edits("transition.dip_to_white").single()
        assertEquals(JsonPrimitive(2), transition.parameters["clip"])
        assertEquals(JsonPrimitive("in"), transition.parameters["edge"])
        val ramp = edits("speed_ramp.accelerate")
        assertEquals(4, ramp.count { it.commandId == "timeline.razor" })
        assertEquals(5, ramp.count { it.commandId == "clip.speedDuration" })
        val effect = edits("creative_effect.rgb_split").first()
        assertEquals(JsonPrimitive("rgb_split"), effect.parameters["effect"])
        val title = tools.native("""{"id":"styled_title.label","text":"مرحبا"}""")
        val create = menu.steps(title).single().edits.single().parameters.getValue("create").jsonObject
        assertEquals(JsonPrimitive(duration), create["time"])
        assertEquals(JsonPrimitive("مرحبا"), create["text"])
    }

    @Test fun audioOnlySelectionCanMixTheSelectedSoundWithoutAffectingThePicture() {
        val view = timeline(audio = true)
        val menu = videoMenu(view)
        val tools = WorkshopToolset(false, context(menu))
        val options = tools.request("list_edits").output
        assertTrue(options.getValue("recipes").jsonArray.isEmpty())
        assertEquals(setOf("audio"), options.getValue("groups").jsonObject.keys)
        val mix = tools.native("""{"id":"audio_mix.bed"}""", """{"id":"audio_fade.gentle_out"}""")
        val edits = CraftVideoTools.commands(menu.steps(mix), view)
        assertEquals(listOf("clip.audioGain", "sequence.applyAudioTransition"), edits.map { it.commandId })
        assertEquals(JsonPrimitive(9), edits.first().parameters.getValue("clips").jsonArray.single())
        assertEquals(JsonPrimitive(-14), edits.first().parameters["db"])
        assertEquals(JsonPrimitive(9), edits.last().parameters["clip"])
        tools.reject("preview_native", """{"title":"Zoom","choices":[{"id":"camera_move.slow_push"}]}""")
        tools.reject("preview_recipe", """{"title":"Look","steps":[{"tool":"black_white"}]}""")
    }

    @Test fun callsExposeNeitherCommandParametersNorProjectIdentity() {
        val snapshot = context(videoMenu(timeline()))
        val tools = WorkshopToolset(false, snapshot)
        val texts = listOf(
            WorkshopSystemPrompt.text(false, snapshot, true), WorkshopSystemPrompt.text(false, snapshot, false),
            tools.descriptors.toString(), tools.request("inspect_project").output.toString(),
            tools.request("list_edits").output.toString(), tools.request("list_presets").output.toString(),
        )
        for (text in texts) {
            for (secret in commands + setOf(target, "private-file", "private-session", "private-name", "_tools"))
                assertFalse(secret in text, secret)
        }
        assertEquals(setOf("selectedDurationSeconds"), tools.request("inspect_project").output.keys)
        assertNull(tools.request("list_presets").card)
        tools.reject("inspect_project", """{"path":"/"}""")
        tools.reject("file.save", "{}")
    }

    @Test fun portableRecipeValidationUsesLiveToolsAndClipBounds() {
        val tools = WorkshopToolset(false, context(videoMenu(timeline())))
        val valid = """{"title":"Sunset","steps":[{"tool":"film_look","option":"golden_hour","amount":82,"to_seconds":3}]}"""
        val check = tools.request("check_recipe", valid)
        assertNull(check.card)
        assertEquals(JsonPrimitive(true), check.output["valid"])
        val card = assertIs<WorkshopCard.Workflow>(tools.request("preview_recipe", valid).card)
        val step = assertNotNull(card.recipe).steps.single()
        assertEquals("golden_hour", step.option)
        assertEquals(duration, step.range?.to)
        for (bad in listOf(valid.replace(":3}", ":3.2}"), valid.replace("golden_hour", "invalid"),
                valid.replace(":82", ":0"), valid.replace(":82", ":82.5"), valid.replace(":82", ":201"))) {
            tools.reject("check_recipe", bad)
            tools.reject("preview_recipe", bad)
        }
        val photo = WorkshopToolset(true, context(photoMenu()))
        photo.reject("preview_recipe", """{"title":"Adjust","steps":[{"tool":"brightness","amount":1000}]}""")
        photo.reject("preview_recipe", """{"title":"Sharpen","steps":[{"tool":"sharpen","amount":50}]}""")
        photo.reject("preview_template", """{"title":"Trace","id":"vectorize-logo"}""")
        val starter = photo.request("preview_template", """{"title":"Square","id":"square-crop"}""")
        assertIs<WorkshopCard.Workflow>(starter.card)
    }

    @Test fun invalidOrAmbiguousPresetCallsNeverOfferPartialEdits() {
        val tools = WorkshopToolset(false, context(videoMenu(timeline())))
        for (choices in listOf(
            """{"id":"styled_title.label"}""",
            """{"id":"styled_title.label","text":"line\nbreak"}""",
            """{"id":"camera_move.slow_push","text":"extra"}""",
            """{"id":"camera_move.slow_push","command":"file.save"}""",
            """{"id":"camera_move.slow_push"},{"id":"missing"}""",
            """{"id":"camera_move.slow_push"},{"id":"camera_move.reveal"}""",
            """{"id":"camera_move.slow_push"},{"id":"speed_ramp.accelerate"}""",
        )) tools.reject("preview_native", """{"title":"Preview","choices":[$choices]}""")
        tools.reject("list_presets", """{"offset":-1}""")
        tools.reject("list_presets", """{"offset":"1"}""")
    }
}
