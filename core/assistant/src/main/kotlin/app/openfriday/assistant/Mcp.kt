package app.openfriday.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The Model Context Protocol (MCP) messages Friday needs as a client over Streamable HTTP:
 * initialize, tools/list and tools/call. Transport (HTTP) lives in the app; this is pure JSON so it can be tested.
 */
object Mcp {
    const val PROTOCOL_VERSION = "2025-06-18"
    const val SESSION_HEADER = "Mcp-Session-Id"
    const val VERSION_HEADER = "MCP-Protocol-Version"
    val ACCEPT = "application/json, text/event-stream"

    data class Tool(val name: String, val description: String, val inputSchema: JsonObject)
    data class ServerInfo(val name: String, val version: String, val protocolVersion: String, val instructions: String?)
    class McpError(val code: Int, message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun request(id: Int, method: String, params: JsonObject? = null): String = buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id); put("method", method)
        if (params != null) put("params", params)
    }.toString()

    fun notification(method: String): String = buildJsonObject { put("jsonrpc", "2.0"); put("method", method) }.toString()

    fun initialize(id: Int, appVersion: String): String = request(id, "initialize", buildJsonObject {
        put("protocolVersion", PROTOCOL_VERSION)
        put("capabilities", buildJsonObject { })
        put("clientInfo", buildJsonObject { put("name", "Openfriday"); put("version", appVersion) })
    })

    fun listTools(id: Int, cursor: String? = null): String =
        request(id, "tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })

    fun callTool(id: Int, name: String, arguments: JsonObject): String = request(id, "tools/call", buildJsonObject {
        put("name", name); put("arguments", arguments)
    })

    /**
     * Finds the JSON-RPC response with [id] in a body that is either plain JSON or a server-sent event stream
     * ("data: {...}" lines). Throws [McpError] for a JSON-RPC error.
     */
    fun result(body: String, id: Int): JsonObject {
        val candidates = if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) listOf(body)
        else body.lineSequence().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }.filter { it.isNotEmpty() }.toList()
        for (c in candidates) {
            val el = runCatching { json.parseToJsonElement(c) }.getOrNull() ?: continue
            val msgs = if (el is JsonArray) el.map { it.jsonObject } else listOf(el.jsonObject)
            for (m in msgs) {
                if ((m["id"] as? JsonPrimitive)?.intOrNull != id) continue
                (m["error"] as? JsonObject)?.let { e ->
                    throw McpError((e["code"] as? JsonPrimitive)?.intOrNull ?: -1, (e["message"] as? JsonPrimitive)?.contentOrNull ?: "error")
                }
                return m["result"]?.jsonObject ?: JsonObject(emptyMap())
            }
        }
        throw McpError(-1, "No reply from the server")
    }

    fun serverInfo(result: JsonObject): ServerInfo {
        val info = result["serverInfo"] as? JsonObject
        return ServerInfo(
            name = info?.get("name")?.jsonPrimitive?.contentOrNull ?: "MCP server",
            version = info?.get("version")?.jsonPrimitive?.contentOrNull ?: "",
            protocolVersion = result["protocolVersion"]?.jsonPrimitive?.contentOrNull ?: PROTOCOL_VERSION,
            instructions = result["instructions"]?.jsonPrimitive?.contentOrNull,
        )
    }

    /** Tools from a tools/list result, plus the next page cursor if any. */
    fun tools(result: JsonObject): Pair<List<Tool>, String?> {
        val list = (result["tools"] as? JsonArray).orEmpty().mapNotNull { t ->
            val o = t as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Tool(
                name = name,
                description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                inputSchema = o["inputSchema"] as? JsonObject ?: buildJsonObject { put("type", "object") },
            )
        }
        return list to result["nextCursor"]?.jsonPrimitive?.contentOrNull
    }

    /** The text of a tools/call result. Images and other content are described, not shown. */
    fun callText(result: JsonObject): Pair<String, Boolean> {
        val isError = result["isError"]?.jsonPrimitive?.contentOrNull == "true"
        val parts = (result["content"] as? JsonArray).orEmpty().mapNotNull { c ->
            val o = c as? JsonObject ?: return@mapNotNull null
            when (o["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> o["text"]?.jsonPrimitive?.contentOrNull
                "image" -> "[image]"
                "resource_link", "resource" -> (o["uri"] ?: (o["resource"] as? JsonObject)?.get("uri"))?.jsonPrimitive?.contentOrNull?.let { "[link: $it]" }
                else -> null
            }
        }
        val structured = result["structuredContent"]?.takeIf { parts.isEmpty() }?.toString()
        return (parts.joinToString("\n").ifBlank { structured ?: "Done." }) to isError
    }

    /** A tool name that is unique across servers and safe for model APIs: letters, digits, _ and -, at most 64. */
    fun qualifiedName(server: String, tool: String): String {
        val s = server.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(20).ifEmpty { "mcp" }
        return "${s}__${tool.replace(Regex("[^A-Za-z0-9_-]"), "_")}".take(64)
    }

    fun parseArgs(text: String): JsonObject = runCatching { json.parseToJsonElement(text).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    @Suppress("unused")
    private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull
}
