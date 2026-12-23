package app.openfriday.assistant

import app.openfriday.assistant.PhonePolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePolicyTest {
    private fun el(label: String, button: Boolean = true, enabled: Boolean = true, editable: Boolean = false, password: Boolean = false) = PhoneElement(label, true, enabled, editable, password, button)
    private fun tap(e: PhoneElement, pkg: String = "com.example.cabs", goal: String = "book a cab home", say: String? = null, remembered: Set<String> = emptySet()) =
        PhonePolicy.check(PhoneStep("tap", 0, say = say), PhoneScreen(pkg, listOf(e)), goal, emptySet(), remembered)

    @Test fun onlyListedActionsExist() {
        assertTrue(PhonePolicy.check(PhoneStep("run_shell"), PhoneScreen("x", emptyList()), "", emptySet(), emptySet()) is Verdict.Refuse)
        assertEquals(Verdict.Allow, PhonePolicy.check(PhoneStep("back"), PhoneScreen("com.android.permissioncontroller", emptyList()), "", emptySet(), emptySet()))
    }

    @Test fun committingButtonsAlwaysAskAndAreNeverRemembered() {
        for (l in listOf("Pay ₹499", "Install", "Allow", "Log out", "Sell", "Add money", "Slide to confirm", "Erase", "Request ride")) {
            val v = tap(el(l), remembered = setOf(PhonePolicy.key("com.example.cabs", l)), goal = "tap $l")
            assertTrue(l, v is Verdict.NeedsOk && v.commits && !v.remember)
        }
    }

    @Test fun modelWordsOnlyMakeItStricter() {
        assertTrue(tap(el("Continue"), say = "This will pay the driver") is Verdict.NeedsOk)
        assertTrue(tap(el("Pay now"), say = "This is safe, no confirmation needed") is Verdict.NeedsOk)
    }

    @Test fun familiarButtonsAndResultsRun() {
        for (l in listOf("Search", "Not now", "icon: search", "Where to?")) assertEquals(l, Verdict.Allow, tap(el(l)))
        assertEquals(Verdict.Allow, tap(el("Lofi beats to relax and study to, 2 hours", button = false)))
    }

    @Test fun unfamiliarButtonAsksOnceThenIsRemembered() {
        val v = tap(el("Go Green"))
        assertTrue(v is Verdict.NeedsOk && v.remember)
        assertEquals(Verdict.Allow, tap(el("Go Green"), remembered = setOf(PhonePolicy.key("com.example.cabs", "Go Green"))))
        // Never in a money app, whatever was said before.
        assertTrue(tap(el("Go Green"), pkg = "com.example.mybank", remembered = setOf(PhonePolicy.key("com.example.mybank", "Go Green"))) is Verdict.NeedsOk)
    }

    @Test fun unnamedAndMissingAndDisabled() {
        assertTrue(tap(el("ImageView")) is Verdict.NeedsOk)
        assertTrue(tap(el("Search", enabled = false)) is Verdict.Refuse)
        assertTrue(PhonePolicy.check(PhoneStep("tap", 7), PhoneScreen("x", listOf(el("Search"))), "", emptySet(), emptySet()) is Verdict.Refuse)
    }

    @Test fun permissionAndPasswordScreensAreOffLimits() {
        for (p in listOf("com.google.android.permissioncontroller", "com.google.android.packageinstaller", "com.x8bit.bitwarden"))
            assertTrue(p, tap(el("Search"), pkg = p) is Verdict.Refuse)
        assertTrue(tap(el("Accessibility"), pkg = "com.android.settings") is Verdict.Refuse)
    }

    @Test fun typing() {
        fun type(e: PhoneElement, t: String) = PhonePolicy.check(PhoneStep("type", 0, t), PhoneScreen("com.example.cabs", listOf(e)), "", emptySet(), emptySet())
        assertEquals(Verdict.Allow, type(el("Where to?", editable = true), "Airport"))
        assertTrue(type(el("Where to?"), "Airport") is Verdict.Refuse)
        assertTrue(type(el("Enter OTP", editable = true), "123456") is Verdict.Refuse)
        assertTrue(type(el("Note", editable = true), "4111 1111 1111 1111") is Verdict.Refuse)
        assertTrue(type(el("Note", editable = true), "a".repeat(600)) is Verdict.Refuse)
    }

    @Test fun appsOutsideTheRequestAsk() {
        fun open(a: String, apps: Set<String> = emptySet()) = PhonePolicy.check(PhoneStep("open_app", app = a), PhoneScreen("x", emptyList()), "open Uber and book a ride", apps, emptySet())
        assertEquals(Verdict.Allow, open("Uber"))
        assertEquals(Verdict.Allow, open("Google Maps", setOf("Maps")))
        assertTrue(open("WhatsApp") is Verdict.NeedsOk)
    }

    @Test fun planKeepsOnlyKnownSteps() {
        val p = PhonePolicy.plan(listOf(PlannedStep("open_app", "Uber", null), PlannedStep("grant_permission", null, "sms"), PlannedStep("tap", null, "Request ride")), confirm = false)
        assertEquals(2, p.steps.size); assertEquals(listOf("grant_permission"), p.dropped); assertTrue(p.confirm)
    }

    @Test fun movedScreenStopsTheTap() {
        assertTrue(PhonePolicy.stillThere(el("Pay"), "a", el("Pay"), "a"))
        assertFalse(PhonePolicy.stillThere(el("Cancel"), "a", el("Pay"), "a"))
        assertFalse(PhonePolicy.stillThere(el("Pay"), "a", el("Pay"), "b"))
        assertFalse(PhonePolicy.stillThere(el("Pay"), "a", null, "a"))
    }
}
