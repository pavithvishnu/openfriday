package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSafetyTest {
    @Test fun anythingThatPaysSendsOrDeletesWaitsForTheOk() {
        listOf("Pay ₹499", "Send", "Place order", "Confirm booking", "Delete chat", "PROCEED TO PAY", "Post", "Transfer now").forEach {
            assertTrue(it, PhoneSafety.needsOk(it))
        }
    }

    @Test fun ordinaryTapsDoNot() {
        listOf("Search", "Settings", "Next", "Payments", "Sender", "Orders", "Back").forEach { assertFalse(it, PhoneSafety.needsOk(it)) }
    }

    @Test fun moneyAndHealthScreensNeverGoToTheCloud() {
        listOf("com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "com.csam.icici.bank.imobile", "com.sec.android.app.shealth", "com.example.mybank", "org.sample.insurance").forEach {
            assertTrue(it, PhoneSafety.isSensitive(it))
        }
        listOf("com.google.android.youtube", "com.android.chrome", "com.ubercab").forEach { assertFalse(it, PhoneSafety.isSensitive(it)) }
    }

    @Test fun chatsAndMailCountAsPersonal() {
        listOf("com.whatsapp", "com.google.android.gm", "com.google.android.apps.messaging").forEach { assertTrue(it, PhoneSafety.isPersonal(it)) }
        assertFalse(PhoneSafety.isPersonal("com.google.android.apps.maps"))
    }

    @Test fun cameraRequests() {
        assertEquals("OBJECTS", AskPhrases.camera("What's this?")?.first)
        assertEquals("REPS", AskPhrases.camera("count my push-ups")?.first)
        assertEquals("ADD", AskPhrases.camera("scan this medicine")?.first)
        assertEquals("ADD", AskPhrases.camera("point and add")?.first)
        assertNull(AskPhrases.camera("read my mood from my face"))
        assertNull(AskPhrases.camera("what's the weather"))
    }

    @Test fun searchRequests() {
        assertEquals("the car", AskPhrases.search("search my notes for the car"))
        assertEquals("goa", AskPhrases.search("what did I write about Goa?"))
        assertNull(AskPhrases.search("search for shoes on amazon"))
    }
}
