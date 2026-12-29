package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class CraftAutomationTest {
    private val registry =
        """[
      {"id":"image.crop","label":"Crop","menu":["Image"],"params":"{x:px}","enabled":true,"disabledReason":null,"journal":true,"previewable":true},
      {"id":"file.save","label":"Save","menu":["File"],"params":"{}","enabled":true,"disabledReason":null,"journal":true,"previewable":true},
      {"id":"image.disabled","label":"Unavailable","menu":[],"params":"{}","enabled":false,"disabledReason":"no layer","journal":true,"previewable":true}
    ]"""
    private val catalog =
        CraftCatalog.read(
            CraftBackend.PHOTO, "build-1", "project", "session-1", "7", "layer-4", registry
        )
    private val policy = CraftAutomationPolicy(setOf("image.crop"))
    private val candidate =
        CraftCandidate(
            "crop-left",
            "Keep the left half",
            listOf(
                CraftProposedEdit(
                    "image.crop",
                    buildJsonObject {
                        put("width", 20)
                        put("height", 40)
                    },
                )
            ),
        )

    private fun offer() =
        CraftOffer.prepare(
            "request",
            "crop left",
            buildJsonObject {},
            catalog,
            policy,
            listOf(candidate),
        )

    private fun result(id: String?) =
        DecisionResult(
            requestId = "request",
            projectId = "project",
            baseRevision = "7",
            backend = DecisionBackendInfo("model", "a".repeat(40), "b".repeat(64), "test", "test"),
            scoreKind = "probability",
            ranked = listOf(DecisionScore(id ?: "keep_current", 1.0)),
            selectedCandidateId = id,
            elapsedMs = 1,
        )

    @Test
    fun registryIsDiscoveryAndRequiresExplicitPolicy() {
        assertEquals(3, catalog.capabilities.size)
        assertEquals("no layer", catalog.capabilities.last().disabledReason)
        assertFails {
            CraftOffer.prepare(
                "r",
                "crop",
                buildJsonObject {},
                catalog,
                CraftAutomationPolicy(emptySet()),
                listOf(candidate),
            )
        }
        val disabled =
            candidate.copy(edits = listOf(CraftProposedEdit("image.disabled", buildJsonObject {})))
        assertFails {
            CraftOffer.prepare(
                "r",
                "test",
                buildJsonObject {},
                catalog,
                CraftAutomationPolicy(setOf("image.disabled")),
                listOf(disabled),
            )
        }
        val save =
            candidate.copy(edits = listOf(CraftProposedEdit("file.save", buildJsonObject {})))
        assertFails {
            CraftOffer.prepare(
                "r",
                "save",
                buildJsonObject {},
                catalog,
                CraftAutomationPolicy(setOf("file.save")),
                listOf(save),
            )
        }
    }

    @Test
    fun modelsCanOnlyChooseOfferedIdsAndReviewIsRevisionBound() {
        val offer = offer()
        assertNull(offer.select(result(null)))
        assertFails { offer.select(result("invented")) }
        val selected = assertNotNull(offer.select(result("crop-left")))
        val receipt = offer.renderedPreview(selected, catalog, "render-1")
        assertEquals(selected.edits, offer.reviewedEdits(selected, receipt, catalog, policy))
        assertFails {
            offer.reviewedEdits(selected, receipt, catalog.copy(revision = "8"), policy)
        }
        assertFails {
            offer.reviewedEdits(selected, receipt, catalog.copy(contextToken = "layer-5"), policy)
        }
        assertFails {
            offer.reviewedEdits(selected, receipt, catalog.copy(engineBuild = "build-2"), policy)
        }
        assertFails {
            offer.reviewedEdits(selected, receipt, catalog.copy(sessionId = "session-2"), policy)
        }
        assertFails {
            offer.renderedPreview(selected, catalog, "")
        }
        assertFails {
            offer.reviewedEdits(selected, receipt, catalog, CraftAutomationPolicy(emptySet()))
        }
    }

    @Test
    fun editedOrMutatedCandidateCannotReuseReview() {
        val params = mutableMapOf<String, JsonElement>("width" to JsonPrimitive(20))
        val source =
            candidate.copy(edits = listOf(CraftProposedEdit("image.crop", JsonObject(params))))
        val offer =
            CraftOffer.prepare(
                "request",
                "crop",
                buildJsonObject {},
                catalog,
                policy,
                listOf(source),
            )
        params["width"] = JsonPrimitive(1)
        val chosen = assertNotNull(offer.select(result("crop-left")))
        assertEquals(20, chosen.edits.single().parameters.getValue("width").jsonPrimitive.int)
        val changed =
            chosen.copy(
                edits =
                    listOf(
                        chosen.edits.single().copy(parameters = buildJsonObject { put("width", 1) })
                    )
            )
        val receipt = offer.renderedPreview(chosen, catalog, "render-1")
        assertFails { offer.reviewedEdits(changed, receipt, catalog, policy) }
    }

    @Test
    fun previewCannotBeReusedAcrossOffersOrRestartedNativeSessions() {
        val first = offer()
        val selected = assertNotNull(first.select(result("crop-left")))
        val receipt = first.renderedPreview(selected, catalog, "render-1")
        val changed =
            candidate.copy(
                edits = listOf(CraftProposedEdit("image.crop", buildJsonObject { put("width", 1) }))
            )
        val second =
            CraftOffer.prepare(
                "request", "crop left", buildJsonObject {}, catalog, policy, listOf(changed)
            )
        val secondSelection = assertNotNull(second.select(result("crop-left")))
        assertFails { second.reviewedEdits(secondSelection, receipt, catalog, policy) }
        assertFails {
            first.renderedPreview(selected, catalog.copy(sessionId = "session-2"), "render-2")
        }
        assertFails {
            first.reviewedEdits(selected, receipt, catalog.copy(sessionId = "session-2"), policy)
        }
        assertFails { catalog.copy(sessionId = "").validate() }
    }

    @Test
    fun nestedInputsAndReturnedRequestCannotMutateTheBoundOffer() {
        val nestedParams = mutableMapOf<String, JsonElement>("width" to JsonPrimitive(20))
        val source =
            candidate.copy(
                edits =
                    listOf(
                        CraftProposedEdit(
                            "image.crop", JsonObject(mapOf("rect" to JsonObject(nestedParams)))
                        )
                    )
            )
        val nestedContext = mutableMapOf<String, JsonElement>("target" to JsonPrimitive("layer-4"))
        val offer =
            CraftOffer.prepare(
                "request",
                "crop",
                JsonObject(mapOf("selection" to JsonObject(nestedContext))),
                catalog,
                policy,
                listOf(source),
            )
        nestedParams["width"] = JsonPrimitive(1)
        nestedContext["target"] = JsonPrimitive("layer-5")
        assertEquals(
            "layer-4",
            offer.request.context.getValue("selection").jsonObject.getValue("target").jsonPrimitive.content,
        )
        (offer.request.candidates as MutableList).clear()
        val selected = assertNotNull(offer.select(result("crop-left")))
        assertEquals(
            20,
            selected.edits.single().parameters.getValue("rect").jsonObject.getValue("width").jsonPrimitive.int,
        )
        val receipt = offer.renderedPreview(selected, catalog, "render-1")
        (selected.edits as MutableList).clear()
        assertFails { offer.reviewedEdits(selected, receipt, catalog, policy) }
    }

    @Test
    fun traceRejectsForeignAndOutOfOrderEventsWithoutAdvancing() {
        val recorder = CraftTraceSequence("session")
        val event =
            CraftTraceEvent(
                sessionId = "session",
                sequence = 0,
                timestampMs = 10,
                backend = "photo",
                engineBuild = "build",
                projectId = "project",
                beforeRevision = "7",
                contextToken = "layer",
                phase = CraftTracePhase.DRAFT_CHANGED,
                origin = CraftTraceOrigin.USER,
                commandId = "image.crop",
                details = buildJsonObject { put("width", 20) },
            )
        assertFails { recorder.accept(event.copy(sequence = 1)) }
        assertFails { recorder.accept(event.copy(sessionId = "other")) }
        assertTrue(recorder.accept(event).contains("image.crop"))
        assertFails { recorder.accept(event) }
        assertTrue(
            recorder
                .accept(event.copy(sequence = 1, phase = CraftTracePhase.CANCELLED))
                .contains("CANCELLED")
        )
    }
}
