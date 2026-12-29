package dev.hearth.core.automation

import kotlin.test.*
import kotlinx.serialization.json.*

class WorkshopToolRegistryTest {
    private val context = buildJsonObject {
        put("editor", "VIDEO")
        put("width", 720)
        put("name", "private-name")
        putJsonObject("_tools") {
            put("target", "private-target")
            putJsonArray("recipes") { add("black_white") }
            putJsonArray("choices") {
                addJsonObject {
                    put("group", "motion")
                    put("id", "camera_move.push")
                    put("family", "camera_move")
                    put("label", "Slow push")
                }
            }
        }
    }
    private val empty = buildJsonObject {}
    private val server = WorkshopMcpServer(WorkshopToolset(false, context))
    private val initialize = buildJsonObject {
        put("protocolVersion", "future-version")
        put("capabilities", empty)
        putJsonObject("clientInfo") { put("name", "Tests"); put("version", "1") }
    }

    private fun message(method: String, params: JsonObject = empty, id: JsonPrimitive? = JsonPrimitive(1)) =
        buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            put("params", params)
        }

    private fun start() {
        val version = server.receive(message("initialize", initialize))!!.getValue("result").jsonObject
        assertEquals(JsonPrimitive("2025-06-18"), version["protocolVersion"])
        assertNotNull(version.getValue("capabilities").jsonObject["tools"])
        assertNull(server.receive(message("notifications/initialized", id = null)))
    }

    private fun assertError(request: JsonObject, code: Int) {
        val reply = assertNotNull(server.receive(request))
        assertEquals(JsonPrimitive(code), reply.getValue("error").jsonObject["code"])
        assertNull(reply["result"])
    }

    @Test fun initializationIsRequiredAndNotificationsDoNotExecuteTools() {
        assertNull(server.receive(message("notifications/initialized", id = null)))
        assertError(message("tools/list"), -32002)
        assertError(message("initialize"), -32602)
        start()
        assertError(message("initialize", initialize), -32600)
        assertError(message("unknown"), -32601)
        assertError(message("tools/list", id = JsonPrimitive(true)), -32600)
        val call = buildJsonObject { put("name", "inspect_project") }
        assertNull(server.receive(message("tools/call", call, id = null)) { fail("Notification created a card") })
        val id = JsonPrimitive("provider-abc")
        val reply = assertNotNull(server.receive(message("tools/call", call, id)))
        assertEquals(id, reply["id"])
        assertFalse("private-" in reply.toString())
        val result = reply.getValue("result").jsonObject
        val output = result.getValue("structuredContent").jsonObject
        assertEquals(setOf("width", "editor"), output.keys)
        assertEquals(output.toString(), result.getValue("content").jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test fun unknownToolsAndBadArgumentsAreDistinctFromAnInvalidRecipe() {
        start()
        assertError(message("tools/call", buildJsonObject { put("name", "apply") }), -32602)
        assertError(message("tools/call", buildJsonObject {
            put("name", "list_edits")
            put("arguments", "bad")
        }), -32602)
        val invalid = message("tools/call", buildJsonObject { put("name", "preview_recipe") })
        val result = server.receive(invalid) { fail("Invalid recipe produced a preview") }!!
            .getValue("result").jsonObject
        assertEquals(JsonPrimitive(true), result["isError"])
        assertTrue("error" in result.getValue("structuredContent").jsonObject)
    }

    @Test fun providerSchemaComesFromTheLiveMcpCatalog() {
        start()
        val descriptors = server.receive(message("tools/list"))!!.getValue("result").jsonObject.getValue("tools").jsonArray
        val registry = WorkshopToolRegistry(false, context)
        val functions = registry.tools.map { it.jsonObject.getValue("function").jsonObject }
        assertEquals(descriptors.size, functions.size)
        for ((descriptor, function) in descriptors.zip(functions)) {
            assertEquals(descriptor.jsonObject["name"], function["name"])
            assertEquals(descriptor.jsonObject["inputSchema"], function["parameters"])
            assertEquals(descriptor.jsonObject["description"], function["description"])
        }
        assertTrue(functions.any { it["name"] == JsonPrimitive("preview_native") })
        val noMenu = WorkshopToolRegistry(false, empty)
        assertFalse(noMenu.tools.any { it.jsonObject["function"]!!.jsonObject["name"] == JsonPrimitive("preview_native") })
        assertTrue("error" in noMenu.call("preview_native", empty))
        assertNull(noMenu.offer("apply", empty))
    }

    @Test fun nativePreviewDetailsStayLocalAndDoNotCarryIntoLaterCalls() {
        val registry = WorkshopToolRegistry(false, context)
        val arguments = buildJsonObject {
            put("title", "Zoom")
            putJsonArray("choices") { addJsonObject { put("id", "camera_move.push") } }
        }
        val response = registry.dispatch("preview_native", arguments)
        val card = assertIs<WorkshopCard.Native>(response.card)
        assertEquals("private-target", card.target)
        assertEquals("Slow push", card.choices.single().label)
        assertEquals(buildJsonObject { put("review_required", true) }, response.output)
        assertNull(registry.dispatch("inspect_project", empty).card)
        assertFalse("private-" in registry.tools.toString())
        assertFalse("private-" in registry.call("list_presets", empty).toString())
    }
}
