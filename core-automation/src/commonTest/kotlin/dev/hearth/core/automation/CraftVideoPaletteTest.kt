package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoPaletteTest {
    private val frame = 8_467_200_000L
    private val commands = setOf("graphics.newText", "effects.apply", "effects.setParam",
        "sequence.applyVideoTransition", "sequence.applyAudioTransition", "timeline.razor",
        "effects.remove", "clip.audioGain", "clip.speedDuration", "timeline.trim", "edit.rippleDelete")
    private val first = CraftTimelineClip(1, "First", 0, 90 * frame, 1.0, false, emptySet(), null)
    private val second = CraftTimelineClip(2, "Second", 90 * frame, 60 * frame, 1.0, false,
        setOf("motion", "time_remap"), 3, gain = -2.0)
    private fun menu(direct: Boolean = false): CraftVideoPalette {
        val view = CraftTimeline(8u, 12 * frame, frame, listOf(first, second),
            selectedClipId = if (direct) null else 2L,
            audio = CraftAudioTarget(3, direct, "A1", second.start, second.start + second.duration,
                -2.0, second.duration, second.duration))
        return CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands, view)))
    }

    @Test fun everyMenuOffersOnlyBoundedDescriptionsAndRendersACompleteStep() {
        val palette = menu()
        for (group in VideoEditGroup.entries) {
            val options = palette.options(group)
            if (options.isEmpty()) continue
            val request = palette.request(group, "project", "nonce", "A soft look", false)
            assertEquals(options.size + 1, request.candidates.size)
            assertEquals("keep_current", request.candidates.last().id)
            for (command in commands) assertFalse(command in request.toString())
            for (option in options) {
                val step = palette.step(group, option.id, "Hello")
                assertTrue(CraftVideoTools.commands(listOf(step), palette.timeline).isNotEmpty())
            }
        }
        assertEquals(19, palette.options(VideoEditGroup.COLOR).size)
        assertFails { palette.step(VideoEditGroup.COLOR, "title.top", "Hello") }
        assertFails { palette.request(VideoEditGroup.COLOR, "p", "r", "", false) }
        assertFails { palette.request(VideoEditGroup.COLOR, "p", "r", "a".repeat(161), true) }
    }

    @Test fun titlesBindOnlyUserTextAndStartOnTheSelectedClip() {
        val palette = menu()
        assertEquals(120 * frame, palette.timeline.reviewTick)
        val group = VideoEditGroup.TITLES
        val titles = palette.options(group)
        assertEquals(11, titles.size)
        for (title in titles) {
            assertFalse(CraftAgentToolbox.TEXT in title.label)
            assertFails { palette.step(group, title.id, "") }
            assertFails { palette.step(group, title.id, "a".repeat(101)) }
            val params = palette.step(group, title.id, "مرحبا").edits.single().parameters
            val create = params["create"]?.jsonObject ?: params
            assertEquals(JsonPrimitive("مرحبا"), create["text"])
            assertEquals(JsonPrimitive(second.start), create["time"])
            assertEquals(2.0, create.getValue("seconds").jsonPrimitive.double)
        }
    }

    @Test fun onlyTheSelectedClipsExposedEdgeCanBeFaded() {
        val palette = menu()
        val fades = palette.options(VideoEditGroup.FADES)
        assertTrue(fades.isNotEmpty())
        assertTrue(fades.all { it.id.startsWith("fade_out.") })
        val isolated = CraftTimelineClip(4, "Isolated", 180 * frame, 90 * frame, 1.0, false, emptySet(), null)
        val view = CraftTimeline(8u, 0L, frame, listOf(first, second, isolated), selectedClipId = 4L)
        val menu = CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands, view)))
        assertTrue(menu.options(VideoEditGroup.TRANSITIONS).isEmpty())
    }

    @Test fun selectingSoundCannotOfferPictureOrCutCommands() {
        val palette = menu(true)
        for (group in VideoEditGroup.entries) {
            if (group != VideoEditGroup.AUDIO) assertTrue(palette.options(group).isEmpty())
        }
        assertTrue(palette.options(VideoEditGroup.AUDIO).size >= 6)
        for (item in palette.options(VideoEditGroup.AUDIO)) {
            val edits = palette.step(VideoEditGroup.AUDIO, item.id, "").edits
            assertTrue(edits.all { it.commandId in setOf("clip.audioGain", "sequence.applyAudioTransition") })
        }
    }

    @Test fun chatRanksSelectedClipEditsWithoutLeakingNativeCommandsOrSourceNames() {
        val palette = menu()
        val shortlist = assertNotNull(palette.shortlist("project", "run", "Make it look much brighter", false))
        val request = shortlist.request
        assertEquals(20, request.candidates.size)
        assertEquals("keep_current", request.candidates.last().id)
        assertEquals(JsonPrimitive(second.duration), request.context["clipDurationTicks"])
        assertEquals(JsonPrimitive(frame), request.context["ticksPerFrame"])
        assertEquals("8", request.baseRevision)
        val wire = DecisionProtocol.encode(request)
        for (forbidden in commands + setOf(first.name, second.name)) assertFalse(forbidden in wire)
        val candidate = request.candidates.first { "much brighter" in it.description }
        val grade = shortlist.step(candidate.id)
        val change = CraftVideoTools.commands(listOf(grade), palette.timeline).last().parameters
        assertEquals(JsonPrimitive(2), change["clip"])
        assertEquals(60.0, change.getValue("value").jsonPrimitive.double)
        assertFails { shortlist.step("keep_current") }
        assertFails { shortlist.step("title.top") }
        assertFails { shortlist.step("effects.apply") }
        val film = assertNotNull(palette.shortlist("project", "next", "Pick a cinematic preset", true))
        assertEquals(CraftFilmLook.entries.size + 1, film.request.candidates.size)
        for (look in CraftFilmLook.entries) {
            val step = film.step("film_look.${look.wireId}")
            assertEquals(look, CraftVideoTools.reviewedFilmLook(step)?.look)
            assertEquals(look.edits(second.id, second.effectCount), CraftVideoTools.commands(listOf(step), palette.timeline))
        }
    }

    @Test fun onlyTheCurrentDecisionCanBecomeAReviewAndAbstentionLeavesNoStep() {
        val choices = assertNotNull(menu().shortlist("project", "run", "Add a title 'Hello'", false))
        val id = "title.top"
        val result = DecisionResult(
            requestId = "run", projectId = "project", baseRevision = "8",
            backend = DecisionBackendInfo("fixture", "a".repeat(40), "b".repeat(64), "fixture", "host"),
            scoreKind = "cosine_similarity", ranked = listOf(DecisionScore(id, 0.7)), selectedCandidateId = id,
            elapsedMs = 123,
        )
        assertTrue(choices.alternatives(result).isEmpty())
        val uncertain = result.copy(selectedCandidateId = null, abstentionReason = "No clear match")
        assertEquals(choices.step(id), choices.alternatives(uncertain).single())
        assertFails { choices.alternatives(uncertain.copy(baseRevision = "9")) }
        val plan = choices.review(result)
        assertEquals(123L, plan.elapsedMs)
        assertEquals(1, plan.planned)
        assertEquals(choices.step(id).edits, assertNotNull(plan.candidate).edits)
        assertEquals(setOf(0), plan.enabledEdits)
        assertFails { choices.review(result.copy(baseRevision = "9")) }
        assertFails { choices.review(result.copy(requestId = "another")) }
        assertFails { choices.review(result.copy(selectedCandidateId = "mute.apply")) }
        val keep = choices.review(result.copy(selectedCandidateId = null,
            ranked = listOf(DecisionScore("keep_current", 0.7)), abstentionReason = "Keep original"))
        assertNull(keep.candidate)
        assertTrue(keep.steps.isEmpty() && keep.enabledEdits.isEmpty())
        assertEquals(listOf("Keep original"), keep.notes)
    }

    @Test fun chatKeepsQuotedTitlesLocalAndRejectsMissingOrAmbiguousWords() {
        val palette = menu()
        val choices = assertNotNull(palette.shortlist("p", "r", "Add a lower third “Private Sunset”", false))
        assertEquals(12, choices.request.candidates.size)
        assertFalse("Private Sunset" in choices.request.toString())
        for (candidate in choices.request.candidates.dropLast(1)) {
            val params = choices.step(candidate.id).edits.single().parameters
            val create = params["create"]?.jsonObject ?: params
            assertEquals(JsonPrimitive("Private Sunset"), create["text"])
            assertEquals(JsonPrimitive(second.start), create["time"])
        }
        for (prompt in listOf("Add a title", "Title 'a' and 'b'", "Title “a\nb”", "Title “${"x".repeat(101)}”"))
            assertNull(palette.shortlist("p", "r", prompt, false))
    }

    @Test fun adjacentTransitionMustMatchRequestedSideAndIncludeDirectionalStyles() {
        val last = CraftTimelineClip(5, "Last", 150 * frame, 60 * frame, 1.0, false, emptySet(), null)
        val view = CraftTimeline(9u, second.start, frame, listOf(first, second, last), selectedClipId = second.id)
        val palette = CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands, view)))
        for ((side, expected) in mapOf("before" to second.id, "after" to last.id)) {
            val choices = assertNotNull(palette.shortlist("p", "r", "Slide from left $side this clip", false))
            val step = choices.step("transition.slide_from_left")
            assertEquals(JsonPrimitive(expected), step.edits.single().parameters["clip"])
            assertEquals(20, choices.request.candidates.size)
        }
        assertNull(menu().shortlist("p", "r", "Dissolve after this clip", false))
        assertNull(menu().shortlist("p", "r", "Fade in the picture", false))
    }

    @Test fun noUnrelatedFallbackWhenAnExplicitTargetOrToolIsUnavailable() {
        val audio = menu(direct = true)
        val sound = assertNotNull(audio.shortlist("p", "r", "Fade out the audio", false))
        assertTrue(sound.request.candidates.dropLast(1).all { sound.step(it.id).toolId == "audio_fade" })
        assertNull(audio.shortlist("p", "r", "Make it brighter", true))
        val view = CraftTimeline(8u, 0, frame, listOf(first), selectedClipId = first.id)
        val silent = CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands, view)))
        for (prompt in listOf("Mute audio", "Split here", "Pan left", "Add a speed ramp", "Remove this clip"))
            assertNull(silent.shortlist("p", "r", prompt, true), prompt)
        val unselected = CraftTimeline(8u, 0, frame, listOf(first, second))
        val unclear = CraftVideoPalette(unselected, assertNotNull(CraftVideoTools.toolbox(commands, unselected)))
        assertNull(unclear.shortlist("p", "r", "Make it brighter", true))
        assertNull(menu().shortlist("p", "r", "Make clip 1 brighter", false))
        assertNull(menu().shortlist("p", "r", "Make all clips brighter", false))
    }

    @Test fun localChatBindsCameraMovesRampsAndEffectStacksAsIndividualChoices() {
        val clip = CraftTimelineClip(1, "Clip", 0, 90 * frame, 1.0, false, setOf("motion"), null,
            speedSource = CraftSpeedSource(null, Long.MAX_VALUE / 4, 0, canRipple = true))
        val motion = CraftMotionTarget(1, 0, clip.duration, frame, 100.0, 960.0, 540.0, 1920, 1080)
        val view = CraftTimeline(8u, 45 * frame, frame, listOf(clip), selectedClipId = 1, motion = motion)
        val effects = """[{"id":"lens_flare"},{"id":"light_leaks","paramInfo":[
            {"id":"intensity","type":"float","min":0,"max":100}]},{"id":"brush_strokes"},{"id":"roughen_edges"}]"""
        val palette = CraftVideoPalette(view, assertNotNull(CraftVideoTools.toolbox(commands, view, effects)))
        val pan = assertNotNull(palette.shortlist("p", "r", "Pan right", false))
        assertEquals(4, pan.step("camera_move.pan_right").edits.size)
        val gentle = assertNotNull(palette.shortlist("p", "r", "Slowly zoom in on this clip", true))
        assertEquals(setOf("camera_move.slow_push", "keep_current"), gentle.request.candidates.map { it.id }.toSet())
        val ramp = assertNotNull(palette.shortlist("p", "r", "Stepped speed ramp with a slow middle", false))
        assertEquals(9, ramp.step("speed_ramp.slow_middle").edits.size)
        assertNull(palette.refinement(pan.step("camera_move.pan_right"), true))
        assertNull(palette.refinement(ramp.step("speed_ramp.slow_middle"), false))
        val stack = assertNotNull(palette.shortlist("p", "r", "A vintage postcard effect", false))
        val selected = stack.step("creative_stack.vintage_postcard")
        assertEquals(3, selected.edits.count { it.commandId == "effects.apply" })
        assertEquals(JsonPrimitive(18.0), selected.edits.last().parameters["value"])
        assertNull(palette.shortlist("p", "r", "Add a continuous speed ramp", false))
    }

    @Test fun refinementUsesAdjacentLevelsWithoutCrossingNeutralOrChangingTheTarget() {
        val palette = menu()
        val cases = mapOf(
            "brightness.2" to (null to 35.0), "contrast.3" to (15.0 to 60.0),
            "warmth.0" to (-15.0 to -60.0), "saturation.1" to (null to 65.0),
            "vintage.1" to (25.0 to 80.0), "blur.1" to (6.0 to 30.0),
            "sharpen.1" to (20.0 to 80.0), "grain.1" to (10.0 to 45.0),
        )
        for ((id, pair) in cases) {
            val group = if (palette.options(VideoEditGroup.COLOR).any { it.id == id })
                VideoEditGroup.COLOR else VideoEditGroup.FILTERS
            val original = palette.step(group, id, "")
            for ((stronger, amount) in listOf(false to pair.first, true to pair.second)) {
                val result = palette.refinement(original, stronger)
                if (amount == null) {
                    assertNull(result, id)
                    continue
                }
                val revised = assertNotNull(result, id)
                assertEquals(original.toolId, revised.toolId)
                assertEquals(original.edits.dropLast(1), revised.edits.dropLast(1))
                val params = original.edits.last().parameters
                assertEquals(JsonPrimitive(second.id), params["clip"])
                assertEquals(JsonObject(params + ("value" to JsonPrimitive(amount))), revised.edits.last().parameters)
                assertTrue(CraftVideoTools.commands(listOf(revised), palette.timeline).all { it.commandId.startsWith("effects.") })
            }
        }
    }

    @Test fun interpolatedD3AmountCanBeRefinedButWholeTimelineAndForgedStepsCannot() {
        val palette = menu()
        val toolbox = assertNotNull(CraftVideoTools.toolbox(commands, palette.timeline))
        fun planned(target: String) = toolbox.compose("""{"steps":[{"tool":"brightness","target":{"choice":"$target"},
            "probability":0.72,"parameter":{"score":3.5}}]}""").steps.single()
        val current = planned("clip2")
        assertEquals(JsonPrimitive(25.0), current.edits.last().parameters["value"])
        val stronger = assertNotNull(palette.refinement(current, true))
        assertEquals(current.probability, stronger.probability)
        assertEquals(current.confident, stronger.confident)
        assertEquals(JsonPrimitive(35.0), stronger.edits.last().parameters["value"])
        assertNull(palette.refinement(planned("all"), true))
        assertNull(palette.refinement(planned("clip1"), true))
        assertNull(menu(direct = true).refinement(current, true))
        val forged = current.edits.last().let { it.copy(parameters = JsonObject(it.parameters + ("clip" to JsonPrimitive(first.id)))) }
        assertNull(palette.refinement(CraftAgentStep(current.toolId, current.label, 1.0, true,
            current.edits.dropLast(1) + forged), true))
        for (group in listOf(VideoEditGroup.TRANSITIONS, VideoEditGroup.AUDIO, VideoEditGroup.TITLES)) {
            val step = palette.step(group, palette.options(group).first().id, "Hello")
            assertNull(palette.refinement(step, true))
        }
    }

    @Test fun filmRefinementChangesOnlyIntensityAndRejectsOtherRangesAndBounds() {
        val palette = menu()
        val choices = assertNotNull(palette.shortlist("p", "r", "A cinematic preset", false))
        val look = CraftFilmLook.NIGHT
        val step = choices.step("film_look.${look.wireId}")
        for ((stronger, strength) in listOf(true to 125, false to 75)) {
            val revised = assertNotNull(palette.refinement(step, stronger))
            assertEquals(CraftFilmLookChoice(look, strength), CraftVideoTools.reviewedFilmLook(revised))
            assertEquals(look.edits(second.id, second.effectCount, strength),
                CraftVideoTools.commands(listOf(revised), palette.timeline))
        }
        val source = step.edits.single()
        val partial = source.copy(parameters = JsonObject(source.parameters + ("from" to JsonPrimitive(second.start + frame * 10))))
        assertNull(palette.refinement(CraftAgentStep(step.toolId, step.label, 1.0, true, listOf(partial)), true))
        val max = CraftVideoTools.changeFilmLook(step, CraftFilmLookChoice(look, 100), CraftFilmLookChoice(look, 200))
        assertNull(palette.refinement(max, true))
        val min = CraftVideoTools.changeFilmLook(step, CraftFilmLookChoice(look, 100), CraftFilmLookChoice(look, 25))
        assertNull(palette.refinement(min, false))
    }
}
