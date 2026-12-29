package com.sal7one.heartheditor

import dev.hearth.core.automation.*
import dev.hearth.core.model.CraftRecipeTool
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Tests the production payload and dispatcher without keys, HTTP, or Android services. */
class CloudWorkshopTurnTest {
    private val deepSeek = WorkshopCloudModel.deepSeekDefaults.first()
    private val router = WorkshopCloudModel(WorkshopProvider.OPENROUTER, "test", "Test", true)
    private val empty = JsonObject(emptyMap())
    private val prompt = listOf(WorkshopMessage(1, WorkshopAuthor.USER, "Make it monochrome", deepSeek.provider))
    private val mono = """{"title":"Monochrome","steps":[{"tool":"black_white"}]}"""

    private fun call(id: String, name: String, arguments: String = "{}") = buildJsonObject {
        put("id", id)
        put("type", "function")
        put("private_extension", "ignored-field")
        putJsonObject("function") {
            put("name", name)
            put("arguments", arguments)
        }
    }

    private fun answer(vararg calls: JsonObject, text: String = "") = buildJsonObject {
        putJsonArray("choices") {
            addJsonObject {
                put("finish_reason", if (calls.isEmpty()) "stop" else "tool_calls")
                putJsonObject("message") {
                    put("role", "assistant")
                    put("reasoning_content", "private reasoning")
                    put("content", text)
                    if (calls.isNotEmpty()) put("tool_calls", JsonArray(calls.toList()))
                }
            }
        }
    }.toString()

    private fun JsonObject.toolNames() = getValue("tools").jsonArray.map {
        it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
    }

    private fun JsonObject.lastResults(count: Int) = getValue("messages").jsonArray.takeLast(count).map {
        Json.parseToJsonElement(it.jsonObject.getValue("content").jsonPrimitive.content).jsonObject
    }

    @Test fun parallelEditsKeepOrderAndReturnOneValidatedRecipeInOneRound() = runBlocking {
        var requests = 0
        val reply = CloudWorkshopTurn(deepSeek, false, empty).reply(prompt) {
            requests++
            answer(
                call("a", "preview_recipe", mono),
                call("b", "preview_recipe",
                    """{"title":"Lift shadows","steps":[{"tool":"brightness","amount":12,"from_seconds":1.5}]}""")
            )
        }
        assertEquals(1, requests)
        val card = reply.cards.single() as WorkshopCard.Workflow
        assertEquals("Monochrome · Lift shadows", card.title)
        val steps = card.recipe!!.steps
        assertEquals(listOf(CraftRecipeTool.VIDEO_MONO, CraftRecipeTool.VIDEO_BRIGHTNESS), steps.map { it.tool })
        assertEquals(381_024_000_000L, steps.last().range!!.from)
    }

    @Test fun parallelPreviewsDoNotBypassRecipeOrStandaloneRestrictions() = runBlocking {
        val context = buildJsonObject {
            putJsonObject("_tools") {
                put("target", "local-session")
                putJsonArray("choices") {
                    addJsonObject { put("id", "m"); put("family", "motion"); put("label", "Zoom"); put("group", "Motion") }
                    addJsonObject { put("id", "f"); put("family", "fade"); put("label", "Fade"); put("group", "Fade") }
                    addJsonObject {
                        put("id", "s"); put("family", "speed"); put("label", "Ramp")
                        put("group", "Speed"); put("standalone", true)
                    }
                }
            }
        }
        fun preview(id: String) = call(id, "preview_native", """{"title":"Style","choices":[{"id":"$id"}]}""")
        var requests = 0
        val reply = CloudWorkshopTurn(deepSeek, false, context).reply(prompt) { request ->
            assertFalse("local-session" in request.toString())
            if (++requests > 1) assertTrue(request.lastResults(2).all { "error" in it })
            when (requests) {
                1 -> answer(call("first", "preview_recipe", mono), call("second", "preview_recipe", mono))
                2 -> answer(preview("m"), preview("s"))
                else -> answer(preview("m"), preview("f"))
            }
        }
        assertEquals(3, requests)
        val native = reply.cards.single() as WorkshopCard.Native
        assertEquals("local-session", native.target)
        assertEquals(listOf("m", "f"), native.choices.map { it.id })
    }

