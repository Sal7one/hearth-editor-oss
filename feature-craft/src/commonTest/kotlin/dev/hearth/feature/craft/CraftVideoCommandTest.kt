package dev.hearth.feature.craft

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoCommandTest {
    private val picture = CraftClip("42", "Intro", "V1", 0, 900, selected = true, trackLocked = false, enabled = true)
    private val sound = picture.copy(id = "90", name = "Voice", track = "A1")

    private fun workspace(id: String, clip: CraftClip = picture) = CraftWorkspaceState(
        photo = false, clips = listOf(clip), time = 300, duration = 900, selectedTool = id,
        tools = listOf(CraftTool(id, id, "", "", "{}", enabled = true, reason = null, previewable = true)),
    )
    private fun params(id: String, vararg changes: Pair<String, String>): JsonObject {
        val command = videoCommands.getValue(id)
        val state = workspace(id, if (command.target == VideoTarget.AUDIO) sound else picture)
        return assertNotNull(command.parameters(state, changes.toMap()), id)
    }

    @Test fun audioEffectsAndFadeCurvesStayScopedToTheSelectedSound() {
        val state = workspace(audioEffectCommand.id, sound)
        assertEquals(55, videoAudioEffects.size)
        for (id in videoAudioEffects.keys) {
            val params = assertNotNull(audioEffectCommand.parameters(state, mapOf("effect" to id)))
            assertEquals(JsonPrimitive(id), params["effect"])
            assertEquals(JsonPrimitive(90), params.getValue("clips").jsonArray.single())
        }
        assertNull(audioEffectCommand.parameters(state.copy(clips = listOf(picture)), mapOf("effect" to "denoise")))
        for (id in listOf("panner", "volume", "channel_volume", "unknown", "vr_blur"))
            assertNull(audioEffectCommand.parameters(state, mapOf("effect" to id)))
        for (curve in CraftAudioFadeCurve.entries) {
            val draft = CraftAudioFadeDraft("90", CraftAudioFadeEdge.OUT, 8, curve)
            val encoded = assertNotNull(craftAudioFadeParams(draft))
            assertEquals(draft, craftAudioFadeDraft(encoded, "90"))
            assertNull(craftAudioFadeDraft(encoded.replace(curve.nativeId, "unrecognized"), "90"))
        }
    }

    @Test fun allNativeTransitionsRoundTripWithOnlySupportedOptions() {
        assertEquals(112, CraftVideoTransitionEffect.entries.map { it.nativeId }.distinct().size)
        for (effect in CraftVideoTransitionEffect.entries) {
            val color = CraftVideoTransitionColor.AMBER.takeIf { effect == CraftVideoTransitionEffect.DIP_TO_COLOR }
            val draft = CraftVideoTransitionDraft("42", CraftVideoTransitionEdge.IN, effect, 8, color)
            val raw = assertNotNull(craftVideoTransitionParams(draft), effect.nativeId)
            assertEquals(draft, craftVideoTransitionDraft(raw, "42"), effect.nativeId)
            val directional = draft.copy(direction = 1)
            if (effect.supportsDirection) {
                val encoded = assertNotNull(craftVideoTransitionParams(directional))
                assertEquals(directional, craftVideoTransitionDraft(encoded, "42"))
            } else assertNull(craftVideoTransitionParams(directional), effect.nativeId)
        }
    }

    @Test fun galleryAndStackIncludeEveryAddableEffectFamily() {
        assertEquals(126, craftRemovableVideoEffects.size)
        for (effect in listOf("vr_blur", "ultra_key", "posterize_time", "auto_reframe", "twirl_legacy", "metadata_burnin")) {
            assertTrue(craftVideoGalleryEffect(effect, "Video"))
            assertFalse(craftVideoGalleryEffect(effect, "Audio"))
            assertFalse(craftVideoGalleryEffect(effect, "VideoTransition"))
        }
        for (effect in listOf("motion", "opacity", "time_remap", "graphic_shape", "graphic_text", "unknown"))
            assertFalse(craftVideoGalleryEffect(effect, "Video"))
    }

    @Test fun everyGuidedToolProducesOneWellTypedRequest() {
        for (command in videoCommands.values) {
            val args = params(command.id, "text" to "New title", "marker" to "19", "name" to "My preset")
            assertEquals(command.fields.size, command.fields.map { it.key }.distinct().size)
            assertEquals(command.atPlayhead, "time" in args, command.id)
            when {
                command.target == VideoTarget.SEQUENCE -> assertTrue("clip" !in args && "clips" !in args)
                command.many -> assertEquals(1, args.getValue("clips").jsonArray.size)
                else -> assertTrue(args.getValue("clip").jsonPrimitive.long > 0)
            }
            assertFalse("text" in args && command.id !in setOf("graphics.setText", "graphics.newVerticalText"))
        }
    }

    @Test fun selectionAndLiveCapabilitiesAreRecheckedBeforePreview() {
        val editor = videoCommands.getValue("clip.setTimeInterpolation")
        val state = workspace(editor.id)
        val disabled = state.tools.single().copy(enabled = false)
        val nonJournalled = state.tools.single().copy(previewable = false)
        for (invalid in listOf(
            state.copy(tools = emptyList()), state.copy(tools = listOf(disabled)), state.copy(tools = listOf(nonJournalled)),
            state.copy(photo = true), state.copy(time = -1), state.copy(playing = true), state.copy(timelineSeekReady = false),
            state.copy(busy = true), state.copy(previewBusy = true), state.copy(exportActive = true),
            state.copy(gainAuditionActive = true), state.copy(draftCount = 1), state.copy(stagedTools = setOf(editor.id)),
            state.copy(selectedTool = "other"), state.copy(clips = listOf(sound)), state.copy(clips = listOf(picture, sound)),
            state.copy(clips = listOf(picture.copy(trackLocked = true))), state.copy(clips = listOf(picture.copy(id = "x"))),
        )) assertNull(editor.parameters(invalid, emptyMap()))
        assertNull(editor.parameters(state, mapOf("mode" to "typo")))
        assertEquals(Json.parseToJsonElement("""{"clips":[42],"mode":"opticalFlow"}"""),
            params(editor.id, "mode" to "opticalFlow", "clips" to "[1]", "path" to "file"))
    }

    @Test fun synchronousAnalysisAndRangeValidation() {
        val detect = videoCommands.getValue("clip.sceneEditDetection")
        val request = params(detect.id)
        assertTrue(request.getValue("wait").jsonPrimitive.boolean)
        assertFalse(request.getValue("applyCuts").jsonPrimitive.boolean)
        assertNull(detect.parameters(workspace(detect.id), mapOf("generateMarkers" to "false")))
        val tracks = videoCommands.getValue("sequence.addTracks")
        assertNull(tracks.parameters(workspace(tracks.id), mapOf("video" to "0")))
        val tracking = videoCommands.getValue("masks.track")
        assertNull(tracking.parameters(workspace(tracking.id), mapOf("frames" to "121")))
        assertEquals(Json.parseToJsonElement("""{"clip":42,"mask":1,"effect":"opacity","frames":9,"method":"position","direction":"forward","wait":true}"""),
            params(tracking.id, "frames" to "9", "mask" to "2"))
    }

    @Test fun playheadAndIdentifiersKeepTheirNumericTypes() {
        assertEquals(Json.parseToJsonElement("""{"time":300,"target":"program","color":"Rose","name":"A \"quote\""}"""),
            params("markers.add", "name" to "A \"quote\""))
        assertEquals(Json.parseToJsonElement("""{"marker":123,"target":"program"}"""), params("markers.delete", "marker" to "123"))
        val deletion = videoCommands.getValue("markers.delete")
        for (bad in listOf("", "-1", "0", "NaN")) assertNull(deletion.parameters(workspace(deletion.id), mapOf("marker" to bad)))
        val color = videoCommands.getValue("colors.addCustom")
        assertNull(color.parameters(workspace(color.id), mapOf("color" to "white")))
        assertEquals(JsonPrimitive("#12BBFF"), params(color.id, "color" to "#12BBFF")["color"])
    }

    @Test fun layersAndAudioUseNativeNestedObjectsAndZeroBasedIndexes() {
        assertEquals(Json.parseToJsonElement("""{"clip":42,"layers":[3],"delta":[-10,12]}"""),
            params("graphics.moveLayers", "layer" to "4", "dx" to "-10", "dy" to "12"))
        val title = params("graphics.setCharStyle", "bold" to "true", "color" to "#00aaff")
        assertEquals(JsonPrimitive(0), title["layer"])
        assertEquals(JsonPrimitive("#00aaff"), title.getValue("style").jsonObject["color"])
        assertEquals(JsonPrimitive(true), title.getValue("style").jsonObject["bold"])
        val audio = params("essentialSound.set", "repair.noise.amount" to "7")
        assertEquals(JsonPrimitive(90), audio.getValue("clips").jsonArray.single())
        assertEquals(JsonPrimitive(7), audio.getValue("values").jsonObject["repair.noise.amount"])
        assertEquals(JsonPrimitive(true), audio.getValue("values").jsonObject["repair.noise.on"])
        assertEquals(JsonPrimitive(15), params("clip.remix")["seconds"])
        assertEquals(Json.parseToJsonElement("""{"clips":[90],"type":"ambience","preset":"Duck Under Dialogue"}"""),
            params("essentialSound.applyPreset", "preset" to "Ambience · Duck Under Dialogue"))
        assertEquals(Json.parseToJsonElement("""{"clip":42,"effect":"opacity","mask":0,"after":1,"at":[123,456]}"""),
            params("masks.addVertex", "after" to "2", "x" to "123", "y" to "456"))
    }
}
