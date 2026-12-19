package app.openfriday.assistant

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class SmartsTest {
    private fun p(s: String) = RuleParser.parse(s)

    @Test fun multiStep() {
        val parts = MultiStep.parts("log 300 lunch, split it with Ravi and remind him Friday")!!
        assertEquals(listOf("log 300 lunch", "split it with Ravi", "remind him Friday"), parts)
        assertEquals("split 300 with Ravi", MultiStep.withAmount("split it with Ravi", 30000))
        assertEquals("remind me to collect ₹150 from Ravi Friday", MultiStep.remindPerson("remind him Friday", listOf("Ravi"), 15000))
        assertNull(MultiStep.parts("turn on the bedroom light"))
        assertNull(MultiStep.parts("add milk and eggs to my shopping list"))
        assertTrue(p("log 300 lunch") is Intent.AddExpense)
        assertTrue(p(MultiStep.remindPerson("remind him Friday", listOf("Ravi"), 15000)) is Intent.Remind)
    }

    @Test fun memory() {
        assertEquals(Intent.RememberFact("my locker code is 4512"), p("Remember that my locker code is 4512"))
        assertTrue(p("remember this place as gym") is Intent.SavePlace)
        assertEquals("my locker code is 4512", FactMatch.best("what's my locker code", listOf("my locker code is 4512", "car parked on level 2")))
        assertEquals("car parked on level 2", FactMatch.best("where did I park the car", listOf("my locker code is 4512", "car parked on level 2")))
        assertNull(FactMatch.best("what's the weather", listOf("my locker code is 4512")))
        assertEquals(Intent.ForgetFact("locker code"), p("forget my locker code"))
    }

    @Test fun extras() {
        assertEquals(Intent.ReplyTo("ravi", "i'll be late"), p("reply to Ravi saying I'll be late"))
        assertEquals(Intent.ReplyTo("amma", null), p("reply to amma on whatsapp"))
        assertEquals(Intent.SendDraft, p("send it"))
        assertEquals(Intent.Notifications(false), p("what did I miss"))
        assertEquals(Intent.ScreenWhat, p("what's this?"))
        assertEquals(Intent.Driving(true), p("I'm driving"))
        assertEquals(Intent.Driving(false), p("driving mode off"))
        assertEquals(Intent.LifeReview, p("how was my week"))
        assertEquals(Intent.SwitchModel("claude sonnet"), p("switch to claude sonnet"))
        assertEquals(Intent.SwitchModel("on-device"), p("use on-device model"))
        assertEquals(Intent.WhichModel, p("which model are you using"))
        assertEquals(Intent.Language("ta"), p("talk to me in tamil"))
        assertEquals(Intent.Across(AcrossKind.FUEL_SINCE_SERVICE), p("how much fuel since last service"))
        assertEquals(Intent.Across(AcrossKind.SLEEP_WORKOUT), p("how do I sleep on workout days"))
        assertTrue(p("switch off the bedroom light") !is Intent.SwitchModel)
        assertTrue(p("switch to silent mode") !is Intent.SwitchModel)
    }

    @Test fun agent() {
        assertTrue(p("book an uber home") is Intent.Agent)
        assertTrue(p("pay the electricity bill in GPay") is Intent.Agent)
        assertTrue(p("use my phone to order milk") is Intent.Agent)
        assertTrue(p("message Ravi on WhatsApp that I'm late") is Intent.Agent)
        assertTrue(p("play lofi on spotify") is Intent.Play)
        assertTrue(p("turn off the bedroom light") !is Intent.Agent)
        assertTrue(p("add 200 auto") is Intent.AddExpense)
        assertTrue(p("any bills due") !is Intent.Agent)
        assertTrue(p("Open Chrome and search for Google") is Intent.Agent)
        assertTrue(p("launch whatsapp then message Ravi hi") is Intent.Agent)
        assertTrue(p("open chrome") is Intent.OpenApp)
        assertTrue(p("open the blinds and turn on the lights") !is Intent.Agent)
    }

    @Test fun triageAndInsights() {
        assertEquals(Triage.Level.URGENT, Triage.level("com.google.android.apps.messaging", "AX-HDFCBK", "123456 is your OTP"))
        assertEquals(Triage.Level.PEOPLE, Triage.level("com.whatsapp", "Ravi", "on my way"))
        assertEquals(Triage.Level.PROMO, Triage.level("in.swiggy.android", "Swiggy", "Flat 50% off today"))
        val s = Insights.spendingSpikes(mapOf("Food" to 600000L, "Fuel" to 200000L), List(4) { mapOf("Food" to 200000L, "Fuel" to 180000L) })
        assertEquals(listOf("Food"), s.map { it.category })
        assertEquals(3, Insights.shortSleepRun(listOf(420, 300, 320, 340)))
        assertEquals(0, Insights.shortSleepRun(listOf(300, null)))
    }
}