    @Test fun parallelDiscoveryUsesNewSelectionEvenWhenReadsAreListedFirst() = runBlocking {
        val ref = WorkshopClip("private-id", "V2.1", 0, 254_016_000_000, false, true)
        fun snapshot(selected: Boolean) = buildJsonObject {
            putJsonArray("clips") { add(ref.copy(selected = selected).publicFacts()) }
            putJsonObject("_tools") {
                putJsonArray("recipes") { add(if (selected) "black_white" else "contrast") }
            }
        }
        var focusCount = 0
        val turn = CloudWorkshopTurn(deepSeek, false, snapshot(false), focus = {
            assertEquals("V2.1", it)
            focusCount++
            snapshot(true)
        })
        var round = 0
        val reply = turn.reply(prompt) { request ->
            assertFalse("private-id" in request.toString())
            val choose = call("f", "select_clip", """{"ref":"V2.1"}""")
            when (++round) {
                1 -> answer(choose, call("unsafe", "preview_recipe", mono))
                2 -> {
                    assertEquals(0, focusCount)
                    assertTrue("select_clip" in request.toolNames())
                    assertTrue(request.lastResults(2).all { "error" in it })
                    answer(call("i", "inspect_project"), call("e", "list_edits"), choose)
                }
                else -> {
                    assertEquals(1, focusCount)
                    assertFalse("select_clip" in request.toolNames())
                    val results = request.lastResults(3)
                    val clip = results[0].getValue("clips").jsonArray.single().jsonObject
                    assertTrue(clip.getValue("selected").jsonPrimitive.boolean)
                    assertTrue("black_white" in results[1].toString())
                    assertFalse("contrast" in results[1].toString())
                    assertEquals("V2.1", results[2].getValue("selected").jsonPrimitive.content)
                    answer(call("ok", "preview_recipe", mono))
                }
            }
        }
        assertEquals(3, round)
        assertTrue(reply.cards.single() is WorkshopCard.Workflow)
    }

    @Test fun providerArgumentVariantsAreNormalizedAndLastRoundOffersOnlyTerminalTools() = runBlocking {
        val bareObject = call("read", "inspect_project").let { raw ->
            val fn = raw.getValue("function").jsonObject
            JsonObject(raw + ("function" to JsonObject(fn + ("arguments" to empty))))
        }
        var round = 0
        val reply = CloudWorkshopTurn(router, true, empty).reply(emptyList()) { request ->
            when (++round) {
                1 -> answer(bareObject, call("list", "list_edits", ""))
                2 -> {
                    val assistant = request.getValue("messages").jsonArray.dropLast(2).last().jsonObject
                    assistant.getValue("tool_calls").jsonArray.forEach {
                        val args = it.jsonObject.getValue("function").jsonObject.getValue("arguments").jsonPrimitive
                        assertTrue(args.isString)
                        assertEquals("{}", args.content)
                    }
                    assertTrue(request.lastResults(2).none { "error" in it })
                    answer(call("templates", "list_templates"))
                }
                3 -> answer(call("check", "check_recipe", mono))
                else -> {
                    val tools = request.toolNames()
                    assertFalse("inspect_project" in tools)
                    assertFalse("list_templates" in tools)
                    assertFalse("check_recipe" in tools)
                    assertTrue("preview_recipe" in tools)
                    answer(call("review", "preview_recipe", mono))
                }
            }
        }
        assertEquals(4, round)
        assertTrue(reply.cards.single() is WorkshopCard.Workflow)
    }

