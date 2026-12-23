package app.openfriday.parsing

import app.openfriday.parsing.CaptureCheck.Seen
import app.openfriday.parsing.CaptureCheck.State
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureCheckTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun seen(daysAgo: Int, source: String = "SMS", paise: Long = 12_000) = Seen(now - daysAgo * day, paise, source)

    @Test fun noticesWhenSmallPaymentsStop() {
        val before = (16..45 step 2).map { seen(it) }
        assertEquals(State.QUIET, CaptureCheck.check(before, now, false).state)
        // Big ones still arriving doesn't hide it, and neither does one typed in by hand.
        assertEquals(State.QUIET, CaptureCheck.check(before + seen(2, paise = 900_000) + seen(1, "MANUAL"), now, true).state)
    }

    @Test fun warnsWhenOnlySmsBringsThem() {
        val l = (1..5).map { seen(it) }
        assertEquals(State.SMS_ONLY, CaptureCheck.check(l, now, false).state)
        assertEquals(State.OK, CaptureCheck.check(l, now, true).state)
        assertEquals(State.OK, CaptureCheck.check(l + seen(1, "EMAIL"), now, false).state)
    }

    @Test fun staysQuietWithoutHistory() = assertEquals(State.TOO_EARLY, CaptureCheck.check(listOf(seen(20)), now, false).state)
}
