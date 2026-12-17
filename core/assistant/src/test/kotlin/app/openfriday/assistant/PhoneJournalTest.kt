package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class PhoneJournalTest {
    private val now = LocalDateTime.of(2026, 12, 17, 20, 0)
    private fun p(s: String) = RuleParser.parse(s, "Friday", now)

    @Test fun phone() {
        assertEquals(Intent.Phone(PhoneKind.DND_ON), p("turn on do not disturb"))
        assertEquals(Intent.Phone(PhoneKind.DND_OFF), p("disable DND"))
        assertEquals(Intent.Phone(PhoneKind.TORCH_ON), p("Friday turn on the flashlight"))
        assertEquals(Intent.Phone(PhoneKind.CALL, who = "mom"), p("call mom"))
        assertEquals(Intent.Phone(PhoneKind.SILENT), p("put my phone on silent"))
        assertEquals(Intent.Phone(PhoneKind.TIMER, seconds = 600), p("set a timer for 10 minutes"))
        assertEquals(Intent.Phone(PhoneKind.TIMER, seconds = 300), p("5 minute timer"))
        assertEquals(Intent.Phone(PhoneKind.ALARM, time = LocalTime.of(6, 30)), p("set an alarm for 6:30 am"))
        assertEquals(Intent.Phone(PhoneKind.WIFI), p("turn off wifi"))
    }

    @Test fun inboxAndJournal() {
        assertEquals(Intent.Parcels, p("where is my package"))
        assertEquals(Intent.Parcels, p("any deliveries today"))
        assertEquals(Intent.Trips, p("when is my flight"))
        assertEquals(Intent.Trips, p("show my upcoming trips"))
        assertEquals(Intent.JournalAdd("had a great day at work, finished the launch"), p("journal had a great day at work, finished the launch"))
        assertEquals(Intent.JournalAdd("I'm tired"), p("dear diary I'm tired"))
        assertEquals(Intent.JournalSummary, p("read my journal"))
        // Unchanged
        assertTrue(p("turn on the bedroom light") is Intent.Device)
        assertTrue(p("remind me to call mom at 7") is Intent.Remind)
    }

    @Test fun week() {
        val d = LocalDate.of(2026, 12, 14)
        val w = Journal.week(listOf(
            Journal.Note(d, "Great run in the park. Work was busy."),
            Journal.Note(d.plusDays(1), "Tired after work, long meeting about the launch."),
            Journal.Note(d.plusDays(2), "Launch went well! So proud and happy with the team. Evening run with Anu."),
        ))!!
        assertEquals(3, w.notes)
        assertTrue(w.themes.containsAll(listOf("run", "launch", "work")))
        assertEquals("So proud and happy with the team.", w.best)
        assertTrue(Journal.spoken(w).contains("3 journal notes"))
    }
}