    private fun liveContext(busy: Boolean = false) = buildJsonObject {
        putJsonObject("_tools") {
            put("target", "private-menu")
            put("handoffTarget", "private-session")
            put("curveEligible", true)
            putJsonArray("effects") {
                addJsonObject { put("kind", "private_glow"); put("label", "Glow") }
                addJsonObject { put("kind", "private_split"); put("label", "Split") }
            }
            putJsonArray("choices") {
                addJsonObject {
                    put("id", "zoom"); put("family", "motion"); put("label", "Slow zoom"); put("group", "Motion")
                }
            }
        }
        put("durationSeconds", 3.0)
        put("nativeReady", true)
        put("busy", busy)
        listOf("playing", "previewBusy", "hasDraft", "pendingReview").forEach { put(it, false) }
    }

    private fun JsonObject.properties(name: String) = getValue("tools").jsonArray
        .map { it.jsonObject.getValue("function").jsonObject }
        .single { it["name"] == JsonPrimitive(name) }
        .getValue("parameters").jsonObject.getValue("properties").jsonObject

    @Test fun deepSeekCanCombineCompatibleEditsAndOneRequestedExportInOrder() = runBlocking {
        val line = prompt.single().copy(text = "Make it monochrome, lift the brightness and export in 1080p")
        val reply = CloudWorkshopTurn(deepSeek, false, liveContext()).reply(listOf(line)) { body ->
            assertFalse("private" in body.toString())
            answer(
                call("mono", "preview_recipe", mono),
                call("lift", "preview_recipe", """{"title":"Brighter","steps":[{"tool":"brightness","amount":10}]}"""),
                call("save", "prepare_export", """{"format":"full_hd"}"""),
                text = "Saved your video!",
            )
        }
        assertEquals("", reply.text)
        val edit = reply.cards.first() as WorkshopCard.Workflow
        assertEquals(listOf(CraftRecipeTool.VIDEO_MONO, CraftRecipeTool.VIDEO_BRIGHTNESS),
            edit.recipe!!.steps.map { it.tool })
        val export = reply.cards.last() as WorkshopCard.Export
        assertEquals("full_hd", export.format)
        assertEquals("private-session", export.target)
    }

    @Test fun singleFunctionRoutersCanPreviewThenPlayWithTwoVerifiedBindings() = runBlocking {
        val line = WorkshopMessage(1, WorkshopAuthor.USER, "Add a slow zoom then play it", router.provider)
        val seen = mutableListOf<String>()
        val turn = CloudWorkshopTurn(router, false, liveContext(), onTools = { seen.addAll(it) })
        val reply = turn.reply(listOf(line)) { body ->
            assertFalse("private" in body.toString())
            val fields = body.properties("preview_native").getValue("then").jsonObject
                .getValue("properties").jsonObject
            assertEquals(setOf("seconds", "play", "format"), fields.keys)
            assertEquals(3.0, fields.getValue("seconds").jsonObject.getValue("exclusiveMaximum").jsonPrimitive.double, 0.0)
            assertFalse("then" in body.properties("check_recipe"))
            answer(call("plan", "preview_native",
                """{"title":"Zoom","choices":[{"id":"zoom"}],"then":{"seconds":0,"play":true}}"""))
        }
        assertEquals(listOf("preview_native", "review_playback"), seen)
        assertEquals("private-menu", (reply.cards.first() as WorkshopCard.Native).target)
        val play = reply.cards.last() as WorkshopCard.Playback
        assertEquals("private-session", play.target)
        assertTrue(play.play)
    }

    @Test fun invalidContinuationsRetryWithOneWireResultAndNoPartialOffer() = runBlocking {
        var round = 0
        val reply = CloudWorkshopTurn(deepSeek, false, liveContext()).reply(prompt) { body ->
            if (round > 0) {
                assertTrue("error" in body.lastResults(1).single())
                val (assistant, tool) = body.getValue("messages").jsonArray.takeLast(2).map { it.jsonObject }
                val wire = assistant.getValue("tool_calls").jsonArray.single().jsonObject
                assertEquals(wire["id"], tool["tool_call_id"])
                assertTrue("then" in wire.toString())
            }
            val next = when (++round) {
                1 -> """{"format":"full_hd","path":"bad"}"""
                2 -> """{"seconds":3,"play":true}"""
                3 -> """{"format":"full_hd","seconds":0,"play":true}"""
                else -> """{"format":"share"}"""
            }
            answer(call("plan-$round", "preview_recipe", mono.dropLast(1) + ""","then":$next}"""))
        }
        assertEquals(4, round)
        assertTrue(reply.cards.first() is WorkshopCard.Workflow)
        assertEquals("share", (reply.cards.last() as WorkshopCard.Export).format)
    }

