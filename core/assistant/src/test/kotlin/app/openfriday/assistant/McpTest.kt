package app.openfriday.assistant

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpTest {
    @Test fun initializeFromSse() {
        val body = """
            event: message
            data: {"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"Notes","version":"1.2"}}}

        """.trimIndent()
        val info = Mcp.serverInfo(Mcp.result(body, 1))
        assertEquals("Notes", info.name)
        assertEquals("2025-06-18", info.protocolVersion)
    }

    @Test fun toolsFromJson() {
        val body = """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"add_note","description":"Add a note","inputSchema":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}],"nextCursor":"p2"}}"""
        val (tools, next) = Mcp.tools(Mcp.result(body, 2))
        assertEquals("add_note", tools.single().name)
        assertEquals("p2", next)
        assertTrue(tools.single().inputSchema.containsKey("properties"))
    }

    @Test fun callResultText() {
        val body = """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"Saved."}],"isError":false}}"""
        val (text, err) = Mcp.callText(Mcp.result(body, 3))
        assertEquals("Saved.", text)
        assertFalse(err)
    }

    @Test(expected = Mcp.McpError::class) fun rpcError() {
        Mcp.result("""{"jsonrpc":"2.0","id":4,"error":{"code":-32601,"message":"Method not found"}}""", 4)
    }

    @Test fun skipsOtherMessages() {
        val body = "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\ndata: {\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{}}\n"
        assertEquals(0, Mcp.result(body, 5).size)
    }

    @Test fun requestShapeAndNames() {
        val r = Mcp.callTool(7, "add_note", buildJsonObject { put("text", "hi") })
        assertTrue(r.contains("\"method\":\"tools/call\"") && r.contains("\"id\":7"))
        assertEquals("my_notes__add_note", Mcp.qualifiedName("My Notes!", "add_note"))
    }
}
