package app.openfriday.assistant

import app.openfriday.assistant.TaskRouter.Level
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskRouterTest {
    @Test fun easyThingsStayOnThePhone() {
        listOf("hi", "how are you", "tell me a joke", "what's the capital of France", "thanks Friday", "vanakkam epdi irukka")
            .forEach { assertEquals(it, Level.EASY, TaskRouter.level(it)) }
    }

    @Test fun hardThingsGoToTheCloud() {
        listOf(
            "explain how mutual fund expense ratios work",
            "plan a 3 day trip to Ooty with my parents",
            "write an email to my landlord about the leaking tap",
            "what's the latest news on the RBI repo rate",
            "who won the match yesterday? and what was the score?",
            "compare the Galaxy Watch8 and the Pixel Watch 4 for sleep tracking and battery life over a week",
        ).forEach { assertEquals(it, Level.HARD, TaskRouter.level(it)) }
    }
}