    @Test fun reverseOrderMultipleDeliveriesAndDuplicateEditsNeverOfferPartialActions() = runBlocking {
        val edit = call("edit", "preview_recipe", mono)
        val play = call("play", "review_playback", """{"seconds":0,"play":true}""")
        val export = call("save", "prepare_export", """{"format":"share"}""")
        var round = 0
        val reply = CloudWorkshopTurn(deepSeek, false, liveContext()).reply(prompt) { body ->
            if (round > 0) assertTrue(body.lastResults(if (round == 1) 2 else 3).all { "error" in it })
            when (++round) {
                1 -> answer(export, edit)
                2 -> answer(edit, play, export)
                3 -> answer(edit, call("duplicate", "preview_recipe", mono), export)
                else -> answer(edit, play)
            }
        }
        assertEquals(4, round)
        assertTrue(reply.cards.last() is WorkshopCard.Playback)
    }

    @Test fun unavailableHandoffsAreNeitherAdvertisedNorAcceptedInline() = runBlocking {
        var count = 0
        val reply = CloudWorkshopTurn(deepSeek, false, liveContext(busy = true)).reply(prompt) { body ->
            assertFalse("then" in body.properties("preview_recipe"))
            if (++count == 1) answer(call("fake", "preview_recipe", mono.dropLast(1) + ""","then":{"format":"share"}}"""))
            else {
                assertTrue("error" in body.lastResults(1).single())
                answer(text = "Wait for the current operation to finish.")
            }
        }
        assertTrue(reply.cards.isEmpty())
    }

    @Test fun timelineOperationsChainAndKeepLocalReceiptsOutOfFollowUps() = runBlocking {
        val turn = CloudWorkshopTurn(router, false, liveContext())
        val line = WorkshopMessage(1, WorkshopAuthor.USER, "Make the middle faster then show me", router.provider)
        val ramp = turn.reply(listOf(line)) { body ->
            assertTrue("then" in body.properties("continuous_speed_ramp"))
            answer(call("ramp", "continuous_speed_ramp", """{"curve":"pulse","strength":60}"""),
                call("play", "review_playback", """{"seconds":0,"play":true}"""))
        }
        assertEquals(60, (ramp.cards.first() as WorkshopCard.TimelineOp).strength)
        assertTrue(ramp.cards.last() is WorkshopCard.Playback)
        val reorder = turn.reply(listOf(line.copy(text = "Move split before glow and export in 1080p"))) { body ->
            assertTrue("then" in body.properties("reorder_effect"))
            answer(call("reorder", "reorder_effect", """{"from":2,"to":1,"then":{"format":"full_hd"}}"""))
        }
        val op = reorder.cards.first() as WorkshopCard.TimelineOp
        assertEquals(1, op.from)
        assertEquals(0, op.to)
        assertTrue(reorder.cards.last() is WorkshopCard.Export)
        val history = listOf(line, WorkshopMessage(2, WorkshopAuthor.OPENROUTER, "", router.provider, ramp.cards),
            WorkshopMessage(3, WorkshopAuthor.OPENROUTER, "", router.provider, reorder.cards),
            line.copy(id = 4, text = "What was the plan?"))
        turn.reply(history) { body ->
            assertFalse("private" in body.toString())
            val events = body.getValue("messages").jsonArray.drop(1).toString()
            assertTrue("continuous_speed_ramp" in events && "reorder_effect" in events)
            assertFalse("applied_in_history" in events)
            answer(text = "You can review the proposed changes.")
        }
        Unit
    }

