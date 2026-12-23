package app.openfriday.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeWatchTest {
    private val min = 60_000L
    private fun dev(online: Boolean?) = listOf(OfflineAlerts.Device("a", "Hall light", online))

    @Test fun waitsThenAlertsOncePerEpisode() {
        val t0 = 1_000_000L
        val r1 = OfflineAlerts.decide(dev(false), emptyMap(), emptySet(), t0)
        assertTrue(r1.alert.isEmpty()); assertTrue(r1.waiting)
        val r2 = OfflineAlerts.decide(dev(false), r1.since, r1.alerted, t0 + 21 * min)
        assertEquals(1, r2.alert.size); assertFalse(r2.waiting)
        val r3 = OfflineAlerts.decide(dev(false), r2.since, r2.alerted, t0 + 300 * min)
        assertTrue(r3.alert.isEmpty())
        val r4 = OfflineAlerts.decide(dev(true), r3.since, r3.alerted, t0 + 400 * min)
        assertEquals(1, r4.back.size); assertTrue(r4.alerted.isEmpty())
        // A new episode starts fresh.
        assertTrue(OfflineAlerts.decide(dev(false), r4.since, r4.alerted, t0 + 500 * min).waiting)
    }

    @Test fun aBlipIsQuietAndUnknownChangesNothing() {
        val r1 = OfflineAlerts.decide(dev(false), emptyMap(), emptySet(), 0)
        assertTrue(OfflineAlerts.decide(dev(true), r1.since, r1.alerted, 5 * min).since.isEmpty())
        assertEquals(r1.since, OfflineAlerts.decide(dev(null), r1.since, r1.alerted, 60 * min).since)
        assertTrue(OfflineAlerts.decide(dev(null), r1.since, r1.alerted, 60 * min).alert.isEmpty())
    }

    @Test fun states() {
        assertEquals(true, HomeState.isIn(mapOf("switch.switch" to "off"), "off"))
        assertEquals(false, HomeState.isIn(mapOf("lock.lock" to "unlocked"), "locked"))
        assertEquals(true, HomeState.isIn(mapOf("contactSensor.contact" to "open"), "open"))
        assertNull(HomeState.isIn(emptyMap(), "off"))
    }
}
