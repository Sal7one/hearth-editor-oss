package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftRegistryChoicesTest {
    private val privateTarget = "private-selected-document"
    private val layerBlur = "layer.newFilterLayer.blur.gaussianBlur"
    private val blur = capability(layerBlur, "Gaussian Blur Layer…", """{"radius":0.1..1000=1}""")
    private val photo = CraftPhotoAgentContext(500, 700, "23456", "2", "context")

    private fun capability(id: String, name: String, params: String = "{}") =
        CraftCapability(id, name, emptyList(), params, true, null, journal = true, previewable = true)

    private fun photoTools(vararg specs: CraftCapability, context: CraftPhotoAgentContext = photo) =
        CraftPhotoTools.build(CraftCatalog(CraftBackend.PHOTO, "engine", "project", "session",
            "2", "context", specs.toList()), context, workshopFormats = true)

    private fun menu(vararg specs: CraftCapability, context: CraftPhotoAgentContext = photo) =
        WorkshopNativeMenu.photo(privateTarget, photoTools(*specs, context = context))

    private fun WorkshopNativeMenu.tools(isPhoto: Boolean = true) =
        WorkshopToolRegistry(isPhoto, buildJsonObject { put("_tools", snapshot()) })

    private fun WorkshopToolRegistry.search(query: String) =
        call("list_presets", buildJsonObject { put("query", query) }).getValue("choices").jsonArray.map { it.jsonObject }

    private fun WorkshopToolRegistry.preview(id: String, settings: String? = null) =
        dispatch("preview_native", buildJsonObject {
            put("title", "Review changes")
            putJsonArray("choices") {
                addJsonObject {
                    put("id", id)
                    if (settings != null) put("settings", Json.parseToJsonElement(settings))
                }
            }
        })

    private fun JsonObject.id() = getValue("id").jsonPrimitive.content
    private fun WorkshopToolRegistry.Result.card(): WorkshopCard.Native {
        assertEquals(JsonPrimitive(true), output["review_required"])
        return assertIs<WorkshopCard.Native>(card)
    }

    @Test fun searchableBoundedPhotoControlsRoundTripThroughMcpAndLocalReview() {
        val live = menu(blur, capability("layer.newFilterLayer.noise.addNoise", "Add Noise Layer",
            """{"amount":0.1..400=12.5,"distribution":"uniform|gaussian","monochromatic":bool,"seed":u32=0}"""))
        val tools = live.tools()
        val row = tools.search("layer blur radius").single()
        assertFalse(layerBlur in row.toString())
        assertFalse(privateTarget in row.toString())
        val choice = tools.preview(row.id(), """{"radius":10.5}""").card()
        val copy = Json.decodeFromString(WorkshopCard.serializer(), Json.encodeToString(WorkshopCard.serializer(), choice))
        val step = live.steps(assertIs<WorkshopCard.Native>(copy)).single()
        assertEquals(layerBlur, step.edits.single().commandId)
        assertEquals(JsonPrimitive(10.5), step.edits.single().parameters["radius"])
        assertTrue("10.5" in step.label)
        assertTrue("10.5" in choice.choices.single().reviewLabel)
        val noise = tools.search("noise distribution").single()
        val params = """{"amount":12,"distribution":"gaussian","monochromatic":true}"""
        assertEquals(Json.parseToJsonElement(params), live.steps(tools.preview(noise.id(), params).card())
            .single().edits.single().parameters)
        assertNull(tools.preview(noise.id(), """{"distribution":"unknown"}""").card)
        assertNull(tools.preview(noise.id(), """{"monochromatic":"true"}""").card)
        assertNull(tools.preview(noise.id(), """{"seed":3.5}""").card)
        val changed = menu(blur.copy(parameters = """{"radius":0.1..10=1}"""))
        assertFails { changed.steps(choice) }
        assertFails { live.steps(choice.copy(target = "changed")) }
    }

    @Test fun unknownUnsafeOrMalformedCommandsCannotEnterTheMenuOrOverrideTargets() {
        val live = menu(blur, capability("file.save", "Save"), capability("layer.delete", "Delete"),
            capability("prefs.set", "Preferences"), capability("filter.distort.displace", "File displacement"),
            capability("filter.blur.boxBlur", "Box blur", """{"radius":1..10=1}""").copy(enabled = false),
            capability("layer.newFilterLayer.blur.blur", "Soft").copy(previewable = false),
            capability("layer.newAdjustmentLayer.light", "Light").copy(journal = false))
        val tools = live.tools()
        assertEquals(1, tools.search("layer").size)
        val id = tools.search("Gaussian").single().id()
        for (bad in listOf("{}", "null", "[]", """{"radius":"2"}""", """{"radius":0}""",
            """{"radius":true}""", """{"radius":1001}""", """{"radius":null}""", """{"radius":{}}""",
            """{"file":"/tmp/photo"}""", """{"layer":2}""", """{"radius":5,"command":"file.save"}""")) {
            assertNull(tools.preview(id, bad).card, bad)
        }
        assertNull(tools.preview(layerBlur).card)
        assertTrue(tools.search("preferences").isEmpty())
        assertTrue(tools.search("displacement").isEmpty())
        assertTrue(tools.search("box").isEmpty())
    }

    @Test fun filterLayerRetuningPreservesOtherValuesAndDoesNotPublishTheLayerState() {
        val view = photo.copy(activeFilter = Json.parseToJsonElement(
            """{"command":"filter.blur.gaussianBlur","params":{"radius":53,"existing":"private-layer-state"}}"""
        ).jsonObject)
        val live = menu(blur, capability("layer.setFilterLayer", "Edit filter"), context = view)
        val tools = live.tools()
        val row = tools.search("active layer radius").single()
        assertFalse("private-layer-state" in row.toString())
        assertNull(tools.preview(row.id()).card)
        val result = live.steps(tools.preview(row.id(), """{"radius":3}""").card()).single().edits.single()
        assertEquals("layer.setFilterLayer", result.commandId)
        assertEquals(Json.parseToJsonElement("""{"params":{"radius":3,"existing":"private-layer-state"}}"""), result.parameters)
    }

    @Test fun adjustmentPresetsArePresentInOfflineModelsAndExplicitControlsReplacePresetBias() {
        val clarity = capability("layer.newAdjustmentLayer.clarityDehaze", "Clarity and dehaze…",
            """{"clarity":-100..100=0,"dehaze":-100..100=0} + {"path":"work"}""")
        val raw = capability("layer.newAdjustmentLayer.rawDevelop", "Raw Develop…",
            """{"temperature":-100..100=0,"texture":-100..100=0,"dehaze":-100..100=0}""")
        val toolbox = photoTools(clarity, raw)
        val commands = toolbox.tools.flatMap { it.commandIds }
        assertTrue(clarity.id in commands && raw.id in commands)
        val live = WorkshopNativeMenu.photo(privateTarget, toolbox)
        val tools = live.tools()
        val item = tools.search("clarity").single()
        val edits = live.steps(tools.preview(item.id(), """{"dehaze":40}""").card()).single().edits
        assertEquals(Json.parseToJsonElement("""{"dehaze":40}"""), edits.single().parameters)
        assertNull(tools.preview(item.id(), """{"path":"work"}""").card)
        assertTrue(tools.search("texture").isEmpty())
    }

    private val effects = """[
        {"id":"new_glow","kind":"Video","name":"New Glow","paramInfo":[
            {"id":"intensity","type":"float","min":0,"max":100},{"id":"filename","type":"text"},
            {"id":"center","type":"point"},{"id":"enabled","type":"bool"},{"id":"mode","type":"choice","options":["Screen","Overlay"]}]},
        {"id":"denoise","kind":"Audio","name":"Denoise","paramInfo":[{"id":"amount","type":"float","min":0,"max":100}]}
    ]"""
    private val available = setOf("effects.apply", "effects.setParam", "clip.setTimeInterpolation", "edit.label",
        "masks.add", "masks.set", "masks.track", "clip.sceneEditDetection", "markers.addRange", "sequence.addTracks",
        "essentialSound.setType", "essentialSound.autoMatch", "clip.remix", "trim.applyDefaultTransition")

    private fun video(audioOnly: Boolean = false, stack: String = """[{"effect":"opacity","enabled":true,"masks":1}]"""): WorkshopNativeMenu {
        val effectsOnClip = Json.parseToJsonElement(stack).jsonArray
        val ids = effectsOnClip.map { it.jsonObject.getValue("effect").jsonPrimitive.content }.toSet()
        val picture = CraftTimelineClip(23719, "private", 0, 100, 1.0, false, ids, null,
            effectStack = effectsOnClip, sourceType = "Movie")
        val timeline = CraftTimeline(1u, 0, 1, listOf(picture),
            selectedClipId = picture.id.takeUnless { audioOnly },
            audio = if (audioOnly) CraftAudioTarget(31738, true, "A1", 0, 100, 0.0, 100, 100) else null,
            audioStack = JsonArray(emptyList()))
        val toolbox = assertNotNull(CraftVideoTools.toolbox(available, timeline, effects))
        return WorkshopNativeMenu.video(privateTarget, toolbox, timeline)
    }

    @Test fun liveFilmEffectSchemasCompileToOneAtomicReviewAtTheExactStackPosition() {
        val live = video()
        val tools = live.tools(false)
        val row = tools.search("glow intensity").single()
        assertFalse("23719" in row.toString())
        assertFalse("filename" in row.toString())
        assertNull(tools.preview(row.id()).card)
        assertNull(tools.preview(row.id(), """{"intensity":101}""").card)
        assertNull(tools.preview(row.id(), """{"clip":42}""").card)
        for (point in listOf("[1]", """[1,"2"]""", "[0,100000]", "[3,4,5]", "true"))
            assertNull(tools.preview(row.id(), """{"center":$point}""").card)
        val point = live.steps(tools.preview(row.id(), """{"center":[1,2]}""").card()).single().edits.last()
        assertEquals(Json.parseToJsonElement("[1,2]"), point.parameters["value"])
        val card = tools.preview(row.id(), """{"intensity":27,"mode":"Screen"}""").card()
        val edits = live.steps(card).single().edits
        assertEquals(listOf("effects.apply", "effects.setParam", "effects.setParam"), edits.map { it.commandId })
        assertEquals(JsonPrimitive("new_glow"), edits.first().parameters["effect"])
        assertTrue(edits.drop(1).all { it.parameters["clip"] == JsonPrimitive(23719) && it.parameters["effect"] == JsonPrimitive(1) })
        val existing = video(stack = """[{"effect":"new_glow","enabled":true,"params":{"intensity":{"keyframes":1},"mode":{"keyframes":0}}}]""")
        assertFails { existing.steps(card) }
        val existingTools = existing.tools(false)
        val update = existingTools.search("glow mode").single()
        assertNull(existingTools.preview(update.id(), """{"intensity":40}""").card)
        val edit = existing.steps(existingTools.preview(update.id(), """{"mode":"Overlay"}""").card()).single().edits.single()
        assertEquals("effects.setParam", edit.commandId)
        assertEquals(JsonPrimitive(0), edit.parameters["effect"])
    }

    @Test fun videoTargetsAndLongRunningAnalysisAreBoundToTheReviewedSelection() {
        val live = video()
        val tools = live.tools(false)
        val flow = tools.search("optical flow").single()
        val command = live.steps(tools.preview(flow.id()).card()).single().edits.single()
        assertEquals("clip.setTimeInterpolation", command.commandId)
        assertEquals(JsonPrimitive("opticalFlow"), command.parameters["mode"])
        assertEquals(Json.parseToJsonElement("[23719]"), command.parameters["clips"])
        val track = tools.search("track mask").single()
        assertNull(tools.preview(track.id(), """{"frames":121}""").card)
        assertNull(tools.preview(track.id(), """{"wait":false}""").card)
        val params = live.steps(tools.preview(track.id(), """{"frames":15}""").card()).single().edits.single().parameters
        assertEquals(JsonPrimitive(true), params["wait"])
        assertEquals(JsonPrimitive(15), params["frames"])
        assertEquals(JsonPrimitive(0), params["mask"])
        assertTrue(tools.search("remix").isEmpty())
        val sound = video(audioOnly = true)
        val audio = sound.tools(false)
        assertTrue(audio.search("optical flow").isEmpty())
        assertTrue(audio.search("glow").isEmpty())
        val denoise = audio.search("denoise").single()
        val result = sound.steps(audio.preview(denoise.id(), """{"amount":60}""").card()).single().edits
        assertEquals(JsonPrimitive(31738), result.last().parameters["clip"])
        val remix = audio.search("remix").single()
        val edit = sound.steps(audio.preview(remix.id(), """{"seconds":18}""").card()).single().edits.single()
        assertEquals("clip.remix", edit.commandId)
        assertEquals(JsonPrimitive(31738), edit.parameters["clip"])
    }

    @Test fun transitionsFollowAvailableCutsInCloudAndLocalRankers() {
        val frame = 8_467_200_000L
        fun clip(id: Long, start: Long) = CraftTimelineClip(id, "private", start, 90 * frame, 1.0, false, emptySet(), null)
        val rows = """[{"kind":"VideoTransition","name":"Panel Wipe","id":"panel_wipe","paramInfo":[
            {"id":"direction","type":"choice","options":["From North","From East"]}]}]"""
        fun palette(start: Long): Pair<CraftTimeline, CraftAgentToolbox> {
            val view = CraftTimeline(3u, 0, frame, listOf(clip(125, 0), clip(875, start)), selectedClipId = 125)
            return view to assertNotNull(CraftVideoTools.toolbox(setOf("sequence.applyVideoTransition"), view, rows))
        }
        val (view, toolbox) = palette(90 * frame)
        val live = WorkshopNativeMenu.video(privateTarget, toolbox, view)
        val tools = live.tools(false)
        val row = tools.search("panel wipe after").single()
        assertTrue(tools.search("panel wipe before").isEmpty())
        val card = tools.preview(row.id(), """{"direction":"From East","frames":12,"reverse":true}""").card()
        val steps = live.steps(card)
        val transition = steps.single().edits.single()
        assertEquals("sequence.applyVideoTransition", transition.commandId)
        assertEquals(JsonPrimitive("panel_wipe"), transition.parameters["effect"])
        assertEquals(JsonPrimitive(875), transition.parameters["clip"])
        assertEquals(JsonPrimitive("From East"), transition.parameters.getValue("params").jsonObject["direction"])
        assertEquals(89 * frame, CraftVideoTransitions.previewTick(view, steps))
        assertNull(tools.preview(row.id(), """{"frames":120}""").card)
        val (gap, noCut) = palette(95 * frame)
        assertTrue(WorkshopNativeMenu.video(privateTarget, noCut, gap).tools(false).search("panel wipe").isEmpty())
        val local = assertNotNull(CraftVideoPalette(view, toolbox).shortlist("p", "n", "Panel wipe after this clip", false))
        assertTrue(local.request.candidates.any { it.id == row.id() })
        assertTrue("Panel Wipe" in toolbox.planRequest("Panel wipe", buildJsonObject {}).toString())
    }

    @Test fun alternateAudioTransitionsInheritFadeTimingAndAvailability() {
        val frame = 8_467_200_000L
        val length = frame * 90
        val picture = CraftTimelineClip(1, "private", 0, length, 1.0, false, emptySet(), null)
        val sound = CraftAudioTarget(20, true, "A1", 0, length, 0.0, length, 0)
        val view = CraftTimeline(1u, 0, frame, listOf(picture), audio = sound)
        val commands = setOf("sequence.applyAudioTransition")
        val rows = """[{"kind":"AudioTransition","id":"constant_gain"},{"kind":"AudioTransition","id":"exponential_fade"}]"""
        val toolbox = assertNotNull(CraftVideoTools.toolbox(commands, view, rows))
        val live = WorkshopNativeMenu.video(privateTarget, toolbox, view)
        val tools = live.tools(false)
        for (id in listOf("constant_gain", "exponential_fade")) {
            val row = tools.search(id).first()
            val edit = live.steps(tools.preview(row.id()).card()).single().edits.single()
            assertEquals(JsonPrimitive(id), edit.parameters["effect"])
            assertEquals(JsonPrimitive("in"), edit.parameters["edge"])
            assertEquals(JsonPrimitive(20), edit.parameters["clip"])
        }
    }
}