    @Test fun playbackAndExportAreIndependentReviewOffersWithPrivateLocalBindings() = runBlocking {
        val context = buildJsonObject {
            putJsonObject("_tools") { put("target", "private-receipt") }
            put("nativeReady", true)
            put("playing", false)
            put("durationSeconds", 3.0)
            listOf("busy", "previewBusy", "hasDraft", "pendingReview").forEach { put(it, false) }
        }
        val playback = call("p", "review_playback", """{"seconds":1.5,"play":true}""")
        val export = call("e", "prepare_export", """{"format":"full_hd"}""")
        val turn = CloudWorkshopTurn(deepSeek, false, context)
        var count = 0
        val play = turn.reply(prompt) { body ->
            assertFalse("private-receipt" in body.toString())
            if (++count == 1) answer(playback, export)
            else {
                assertTrue(body.lastResults(2).all { "error" in it })
                answer(playback)
            }
        }
        assertEquals(2, count)
        assertEquals("private-receipt", (play.cards.single() as WorkshopCard.Playback).target)
        val delivery = turn.reply(prompt) { answer(export) }
        assertEquals("full_hd", (delivery.cards.single() as WorkshopCard.Export).format)
        val chat = prompt + listOf(
            WorkshopMessage(2, WorkshopAuthor.DEEPSEEK, "", deepSeek.provider, cards = play.cards),
            WorkshopMessage(3, WorkshopAuthor.DEEPSEEK, "", deepSeek.provider, cards = delivery.cards),
            WorkshopMessage(4, WorkshopAuthor.USER, "What next?", deepSeek.provider),
        )
        turn.reply(chat) { body ->
            assertFalse("private-receipt" in body.toString())
            val messages = body.getValue("messages").jsonArray.drop(1).toString()
            assertTrue("review_playback" in messages && "prepare_export" in messages)
            assertTrue("offered_for_review" in messages)
            assertFalse("applied_in_history" in messages)
            answer(text = "Check the settings")
        }
        Unit
    }

    @Test fun focusingAnEditableClipRefreshesTheToolsBeforePreview() = runBlocking {
        val ref = WorkshopClip("private-id", "V2.1", 0, 254016000000, false, true)
        val context = buildJsonObject {
            putJsonArray("clips") { add(ref.publicFacts()); add(ref.copy(ref = "A1.1", editable = false).publicFacts()) }
            putJsonObject("_tools") { putJsonArray("recipes") {} }
        }
        var focused = 0
        val turn = CloudWorkshopTurn(router, false, context, focus = {
            assertEquals("V2.1", it)
            focused++
            buildJsonObject { putJsonObject("_tools") { putJsonArray("recipes") { add("black_white") } } }
        })
        var round = 0
        val reply = turn.reply(listOf(WorkshopMessage(1, WorkshopAuthor.USER, "Grade V2", router.provider))) { body ->
            assertFalse("private-id" in body.toString())
            val last = body.getValue("messages").jsonArray.last().toString()
            when (++round) {
                1 -> answer(call("1", "select_clip", """{"ref":"A1.1"}"""))
                2 -> {
                    assertTrue("error" in last)
                    answer(call("2", "select_clip", """{"ref":"V2.1"}"""))
                }
                else -> {
                    assertTrue("black_white" in last)
                    answer(call("3", "preview_recipe", mono))
                }
            }
        }
        assertEquals(1, focused)
        assertTrue(reply.cards.single() is WorkshopCard.Workflow)
    }

