package dev.hearth.core.automation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DecisionSnapshotTest {
    @Test fun snapshotsDetachCandidatesAndNestedJsonFromCallerOwnedCollections() {
        val child = mutableMapOf<String, JsonElement>("width" to JsonPrimitive(10))
        val array = mutableListOf<JsonElement>(JsonObject(child))
        val root = mutableMapOf<String, JsonElement>("frames" to JsonArray(array))
        val options = mutableListOf(DecisionCandidate("keep_current", "Keep"), DecisionCandidate("crop", "Crop"))
        val request = DecisionRequest(requestId = "r", projectId = "p", baseRevision = "4",
            instruction = "crop", context = JsonObject(root), candidates = options)
        val snapshot = DecisionProtocol.snapshot(request)
        child["width"] = JsonPrimitive(999)
        array.add(JsonPrimitive("injected"))
        root["secret"] = JsonPrimitive("private")
        options[1] = DecisionCandidate("invented", "Different")

        val frames = snapshot.context.getValue("frames").jsonArray
        assertEquals(1, frames.size)
        assertEquals("10", frames.single().jsonObject.getValue("width").jsonPrimitive.content)
        assertFalse(snapshot.context.containsKey("secret"))
        assertEquals(listOf("keep_current", "crop"), snapshot.candidates.map { it.id })
        val result = DecisionResult(requestId = "r", projectId = "p", baseRevision = "4",
            backend = DecisionBackendInfo("model", "a".repeat(40), "b".repeat(64), "test", "test"),
            scoreKind = "probability", ranked = listOf(DecisionScore("crop", 1.0)),
            selectedCandidateId = "crop", elapsedMs = 1)
        assertEquals(result, DecisionProtocol.validate(result, snapshot))
        assertFails { DecisionProtocol.validate(result, request) }
    }

    @Test fun malformedOrOversizedRequestsNeverBecomeSnapshots() {
        val invalid = DecisionRequest(requestId = "", projectId = "p", baseRevision = "4",
            instruction = "crop", context = JsonObject(emptyMap()), candidates = listOf(
                DecisionCandidate("keep_current", "Keep"), DecisionCandidate("crop", "Crop")))
        assertFails { DecisionProtocol.snapshot(invalid) }
        assertFails { DecisionProtocol.snapshot(invalid.copy(requestId = "r", candidates = listOf(
            DecisionCandidate("keep_current", "Keep"), DecisionCandidate("keep_current", "Duplicate")))) }
    }
}
