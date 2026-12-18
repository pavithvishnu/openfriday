package app.openfriday.assistant

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class RedactorTest {
    @Test fun masksOtps() {
        assertEquals("Your OTP is [code] for login", Redactor.clean("Your OTP is 482913 for login"))
        assertEquals("[code] is your OTP for HDFC", Redactor.clean("482913 is your OTP for HDFC"))
        assertTrue(Redactor.clean("verification code: 7719").contains("[code]"))
    }

    @Test fun masksCardsOnlyWhenLuhnValid() {
        assertEquals("card [card] expires", Redactor.clean("card 4111 1111 1111 1111 expires"))
        assertFalse(Redactor.clean("ref 1234 5678 9012 3456").contains("[card]"))
    }

    @Test fun masksKeysAndTokens() {
        assertEquals("key [key]", Redactor.clean("key nvapi-AbCdEfGhIjKlMnOpQrStUv123"))
        assertEquals("use [key] now", Redactor.clean("use AIzaSyA1234567890abcdefghijklmnopqrstu now"))
        assertEquals("password: [secret]", Redactor.clean("password: hunter22x"))
    }

    @Test fun masksIndianIds() {
        assertEquals("pay [upi id] now", Redactor.clean("pay ravi.k@okhdfcbank now"))
        assertEquals("mail ravi@gmail.com", Redactor.clean("mail ravi@gmail.com"))
        assertEquals("PAN [pan]", Redactor.clean("PAN ABCDE1234F"))
        assertEquals("aadhaar [aadhaar]", Redactor.clean("aadhaar 2345 6789 0123"))
        assertEquals("a/c [account no]", Redactor.clean("a/c 50100123456789"))
    }

    @Test fun keepsOrdinaryText() {
        val s = "Book a table for 4 at 8 pm on 2026-12-20, budget ₹2,500. Call 9876543210."
        assertEquals(s, Redactor.clean(s))
    }

    @Test fun swapsNameAndRestores() {
        val names = Redactor.namesOf("Pavith Kumar")
        val c = Redactor.clean("Remind Pavith that pavith kumar's meeting moved", names)
        assertEquals("Remind [name] that [name]'s meeting moved", c)
        assertEquals("Sure, Pavith Kumar.", Redactor.restore("Sure, [name].", "Pavith Kumar"))
    }
}