    @Test fun parallelToolResultsMatchCallsAndStayWithinThisTurn() = runBlocking {
        val requests = mutableListOf<JsonObject>()
        val reply = CloudWorkshopTurn(deepSeek, true, empty).reply(prompt) { payload ->
            requests.add(payload)
            if (requests.size == 1)
                answer(call("a", "inspect_project"), call("b", "list_edits"), text = "Checking")
            else answer(call("c", "preview_recipe", mono), text = "Try this")
        }
        assertEquals(2, requests.size)
        val first = requests.first()
        assertEquals(deepSeek.id, first["model"]?.jsonPrimitive?.content)
        assertEquals("disabled", first.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals(2, first.getValue("messages").jsonArray.size)
        val names = first.getValue("tools").jsonArray.map {
            it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
        }
        assertTrue(names.containsAll(listOf("show_ui", "inspect_project", "list_edits", "preview_recipe")))
        val second = requests.last()
        val history = second.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool", "tool"),
            history.map { it.getValue("role").jsonPrimitive.content })
        assertEquals(listOf("a", "b"), history.takeLast(2).map { it.getValue("tool_call_id").jsonPrimitive.content })
        assertFalse(second.toString().contains("private reasoning"))
        assertFalse(second.toString().contains("ignored-field"))
        assertEquals("Try this", reply.text)
        val card = reply.cards.single() as WorkshopCard.Workflow
        assertEquals(CraftRecipeTool.PHOTO_MONO, card.recipe!!.steps.single().tool)
    }

    @Test fun invalidCallsCanBeRepairedWithoutShowingPartialEdits() = runBlocking {
        var count = 0
        val reply = CloudWorkshopTurn(deepSeek, false, empty).reply(prompt) { body ->
            if (++count == 1) {
                answer(call("bad", "inspect_project", "{"), call("unknown", "save_project"),
                    call("partial", "preview_recipe", mono))
            } else {
                val results = body.getValue("messages").jsonArray.takeLast(3)
                for (result in results)
                    assertTrue(result.jsonObject.getValue("content").jsonPrimitive.content.contains("error"))
                answer(call("ok", "show_ui",
                    """{"template":"edit_workflow","data":$mono,"fallback":"Monochrome"}"""))
            }
        }
        assertEquals(2, count)
        assertEquals(CraftRecipeTool.VIDEO_MONO,
            (reply.cards.single() as WorkshopCard.Workflow).recipe!!.steps.single().tool)
    }

    @Test fun openRouterOffersRetainMenusAndProviderBoundaries() = runBlocking {
        val chat = prompt + listOf(
            WorkshopMessage(2, WorkshopAuthor.USER, "Help", router.provider),
            WorkshopMessage(3, WorkshopAuthor.LOCAL_MODEL, "Local edit", WorkshopProvider.LOCAL),
            WorkshopMessage(4, WorkshopAuthor.OPENROUTER, "", router.provider,
                cards = listOf(WorkshopCard.Launch("Private script", BragStory(List(5) { "private line" }, "polished")))),
            WorkshopMessage(5, WorkshopAuthor.OPENROUTER, "", router.provider,
                cards = listOf(WorkshopCard.Native("Gentle pan", false, "local-target", emptyList()))),
            WorkshopMessage(6, WorkshopAuthor.USER, "What next?", router.provider),
        )
        val reply = CloudWorkshopTurn(router, false, empty).reply(chat) { body ->
            assertFalse(body.containsKey("thinking"))
            assertTrue(body.getValue("provider").jsonObject.getValue("require_parameters").jsonPrimitive.boolean)
            val sent = body.getValue("messages").jsonArray.drop(1).toString()
            assertFalse(sent.contains("Make it monochrome"))
            assertFalse(sent.contains("Local edit"))
            assertFalse(sent.contains("private line"))
            assertFalse(sent.contains("local-target"))
            assertTrue(sent.contains("Gentle pan"))
            assertTrue(sent.contains("offered_for_review"))
            answer(call("menu", "show_ui",
                """{"template":"choice_menu","data":{"title":"Style","options":[{"label":"A","reply":"Warm"},{"label":"B","reply":"Cool"}]},"fallback":"Choose a style"}"""))
        }
        assertEquals(2, (reply.cards.single() as WorkshopCard.Choices).options.size)
    }

