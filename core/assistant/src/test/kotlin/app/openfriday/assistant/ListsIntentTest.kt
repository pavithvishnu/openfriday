package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListsIntentTest {
    private fun p(s: String) = RuleParser.parse(s)

    @Test fun shopping() {
        assertEquals(Intent.ShoppingAdd(listOf("Milk", "2 dozen eggs", "Bread")), p("add milk, 2 dozen eggs and some bread to my shopping list"))
        assertEquals(Intent.ShoppingAdd(listOf("Rice")), p("we're out of rice"))
        assertEquals(Intent.ShoppingShow, p("what's on my shopping list"))
        assertEquals(Intent.ShoppingShow, p("shopping list"))
        assertTrue(p("i need to call mom") !is Intent.ShoppingAdd)
    }

    @Test fun habitsAndCheckIn() {
        assertEquals(Intent.HabitDone("yoga"), p("I did yoga today"))
        assertEquals(Intent.HabitDone("meditation"), p("mark meditation as done"))
        assertTrue(p("did i spend much today") !is Intent.HabitDone)
        assertEquals(Intent.CheckIn(4, 3), p("mood 4 energy 3"))
        assertEquals(Intent.CheckIn(null, 2), p("energy 2"))
    }
}
