package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RemindAgendaTest {
    // Wednesday 16 Dec 2026, 3:30 PM
    private val now = LocalDateTime.of(2026, 12, 16, 15, 30)
    private fun remind(s: String) = RuleParser.parse(s, now = now) as Intent.Remind

    @Test fun reminders() {
        remind("remind me to call mom at 7").let { assertEquals("call mom", it.what); assertEquals(LocalDateTime.of(2026, 12, 16, 19, 0), it.at) }
        remind("Friday remind me to pay rent on the 1st at 9 am").let { assertEquals("pay rent", it.what); assertEquals(LocalDateTime.of(2027, 1, 1, 9, 0), it.at) }
        remind("remind me in 20 minutes to check the oven").let { assertEquals("check the oven", it.what); assertEquals(now.plusMinutes(20), it.at) }
        remind("set a reminder for tomorrow morning to water plants").let { assertEquals("water plants", it.what); assertEquals(LocalDateTime.of(2026, 12, 17, 9, 0), it.at) }
        remind("remind me to take medicine tonight").let { assertEquals("take medicine", it.what); assertEquals(LocalDateTime.of(2026, 12, 16, 20, 0), it.at) }
        remind("remind me on friday at 6:30 pm to book tickets").let { assertEquals("book tickets", it.what); assertEquals(LocalDateTime.of(2026, 12, 18, 18, 30), it.at) }
        remind("remind me to renew insurance on 25 december").let { assertEquals("renew insurance", it.what); assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0), it.at) }
        remind("remind me to call ravi").let { assertEquals("call ravi", it.what); assertNull(it.at) }
        assertTrue(RuleParser.parse("show my reminders", now = now) is Intent.ListReminders)
    }

    @Test fun agenda() {
        assertEquals(Intent.Agenda(1), RuleParser.parse("what's on tomorrow", now = now))
        assertEquals(Intent.Agenda(0), RuleParser.parse("any meetings today?", now = now))
        assertEquals(Intent.Agenda(0, next = true), RuleParser.parse("when is my next meeting", now = now))
        assertEquals(Intent.Agenda(1), RuleParser.parse("am i free tomorrow", now = now))
        assertTrue(RuleParser.parse("run good night scene", now = now) is Intent.Scene)
    }
}
