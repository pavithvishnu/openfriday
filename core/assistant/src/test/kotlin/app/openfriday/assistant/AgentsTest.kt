package app.openfriday.assistant

import app.openfriday.assistant.AgentDomain.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentsTest {
    @Test fun oneAreaGoesToOneAgent() {
        assertEquals(listOf(FINANCE), AgentRouter.route("Why is my spending so high this week?"))
        assertEquals(listOf(HEALTH), AgentRouter.route("Am I sleeping enough these days?"))
        assertEquals(listOf(HOME), AgentRouter.route("Did I leave my AC and lights on"))
        assertEquals(listOf(LIFE), AgentRouter.route("What renewals do I have coming up"))
    }

    @Test fun crossAreaQuestionsGoToSeveral() {
        assertEquals(setOf(FINANCE, HEALTH), AgentRouter.route("Did I sleep worse on days I ordered food and spent more?").toSet())
        assertTrue(AgentRouter.route("How am I doing?").size == 3)
    }

    @Test fun generalQuestionsGetNoPersonalData() {
        for (q in listOf("What is a good sleep schedule", "How do I save tax in India", "Explain mutual funds", "Who is the president of France", "What is the capital of Peru", "Write a poem about lights"))
            assertTrue(q, AgentRouter.route(q).isEmpty())
        assertTrue(AgentRouter.aboutMe("How is my sleep"))
        assertTrue(AgentRouter.aboutMe("what is my sleep like"))
    }

    @Test fun onlyListedFactsCrossAndOnlyInCoarseWords() {
        val facts = mapOf(
            HEALTH to listOf(AgentFact("short_sleep", "Slept 4 h 52 min", "slept less than usual"), AgentFact("mood", "Mood 2 of 5", "mood is low")),
            FINANCE to listOf(AgentFact("spending", "Spent ₹41,000", "spending is high")),
        )
        assertEquals(listOf("slept less than usual"), ContextPolicy.shared(HOME, facts, AgentDomain.entries.toSet()))
        assertTrue(ContextPolicy.shared(HOME, facts, emptySet()).isEmpty())
        assertTrue(ContextPolicy.shared(HEALTH, facts, AgentDomain.entries.toSet()).isEmpty())
    }

    @Test fun moneyDetailsNeverReachHealthOrHome() {
        for (r in listOf(HEALTH, HOME)) assertTrue(ContextPolicy.keys(r, FINANCE).isEmpty())
        assertFalse(HEALTH in ContextPolicy.sources(FINANCE))
    }
}
