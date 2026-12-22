package app.openfriday.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyTest {
    @Test fun privateAnswersNeverLeaveThePhone() {
        val c = Conversation()
        c.keep("how much did I spend", "You spent ₹12,345 this month.")
        c.keep("who wrote Dune", "Frank Herbert.", cloud = true)
        c.keep("how did I sleep", "6 h 10 min.")
        assertEquals(listOf("who wrote Dune" to "Frank Herbert."), c.shareable())
        assertEquals(3, c.all().size)
    }

    @Test fun conversationKeepsOnlyTheLastTurns() {
        val c = Conversation(max = 2)
        repeat(5) { c.keep("q$it", "a$it", cloud = true) }
        assertEquals(listOf("q3", "q4"), c.shareable().map { it.first })
    }

    private fun tool(name: String, annotations: String = "") =
        Mcp.tools(Json.parseToJsonElement("""{"tools":[{"name":"$name"$annotations}]}""").jsonObject).first.single()

    @Test fun toolsThatChangeThingsNeedAnOk() {
        assertTrue(tool("create_event").needsOk)
        assertTrue(tool("deletePage").needsOk)
        assertTrue(tool("get_and_delete").needsOk)
        assertTrue(tool("do_magic").needsOk) // unknown: ask
        assertFalse(tool("search_pages").needsOk)
        assertFalse(tool("getEvent").needsOk)
        assertFalse(tool("weather", ""","annotations":{"readOnlyHint":true}""").needsOk)
        assertTrue(tool("get_thing", ""","annotations":{"readOnlyHint":false}""").needsOk)
        assertTrue(tool("list_all", ""","annotations":{"destructiveHint":true}""").needsOk)
    }

    @Test fun hidesAmountsInModelAnswers() {
        assertEquals("You spent ₹••• and saved ₹•••, up 12% over 3 days.", Redactor.hideAmounts("You spent ₹1,23,456.50 and saved 2.5 lakh, up 12% over 3 days."))
        assertEquals("Net worth is ₹•••.", Redactor.hideAmounts("Net worth is Rs. 45,00,000."))
    }

    @Test fun soundGateRestsInAQuietRoom() {
        val g = SoundGate(holdBuffers = 5)
        fun buf(level: Int) = ShortArray(1600) { (if (it % 2 == 0) level else -level).toShort() }
        repeat(20) { g.hear(buf(30), 1600) }
        assertFalse(g.open)
        assertTrue(g.hear(buf(900), 1600))
        repeat(4) { assertTrue(g.hear(buf(30), 1600)) }
        assertFalse(g.hear(buf(30), 1600))
        // A steady fan stops counting as speech after a while.
        repeat(400) { g.hear(buf(300), 1600) }
        assertFalse(g.open)
    }

    @Test fun unencryptedAddressesOnlyAtHome() {
        listOf("https://mcp.example.com/mcp", "http://192.168.0.5:3000/mcp", "http://10.1.2.3", "http://172.20.0.1", "http://localhost:8080",
            "http://server.local/mcp", "http://nas:11434", "http://100.100.1.1").forEach { assertTrue(it, Mcp.safeAddress(it)) }
        listOf("http://mcp.example.com/mcp", "http://8.8.8.8", "http://172.32.0.1", "http://192.168.0.5.evil.com", "ftp://10.0.0.1", "nonsense").forEach { assertFalse(it, Mcp.safeAddress(it)) }
    }
}
