package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendInsightsTest {
    @Test fun findsBigCategoryChanges() {
        val now = mapOf("Food" to 1_300_000L, "Fuel" to 400_000L, "Shopping" to 200_000L)
        val before = mapOf("Food" to 1_000_000L, "Fuel" to 410_000L, "Travel" to 300_000L)
        val r = SpendInsights.compare(now, before)
        assertTrue(r.any { it.text == "Food is up 30% (₹13,000 vs ₹10,000)." })
        assertTrue(r.any { it.category == "Travel" && !it.up })
        assertTrue(r.none { it.category == "Fuel" })
        assertEquals("Shopping", r.first { it.text.startsWith("New") }.category)
    }
}
