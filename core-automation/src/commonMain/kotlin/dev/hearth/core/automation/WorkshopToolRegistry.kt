package dev.hearth.core.automation

import kotlinx.serialization.json.*

private const val MCP_VERSION = "2025-06-18"
private val emptyObject = buildJsonObject {}

private fun JsonObject.string(key: String) =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

/**
 * In-process MCP session for one project snapshot. Only JSON results cross this boundary.
 * The app receives preview cards via a separate local callback, never in the MCP response.
 */
internal class WorkshopMcpServer(private val tools: WorkshopToolset) {
    private enum class Phase { NEW, NEGOTIATED, READY }
    private var phase = Phase.NEW

    fun receive(request: JsonObject, onPreview: (WorkshopCard) -> Unit = {}): JsonObject? {
        val id = (request["id"] as? JsonPrimitive)?.takeIf { it.isString || it.longOrNull != null }
        fun reply(key: String, body: JsonObject) = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id ?: JsonNull)
            put(key, body)
        }
        fun failure(code: Int, message: String) = reply("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
        val method = request.string("method")
        if (request.string("jsonrpc") != "2.0" || method == null || ("id" in request && id == null))
            return failure(-32600, "Invalid request.")
        if (id == null) {
            if (phase == Phase.NEGOTIATED && method == "notifications/initialized" &&
                ("params" !in request || request["params"] is JsonObject)) phase = Phase.READY
            return null
        }
        val params = (request["params"] ?: emptyObject) as? JsonObject
            ?: return failure(-32602, "Expected object parameters.")
        if (method == "ping") return reply("result", emptyObject)
        if (method == "initialize") {
            if (phase != Phase.NEW) return failure(-32600, "Session already initialized.")
            val client = params["clientInfo"] as? JsonObject
            if (params.string("protocolVersion") == null || params["capabilities"] !is JsonObject ||
                client == null || client.string("name") == null || client.string("version") == null)
                return failure(-32602, "Supply a protocol version, capabilities and client information.")
            phase = Phase.NEGOTIATED
            return reply("result", buildJsonObject {
                put("protocolVersion", MCP_VERSION)
                putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
                putJsonObject("serverInfo") { put("name", "Hearth"); put("version", "1") }
            })
        }
        if (phase != Phase.READY) return failure(-32002, "Initialize the session first.")
        if (method == "tools/list") {
            if ("cursor" in params) return failure(-32602, "The complete catalog fits in one page.")
            return reply("result", buildJsonObject { put("tools", tools.descriptors) })
        }
        if (method != "tools/call") return failure(-32601, "Method not found.")
        val name = params.string("name")
        if (name == null || tools.descriptors.none { it.jsonObject.string("name") == name })
            return failure(-32602, "Unknown or unavailable tool. Call list_edits.")
        val arguments = (params["arguments"] ?: emptyObject) as? JsonObject
            ?: return failure(-32602, "Expected a tool argument object.")
        val result = tools.execute(name, arguments)
        result.card?.let(onPreview)
        return reply("result", buildJsonObject {
            put("isError", "error" in result.output)
            put("structuredContent", result.output)
            putJsonArray("content") {
                addJsonObject { put("type", "text"); put("text", result.output.toString()) }
            }
        })
    }
}

/** OpenAI-compatible adapter. A registry is scoped to a single sequential provider turn. */
class WorkshopToolRegistry(photo: Boolean, context: JsonObject) {
    private val server = WorkshopMcpServer(WorkshopToolset(photo, context))
    private var nextId = 1
    val tools: JsonArray

    init {
        val handshake = request("initialize", buildJsonObject {
            put("protocolVersion", MCP_VERSION)
            put("capabilities", emptyObject)
            putJsonObject("clientInfo") { put("name", "Workshop"); put("version", "1") }
        }).getValue("result").jsonObject
        check(handshake.string("protocolVersion") == MCP_VERSION)
        server.receive(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
        })
        val catalog = request("tools/list").getValue("result").jsonObject.getValue("tools").jsonArray
        tools = buildJsonArray {
            for (descriptor in catalog) {
                val tool = descriptor.jsonObject
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", tool.getValue("name"))
                        put("description", tool.getValue("description"))
                        put("parameters", tool.getValue("inputSchema"))
                    }
                }
            }
        }
    }

    private fun request(
        method: String,
        params: JsonObject = emptyObject,
        onPreview: (WorkshopCard) -> Unit = {},
    ): JsonObject {
        val id = nextId++
        val response = checkNotNull(server.receive(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }, onPreview))
        check(response["id"] == JsonPrimitive(id))
        return response
    }

    class Result internal constructor(val output: JsonObject, val card: WorkshopCard?)

    fun dispatch(name: String, arguments: JsonObject): Result {
        var preview: WorkshopCard? = null
        val response = request("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }) { preview = it }
        val error = response["error"] as? JsonObject
        if (error != null) return Result(buildJsonObject { put("error", error.getValue("message")) }, null)
        val body = response.getValue("result").jsonObject
        return Result(body.getValue("structuredContent").jsonObject, preview)
    }

    fun offer(name: String, arguments: JsonObject): WorkshopCard? = dispatch(name, arguments).card

    fun call(name: String, arguments: JsonObject): JsonObject = dispatch(name, arguments).output
}
