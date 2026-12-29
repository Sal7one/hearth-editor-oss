package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftVideoAgentTest {
    private val frame = 8_467_200_000L // FilmCraft's 30 fps tick duration.

    private fun raw(
        playhead: Long = frame * 30,
        duration: Long = frame * 90,
        selection: String = "[100]",
        link: String = "null",
        locked: Boolean = false,
        trackEnabled: Boolean = true,
        clipEnabled: Boolean = true,
        transitions: String = "[]",
        rate: String = """{"num":30,"den":1}""",
    ) = """{
      "revision":4,"activeSequence":23,"root":{"children":[{"item":101,"type":"Movie"}]},
      "sequence":{
        "id":23,"settings":{"frame_rate":$rate},"duration":$duration,"playhead":$playhead,
        "selection":$selection,"transitionSelection":[],"gapSelection":null,
        "video":[{"id":2,"enabled":$trackEnabled,"locked":$locked,
          "items":[{"clip":100,"item":101,"start":0,"duration":$duration,"enabled":$clipEnabled,"link":$link}],
          "transitions":$transitions}],"audio":[]
      }
    }"""

    private fun capability(id: String, enabled: Boolean = true) =
        CraftCapability(id, id, emptyList(), "{}", enabled, null, journal = true, previewable = true)

    private fun catalog(raw: String = raw(), session: String = "session"): CraftCatalog {
        val context = assertIs<CraftVideoAgentInspection.Ready>(CraftVideoAgent.inspect(raw)).context
        return CraftCatalog(
            CraftBackend.VIDEO, "filmcraft-build", "project", session,
            context.revision, context.contextToken,
            listOf(capability("timeline.razor"), capability("timeline.trim")),
        )
    }

    private fun result(candidate: String?) = DecisionResult(
        requestId = "request", projectId = "project", baseRevision = "4",
        backend = DecisionBackendInfo("model", "a".repeat(40), "b".repeat(64), "test", "test"),
        scoreKind = "probability",
        ranked = listOf(DecisionScore(candidate ?: "keep_current", 1.0)),
        selectedCandidateId = candidate, elapsedMs = 1,
    )

    private fun speedRaw(
        duration: Long = frame * 90,
        playhead: Long = frame * 20,
        nextStart: Long? = null,
        speed: String = "1.0",
        reverse: Boolean = false,
        effects: String = "[]",
    ): String {
        val sequenceDuration = nextStart?.plus(frame * 10) ?: duration
        val originalClip = """{"clip":100,"item":101,"start":0,"duration":$duration,"enabled":true,"link":null}"""
        val clip = """{"clip":100,"item":101,"start":0,"duration":$duration,"enabled":true,"link":null,"speed":$speed,"reverse":$reverse,"effects":$effects,"sourceIn":0,"sourceOut":$duration}"""
        val next = nextStart?.let { "," + """{"clip":102,"item":103,"start":$it,"duration":${frame * 10},"enabled":true,"link":null}""" } ?: ""
        return raw(playhead = playhead, duration = duration)
            .replace("\"duration\":$duration,\"playhead\"", "\"duration\":$sequenceDuration,\"playhead\"")
            .replace(originalClip, clip + next)
    }

    private fun speedCatalog(raw: String) = catalog(raw).let {
        it.copy(capabilities = it.capabilities + capability("clip.speedDuration"))
    }

    private fun effectRaw(effects: String) = raw().replace("\"link\":null}", "\"link\":null,\"effects\":$effects}")
    private fun effectCatalog(raw: String, enabled: Boolean = true) = catalog(raw).let {
        it.copy(capabilities = it.capabilities + capability("effects.apply", enabled))
    }

    @Test
    fun filmLooksTargetOnlyThePictureAndAppendAfterAnExistingGrade() {
        val input = effectRaw("""[{"effect":"motion"},{"effect":"opacity"},{"effect":"time_remap"},
            {"effect":"lumetri","keyframes":[1]}]""")
            .replace("\"link\":null", "\"link\":9")
            .replace("\"selection\":[100]", "\"selection\":[100,102]")
            .replace("\"audio\":[]", """"audio":[{"id":3,"items":[{"clip":102,"link":9,"start":0,"duration":${frame * 90}}]}]""")
        val catalog = effectCatalog(input).let { it.copy(capabilities = it.capabilities + capability("effects.setParam")) }
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "warm film", catalog, input))
        assertTrue(plan.context.linked)
        assertEquals(4, plan.context.newEffectIndex)
        assertEquals(8, plan.candidates.count { CraftFilmLook.candidate(it.id) != null })
        assertTrue(plan.candidates.none { it.id.startsWith("video.trim.") || it.id.startsWith("video.split.") })
        for (look in CraftFilmLook.entries) {
            val id = "video.look.${look.wireId}"
            val ranked = assertNotNull(plan.offer.select(result(id)))
            assertTrue(ranked.description.contains(look.label))
            assertEquals(listOf("effects.apply", "effects.setParam", "effects.setParam"), ranked.edits.map { it.commandId })
            val apply = ranked.edits.first().parameters
            assertEquals(100L, apply.getValue("clips").jsonArray.single().jsonPrimitive.long)
            assertEquals("lumetri", apply.getValue("effect").jsonPrimitive.content)
            val values = ranked.edits.drop(1).associate { edit ->
                assertEquals(JsonPrimitive(100), edit.parameters.getValue("clip"))
                assertEquals(JsonPrimitive(4), edit.parameters.getValue("effect"))
                edit.parameters.getValue("param").jsonPrimitive.content to edit.parameters.getValue("value").jsonPrimitive.int
            }
            assertEquals(mapOf("look" to look.nativeId, "look_intensity" to 100), values)
            val review = assertNotNull(CraftVideoAgent.review(plan, id))
            assertEquals(listOf(review.before), review.proposed)
            for (omitted in ranked.edits.indices) {
                assertNull(CraftVideoAgent.review(plan, id, ranked.edits.indices.toSet() - omitted))
            }
            val receipt = plan.offer.renderedPreview(ranked, catalog, "rendered")
            assertEquals(ranked.edits, plan.offer.reviewedEdits(ranked, receipt, catalog, CraftVideoAgent.policy))
            assertFails { plan.offer.reviewedEdits(ranked, receipt, catalog, CraftVideoAgent.policy, setOf(0)) }
        }
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, input.replace("{\"effect\":\"motion\"},", ""), catalog))
        assertFails { plan.offer.select(result("video.look.invented")) }
    }

    @Test
    fun allFilmLooksFitAlongsideTimingAndCompositeCandidates() {
        val input = speedRaw()
        val catalog = speedCatalog(input).let {
            it.copy(capabilities = it.capabilities + listOf(capability("effects.apply"), capability("effects.setParam")))
        }
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "cinematic", catalog, input))
        val ids = plan.offer.request.validate().candidates.map { it.id }
        assertTrue(ids.size <= 20)
        assertTrue(ids.containsAll(listOf("keep_current", "video.speed.double", "video.speed.half",
            "video.split.playhead", "video.trim.start.one_frame", "video.effect_split.invert")))
        assertTrue(CraftFilmLook.entries.all { "video.look.${it.wireId}" in ids })
    }

    @Test
    fun filmLooksRequireBothLiveCapabilitiesAndRoomForAnInspectedEffect() {
        fun offered(input: String, apply: CraftCapability = capability("effects.apply"),
            set: CraftCapability = capability("effects.setParam")): Boolean {
            val registry = catalog(input).let { it.copy(capabilities = it.capabilities + apply + set) }
            val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "cool", registry, input))
            return plan.candidates.any { CraftFilmLook.candidate(it.id) != null }
        }
        val input = effectRaw("[]")
        assertFalse(offered(input, apply = capability("effects.apply", false)))
        assertFalse(offered(input, set = capability("effects.setParam", false)))
        assertFalse(offered(input, set = capability("effects.setParam").copy(journal = false)))
        assertFalse(offered(input, set = capability("effects.setParam").copy(previewable = false)))
        assertFalse(offered(raw()))
        assertFalse(offered(effectRaw("""[{"effect":"opacity"},{"effect":7}]""")))
        fun stack(size: Int) = effectRaw(List(size) { """{"effect":"lumetri"}""" }.joinToString(",", "[", "]"))
        assertTrue(offered(stack(255)))
        assertFalse(offered(stack(256)))
    }

    @Test
    fun imageEffectsAreAppOwnedAndNeverDuplicateExistingInstances() {
        val clean = effectRaw("[{\"effect\":\"motion\"},{\"effect\":\"opacity\"}]")
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "black and white", effectCatalog(clean), clean))
        for ((candidateId, effect) in listOf("video.effect.black_white" to "black_white", "video.effect.invert" to "invert")) {
            val edit = plan.candidates.single { it.id == candidateId }.edits.single()
            assertEquals("effects.apply", edit.commandId)
            assertEquals(effect, edit.parameters.getValue("effect").jsonPrimitive.content)
            assertEquals(100L, edit.parameters.getValue("clips").jsonArray.single().jsonPrimitive.long)
            assertEquals(setOf("clips", "effect"), edit.parameters.keys)
            assertEquals(listOf(CraftVideoAgentSpan(0, frame * 90)), CraftVideoAgent.review(plan, candidateId)?.proposed)
        }
        val withMono = effectRaw("[{\"effect\":\"black_white\",\"enabled\":false,\"keyframes\":[1]}]")
        val monoPlan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "invert", effectCatalog(withMono), withMono))
        assertTrue(monoPlan.candidates.none { it.id == "video.effect.black_white" })
        assertTrue(monoPlan.candidates.any { it.id == "video.effect.invert" })
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, withMono, effectCatalog(withMono)))
        val malformed = effectRaw("[{\"other\":\"unknown\"}]")
        val uncertain = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "invert", effectCatalog(malformed), malformed))
        assertTrue(uncertain.candidates.none { it.id.startsWith("video.effect.") })
        val disabled = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "invert", effectCatalog(clean, false), clean))
        assertTrue(disabled.candidates.none { it.id.startsWith("video.effect.") })
    }

    @Test
    fun combinedEffectThenSplitUsesOneTargetAndShowsBothResultingSpans() {
        val inspection = effectRaw("[{\"effect\":\"motion\"},{\"effect\":\"opacity\"}]")
        val catalog = effectCatalog(inspection)
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "make it black and white and split", catalog, inspection))
        for ((candidateId, effect) in listOf(
            "video.effect_split.black_white" to "black_white",
            "video.effect_split.invert" to "invert",
        )) {
            val candidate = plan.candidates.single { it.id == candidateId }
            assertEquals(listOf("effects.apply", "timeline.razor"), candidate.edits.map { it.commandId })
            assertEquals(effect, candidate.edits[0].parameters.getValue("effect").jsonPrimitive.content)
            assertEquals(100L, candidate.edits[0].parameters.getValue("clips").jsonArray.single().jsonPrimitive.long)
            assertEquals(100L, candidate.edits[1].parameters.getValue("clip").jsonPrimitive.long)
            assertEquals(frame * 30, candidate.edits[1].parameters.getValue("time").jsonPrimitive.long)
            assertEquals(
                listOf(CraftVideoAgentSpan(0, frame * 30), CraftVideoAgentSpan(frame * 30, frame * 60)),
                assertNotNull(CraftVideoAgent.review(plan, candidateId)).proposed,
            )
            val receipt = plan.offer.renderedPreview(candidate, catalog, "rendered-complete-candidate")
            val policy = CraftAutomationPolicy(setOf("effects.apply", "timeline.razor", "timeline.trim"))
            assertEquals(candidate.edits, plan.offer.reviewedEdits(candidate, receipt, catalog, policy))
            assertFails { plan.offer.reviewedEdits(candidate, receipt, catalog.copy(sessionId = "reopened"), policy) }
            assertFails { plan.offer.reviewedEdits(candidate.copy(edits = candidate.edits.reversed()), receipt, catalog, policy) }
        }
        assertTrue(plan.offer.request.candidates.size <= 20)
    }

    @Test
    fun combinedEffectSplitRequiresBothCapabilitiesAnInternalCutAndNoExistingEffect() {
        fun ids(raw: String, capabilities: List<CraftCapability>): Set<String> {
            val catalog = catalog(raw).copy(capabilities = capabilities)
            val result = CraftVideoAgent.prepare("request", "edit", catalog, raw)
            return (result as? CraftVideoAgentPlan.Ready)?.candidates?.map { it.id }?.toSet().orEmpty()
        }
        val both = listOf(capability("timeline.razor"), capability("effects.apply"))
        val clean = effectRaw("[]")
        assertTrue("video.effect_split.black_white" in ids(clean, both))
        assertTrue(ids(clean, listOf(capability("effects.apply"))).none { it.startsWith("video.effect_split.") })
        assertTrue(ids(clean, listOf(capability("timeline.razor"))).none { it.startsWith("video.effect_split.") })
        assertTrue(ids(clean, listOf(capability("timeline.razor", false), capability("effects.apply"))).none { it.startsWith("video.effect_split.") })
        val atStart = clean.replace("\"playhead\":${frame * 30}", "\"playhead\":0")
        assertTrue(ids(atStart, both).none { it.startsWith("video.effect_split.") })
        val existing = effectRaw("[{\"effect\":\"black_white\",\"enabled\":false}]")
        assertFalse("video.effect_split.black_white" in ids(existing, both))
        assertTrue("video.effect_split.invert" in ids(existing, both))
        val malformed = effectRaw("[{\"other\":\"unknown\"}]")
        assertTrue(ids(malformed, both).none { it.startsWith("video.effect_split.") })
    }

    @Test
    fun offeredVideoRankingContextExcludesPrivateAndInvalidUiValues() {
        val ui = buildJsonObject {
            put("editor", "VIDEO"); put("selection", "ONE_VIDEO_CLIP")
            put("positionTicks", frame * 30); put("durationTicks", Long.MAX_VALUE)
            put("projectId", "secret-project"); put("playing", "secret-playing")
        }
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "split", catalog(), raw(), ui))
        val projected = plan.offer.request.context.getValue("ui").jsonObject
        assertEquals("ONE_VIDEO_CLIP", projected.getValue("selection").jsonPrimitive.content)
        assertEquals(frame * 30, projected.getValue("positionTicks").jsonPrimitive.long)
        assertFalse(projected.toString().contains("secret"))
        assertFalse(projected.containsKey("durationTicks"))
        assertTrue(plan.offer.request.context.toString().length <= 2048)
    }

    @Test
    fun candidatesAreAppOwnedAndUseExactFrameTicksAndExplicitClip() {
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "split or trim", catalog(), raw()))
        assertEquals(3, plan.candidates.size)
        assertEquals("keep_current", plan.offer.request.candidates.first().id)
        val split = plan.candidates.single { it.id == "video.split.playhead" }.edits.single()
        assertEquals("timeline.razor", split.commandId)
        assertEquals(100L, split.parameters.getValue("clip").jsonPrimitive.long)
        assertEquals(frame * 30, split.parameters.getValue("time").jsonPrimitive.long)
        val trim = plan.candidates.single { it.id == "video.trim.end.one_frame" }.edits.single()
        assertEquals("timeline.trim", trim.commandId)
        assertEquals(-1, trim.parameters.getValue("deltaFrames").jsonPrimitive.int)
        assertFalse(trim.parameters.getValue("linked").jsonPrimitive.boolean)
        assertFalse(plan.offer.request.context.toString().contains("path"))
        val splitReview = assertNotNull(CraftVideoAgent.review(plan, "video.split.playhead"))
        assertEquals(CraftVideoAgentSpan(0, frame * 90), splitReview.before)
        assertEquals(listOf(CraftVideoAgentSpan(0, frame * 30), CraftVideoAgentSpan(frame * 30, frame * 60)), splitReview.proposed)
        val trimReview = assertNotNull(CraftVideoAgent.review(plan, "video.trim.start.one_frame"))
        assertEquals(listOf(CraftVideoAgentSpan(frame, frame * 89)), trimReview.proposed)
        assertNull(CraftVideoAgent.review(plan, "not-offered"))
    }

    @Test
    fun trimPreservesOneFrameAndSplitRequiresTwoFramesOnEachSide() {
        val short = raw(playhead = 0, duration = frame)
        assertIs<CraftVideoAgentPlan.Blocked>(CraftVideoAgent.prepare("request", "edit", catalog(short), short))
        fun offers(length: Int, cut: Int): Set<String> {
            val input = raw(playhead = frame * cut, duration = frame * length)
            val plan = assertIs<CraftVideoAgentPlan.Ready>(
                CraftVideoAgent.prepare("request", "edit", catalog(input), input)
            )
            return plan.candidates.map { it.id }.toSet()
        }
        val trims = setOf("video.trim.start.one_frame", "video.trim.end.one_frame")
        assertEquals(trims, offers(2, 1))
        assertEquals(trims, offers(4, 1))
        assertEquals(trims + "video.split.playhead", offers(4, 2))
        assertEquals(trims, offers(4, 3))
    }

    @Test
    fun splitAndTrimRespectStartAndAvailableCapabilities() {
        val start = raw(playhead = 0)
        val atStart = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "edit", catalog(start), start))
        assertEquals(2, atStart.candidates.size)
        assertTrue(atStart.candidates.none { it.id.contains("split") })
        val cropOnly = catalog().copy(capabilities = listOf(capability("timeline.trim")))
        val trimOnly = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "edit", cropOnly, raw()))
        assertEquals(2, trimOnly.candidates.size)
        assertIs<CraftVideoAgentPlan.Blocked>(CraftVideoAgent.prepare("request", "edit", catalog().copy(capabilities = listOf(capability("timeline.trim", false))), raw()))
    }

    @Test
    fun rejectsLinkedLockedDisabledAmbiguousOrUnalignedTargets() {
        val unsafe = listOf(
            raw(selection = "[]"), raw(selection = "[100,101]"), raw(link = "9"),
            raw(locked = true), raw(trackEnabled = false), raw(clipEnabled = false),
            raw(playhead = frame * 30 + 1), raw(duration = frame * 90 + 1),
            raw(playhead = frame * 90),
            raw(transitions = """[{"from":100,"to":null}]"""),
            raw(transitions = """[{"from":200,"to":201,"start":1,"duration":10}]"""),
            raw(rate = """{"num":37,"den":1}"""),
            raw().replace("\"type\":\"Movie\"", "\"type\":\"Still Image\""),
            raw().replace("\"transitionSelection\":[]", "\"transitionSelection\":[9]"),
            raw().replace("\"gapSelection\":null", "\"gapSelection\":{}"),
        )
        unsafe.forEach { assertIs<CraftVideoAgentInspection.Blocked>(CraftVideoAgent.inspect(it)) }
    }

    @Test
    fun speedCandidatesAreFixedAndShowExactNonRippleSpans() {
        val raw = speedRaw()
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "change speed", speedCatalog(raw), raw))
        val slow = plan.candidates.single { it.id == "video.speed.half" }.edits.single()
        val fast = plan.candidates.single { it.id == "video.speed.double" }.edits.single()
        assertEquals("clip.speedDuration", slow.commandId)
        assertEquals(50, slow.parameters.getValue("speed").jsonPrimitive.int)
        assertEquals(200, fast.parameters.getValue("speed").jsonPrimitive.int)
        assertEquals(100L, slow.parameters.getValue("clips").jsonArray.single().jsonPrimitive.long)
        assertFalse(slow.parameters.getValue("ripple").jsonPrimitive.boolean)
        assertFalse(slow.parameters.getValue("reverse").jsonPrimitive.boolean)
        assertFalse(slow.parameters.containsKey("maintainPitch"))
        assertFalse(slow.parameters.containsKey("interpolation"))
        val slowReview = assertNotNull(CraftVideoAgent.review(plan, "video.speed.half"))
        assertEquals(CraftVideoAgentSpan(0, frame * 90), slowReview.before)
        assertEquals(listOf(CraftVideoAgentSpan(0, frame * 180)), slowReview.proposed)
        assertEquals(listOf(CraftVideoAgentSpan(0, frame * 45)),
            assertNotNull(CraftVideoAgent.review(plan, "video.speed.double")).proposed)
    }

    @Test
    fun speedRejectsClampingEffectsAmbiguousSourceAndStaleNeighbourContext() {
        fun ids(raw: String): Set<String> = assertIs<CraftVideoAgentPlan.Ready>(
            CraftVideoAgent.prepare("request", "change speed", speedCatalog(raw), raw)
        ).candidates.map { it.id }.toSet()
        val adjacent = speedRaw(nextStart = frame * 90)
        assertFalse("video.speed.half" in ids(adjacent))
        assertTrue("video.speed.double" in ids(adjacent))
        assertFalse("video.speed.double" in ids(speedRaw(duration = frame * 91)))
        assertFalse("video.speed.double" in ids(speedRaw(playhead = frame * 60)))
        for (unsupported in listOf(
            speedRaw(speed = "2.0"), speedRaw(reverse = true), speedRaw(effects = "[{}]"),
            speedRaw().replace("\"sourceOut\":${frame * 90}", "\"sourceOut\":1"),
            raw(), // Unknown source facts do not become eligible through defaults.
        )) assertTrue(ids(unsupported).none { it.startsWith("video.speed.") })
        val withGap = speedRaw(nextStart = frame * 200)
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "speed", speedCatalog(withGap), withGap))
        val changedGap = speedRaw(nextStart = frame * 210)
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, changedGap, speedCatalog(changedGap)))
    }

    @Test
    fun speedCandidatesRespectFilmCraftTickMaximumEvenWithoutANeighbour() {
        val tickMax = Long.MAX_VALUE / 4
        val duration = frame * 40
        fun at(start: Long): String = speedRaw(duration = duration, playhead = frame * 2)
            .replace("\"duration\":$duration,\"playhead\":${frame * 2}",
                "\"duration\":${start + duration},\"playhead\":${start + frame * 2}")
            .replace("\"start\":0", "\"start\":$start")
        fun ids(raw: String): Set<String> = assertIs<CraftVideoAgentPlan.Ready>(
            CraftVideoAgent.prepare("request", "change speed", speedCatalog(raw), raw)
        ).candidates.map { it.id }.toSet()
        val alignedMax = tickMax / frame * frame
        val safe = at(alignedMax - frame * 100)
        val clamped = at(alignedMax - frame * 60)
        assertTrue("video.speed.half" in ids(safe))
        assertFalse("video.speed.half" in ids(clamped))
        assertTrue("video.speed.double" in ids(clamped))
    }

    @Test
    fun selectionRequiresRealPreviewAndRejectsForeignSessionsOrInventedIds() {
        val current = catalog()
        val plan = assertIs<CraftVideoAgentPlan.Ready>(CraftVideoAgent.prepare("request", "split", current, raw()))
        assertNull(plan.offer.select(result(null)))
        assertFails { plan.offer.select(result("invented")) }
        val selected = assertNotNull(plan.offer.select(result("video.split.playhead")))
        val receipt = plan.offer.renderedPreview(selected, current, "actual-frame")
        val policy = CraftAutomationPolicy(setOf("timeline.razor", "timeline.trim"))
        assertEquals(selected.edits, plan.offer.reviewedEdits(selected, receipt, current, policy))
        assertTrue(CraftVideoAgent.contextIsCurrent(plan, raw(), current))
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, raw(), current.copy(sessionId = "reopened")))
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, raw(), current.copy(projectId = "other")))
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, raw(), current.copy(engineBuild = "other")))
        assertFalse(CraftVideoAgent.contextIsCurrent(plan, raw(playhead = frame * 31), current))
        assertFails { plan.offer.reviewedEdits(selected, receipt, current.copy(sessionId = "reopened"), policy) }
        assertFails { plan.offer.reviewedEdits(selected.copy(edits = emptyList()), receipt, current, policy) }
    }
}
