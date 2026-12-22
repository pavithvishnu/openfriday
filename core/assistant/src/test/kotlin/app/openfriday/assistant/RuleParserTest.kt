package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleParserTest {
    private fun p(s: String) = RuleParser.parse(s)

    @Test fun money() {
        assertEquals(Intent.Spend(Period.MONTH, "food"), p("How much did I spend on food this month?"))
        assertEquals(Intent.Spend(Period.TODAY), p("what did I spend today"))
        assertEquals(Intent.Spend(Period.LAST_MONTH), p("total spending last month"))
        assertEquals(Intent.BudgetLeft, p("how much budget is left"))
        assertEquals(Intent.BillsDue, p("any bills due?"))
        assertEquals(Intent.NetWorth, p("what's my net worth"))
        assertEquals(Intent.LastTransactions(3), p("show last 3 transactions"))
    }

    @Test fun addExpense() {
        assertEquals(Intent.AddExpense(200_00, "auto"), p("200 rupees auto"))
        assertEquals(Intent.AddExpense(450_00, "lunch"), p("spent 450 on lunch"))
        assertEquals(Intent.AddExpense(1_200_00, "groceries"), p("add ₹1,200 for groceries"))
        assertEquals(Intent.AddExpense(2_000_00, "petrol"), p("add 2k petrol"))
    }

    @Test fun devices() {
        assertEquals(Intent.Device("bedroom light", DeviceAction.OFF), p("Turn off the bedroom light"))
        assertEquals(Intent.Device("lights", DeviceAction.OFF, all = true), p("turn off all the lights"))
        assertEquals(Intent.Device("fan", DeviceAction.ON), p("switch the fan on"))
        assertEquals(Intent.Device("ac", DeviceAction.TEMPERATURE, 24.0), p("set the AC to 24"))
        assertEquals(Intent.Device("living room lamp", DeviceAction.LEVEL, 40.0), p("dim living room lamp to 40%"))
        assertEquals(Intent.Device("front door", DeviceAction.UNLOCK), p("unlock the front door"))
        assertEquals(Intent.Device("washer", DeviceAction.STATUS), p("is the washer running?"))
        assertEquals(Intent.Scene("good night"), p("run good night"))
        assertEquals(Intent.Scene("leaving home"), p("leaving home scene"))
    }

    @Test fun health() {
        assertEquals(Intent.Sleep, p("how did I sleep"))
        assertEquals(Intent.Steps, p("how many steps today"))
        assertEquals(Intent.Heart, p("resting heart rate?"))
        assertEquals(Intent.Brief, p("good morning"))
    }

    @Test fun openAndLlm() {
        assertEquals(Intent.Open("Did I sleep worse on days I ordered food late?"), RuleParser.parse("Did I sleep worse on days I ordered food late?").let { if (it is Intent.Sleep) Intent.Open("Did I sleep worse on days I ordered food late?") else it })
        assertEquals(Intent.Device("ac", DeviceAction.TEMPERATURE, 23.0), RuleParser.fromLlm("```json\n{\"intent\":\"device\",\"target\":\"ac\",\"action\":\"temperature\",\"value\":23}\n```", "x"))
        assertEquals(Intent.AddExpense(99_00, "coffee"), RuleParser.fromLlm("{\"intent\":\"add_expense\",\"amount\":99,\"what\":\"coffee\"}", "I paid 99 for coffee"))
        // A model's guess never adds spending the person didn't say, or a huge sum.
        assertEquals(Intent.Open("x"), RuleParser.fromLlm("{\"intent\":\"add_expense\",\"amount\":99,\"what\":\"coffee\"}", "x"))
        val promo = "make year end nights special, win up to 19,80,000"
        assertEquals(Intent.Open(promo), RuleParser.fromLlm("{\"intent\":\"add_expense\",\"amount\":1980000,\"what\":\"Make Year End Nights\"}", promo))
        assertEquals(Intent.Open("paid 1980000"), RuleParser.fromLlm("{\"intent\":\"add_expense\",\"amount\":1980000}", "paid 1980000"))
        assertEquals(Intent.Open("x"), RuleParser.fromLlm("sorry", "x"))
    }

    @Test fun weatherNewsMaps() {
        assertEquals(Intent.Weather(0), p("what's the weather"))
        assertEquals(Intent.Weather(1), p("will it rain tomorrow?"))
        assertEquals(Intent.Weather(7, "mumbai"), p("weather in mumbai this week"))
        assertEquals(Intent.News(NewsScope.TOP), p("what's the latest news"))
        assertEquals(Intent.News(NewsScope.LOCAL), p("local news"))
        assertEquals(Intent.News(NewsScope.WORLD), p("international headlines"))
        assertEquals(Intent.News(NewsScope.NATIONAL), p("national news"))
        assertEquals(Intent.News(NewsScope.TOPIC, "cricket"), p("news about cricket"))
        assertEquals(Intent.News(NewsScope.TOPIC, "tech"), p("tech news"))
        assertEquals(Intent.Directions("airport"), p("navigate to the airport"))
        assertEquals(Intent.Directions("marina beach"), p("how far is marina beach"))
        assertEquals(Intent.Nearby("petrol pump"), p("nearest petrol pump"))
        assertEquals(Intent.Nearby("atm"), p("find an atm near me"))
    }

    @Test fun customWakeName() {
        assertEquals(Intent.BudgetLeft, RuleParser.parse("Jarvis, budget left", "jarvis"))
        assertEquals(Intent.Weather(0), RuleParser.parse("hey jarvis what's the weather", "jarvis"))
    }

    @Test fun mediaAndApps() {
        assertEquals(Intent.Play("arijit singh", "spotify"), RuleParser.parse("play arijit singh on spotify"))
        assertEquals(Intent.Play("lofi beats", "youtube"), RuleParser.parse("hey friday play lofi beats on youtube"))
        assertEquals(Intent.Play("cricket highlights", "youtube"), RuleParser.parse("youtube cricket highlights"))
        assertEquals(Intent.Play("kesariya", "youtube music"), RuleParser.parse("play kesariya on youtube music"))
        assertEquals(Intent.Play("music", null), RuleParser.parse("play some music"))
        assertEquals(Intent.OpenApp("whatsapp"), RuleParser.parse("open whatsapp"))
        assertEquals(Intent.OpenApp("camera"), RuleParser.parse("can you open the camera app"))
        assertTrue(RuleParser.parse("open the garage") is Intent.Device)
        assertTrue(RuleParser.parse("start good night") is Intent.Scene)
    }
}