    @Test fun acceptedCopyContinuesOnlyItsOwnProviderConversationWithoutLocalDetails() = runBlocking {
        val receipt = WorkshopMessage(
            2, WorkshopAuthor.HEARTH, "private-project", deepSeek.provider,
            applied = WorkshopAppliedEdit(100, listOf(WorkshopAppliedStep("private-effect", true))),
        )
        val chat = prompt + listOf(
            receipt,
            receipt.copy(id = 3, provider = router.provider),
            receipt.copy(id = 4, applied = receipt.applied!!.copy(cardMessageId = 9, cardIndex = 0)),
            receipt.copy(id = 5, cards = listOf(WorkshopCard.Request("private-card", "private-request"))),
            receipt.copy(id = 6, applied = null),
            WorkshopMessage(7, WorkshopAuthor.USER, "Now export it", deepSeek.provider),
        )
        CloudWorkshopTurn(deepSeek, false, liveContext()).reply(chat) { body ->
            val messages = body.getValue("messages").jsonArray.drop(1).map { it.jsonObject }
            assertEquals(listOf("user", "assistant", "user"), messages.map { it.getValue("role").jsonPrimitive.content })
            assertEquals("""{"event":"applied_in_history"}""", messages[1].getValue("content").jsonPrimitive.content)
            assertFalse("private" in body.toString())
            answer(call("export", "prepare_export", """{"format":"share"}"""))
        }
        Unit
    }

    @Test fun followUpKeepsLocallyEditedWordsPrivate() = runBlocking {
        val chat = prompt + listOf(
            WorkshopMessage(2, WorkshopAuthor.DEEPSEEK, "", deepSeek.provider,
                cards = listOf(WorkshopCard.Photo("Offer", true, WorkshopCrop.KEEP))),
            WorkshopMessage(3, WorkshopAuthor.HEARTH, "", applied = WorkshopAppliedEdit(
                100, listOf(WorkshopAppliedStep("Private local title", true)), cardMessageId = 2, cardIndex = 0)),
            WorkshopMessage(4, WorkshopAuthor.USER, "Next step?", deepSeek.provider),
        )
        CloudWorkshopTurn(deepSeek, true, empty).reply(chat) { request ->
            assertFalse(request.toString().contains("Private local title"))
            assertTrue(request.toString().contains("applied_in_history"))
            answer(text = "Try a crop")
        }
        Unit
    }

    @Test fun textOnlyProvidersCannotInjectToolCalls() = runBlocking {
        val turn = CloudWorkshopTurn(router.copy(genUi = false), true, empty)
        val reply = turn.reply(emptyList()) { body ->
            assertFalse(body.containsKey("tools"))
            assertFalse(body.containsKey("tool_choice"))
            answer(text = "Use Crop")
        }
        assertEquals(WorkshopReply("Use Crop", emptyList()), reply)
        val invalid = runCatching { turn.reply(emptyList()) { answer(call("1", "preview_recipe", mono)) } }
        assertTrue(invalid.exceptionOrNull() is IllegalStateException)
    }

    @Test fun invalidEnvelopesNeverGetReplayedOrExposeTheRawResponse() = runBlocking {
        for (response in listOf(
            "invalid-private-response", answer(call("", "inspect_project")),
            answer(call("same", "list_edits"), call("same", "inspect_project")),
            answer(call("too-big", "preview_recipe", "界".repeat(6000))),
            answer(*Array(5) { call("$it", "inspect_project") }),
            answer(call("x", "preview_recipe", mono)).replace("\"finish_reason\":\"tool_calls\"", "\"finish_reason\":\"length\""),
        )) {
            var count = 0
            val failure = runCatching {
                CloudWorkshopTurn(deepSeek, true, empty).reply(prompt) { count++; response }
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertFalse(failure!!.message.orEmpty().contains("private"))
            assertEquals(1, count)
        }
    }

    @Test fun toolRoundsAreBoundedAndStopOnCancellation() = runBlocking {
        val turn = CloudWorkshopTurn(deepSeek, true, empty)
        var count = 0
        val failed = runCatching {
            turn.reply(prompt) { answer(call((++count).toString(), "inspect_project")) }
        }
        assertTrue(failed.exceptionOrNull() is IllegalStateException)
        assertEquals(4, count)
        count = 0
        val job = launch {
            turn.reply(prompt) {
                count++
                cancel()
                answer(call("x", "inspect_project"))
            }
            fail("Cancelled requests must not return a preview")
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, count)
    }
}
