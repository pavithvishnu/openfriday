package app.openfriday.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OnvifTest {
    @Test fun digestMatchesSpecExample() {
        // ONVIF Core spec style: SHA-1 over nonce bytes + created + password.
        val h = Onvif.security("admin", "pass", ByteArray(16) { it.toByte() }, Instant.parse("2026-12-16T10:00:00Z"))
        assertTrue(h.contains("<wsu:Created>2026-12-16T10:00:00Z</wsu:Created>"))
        assertTrue(h.contains("AAECAwQFBgcICQoLDA0ODw=="))
    }

    @Test fun parsesSubscriptionAndMotion() {
        val sub = """<env:Body><tev:CreatePullPointSubscriptionResponse><tev:SubscriptionReference><wsa5:Address>http://192.168.0.20:2020/event-0_2020</wsa5:Address></tev:SubscriptionReference></tev:CreatePullPointSubscriptionResponse></env:Body>"""
        assertEquals("http://192.168.0.20:2020/event-0_2020", Onvif.subscriptionAddress(sub))
        val on = """<tev:PullMessagesResponse><wsnt:NotificationMessage><wsnt:Topic Dialect="x">tns1:RuleEngine/CellMotionDetector/Motion</wsnt:Topic><wsnt:Message><tt:Message><tt:Data><tt:SimpleItem Name="IsMotion" Value="true"/></tt:Data></tt:Message></wsnt:Message></wsnt:NotificationMessage></tev:PullMessagesResponse>"""
        assertEquals(true, Onvif.motion(on))
        assertEquals(false, Onvif.motion(on.replace("\"true\"", "\"false\"")))
        assertNull(Onvif.motion("<tev:PullMessagesResponse></tev:PullMessagesResponse>"))
        assertEquals("rtsp://cam%40home:p%40ss%20w@192.168.0.20:554/stream1", Onvif.rtspUrl("192.168.0.20", "cam@home", "p@ss w", true))
    }
}
