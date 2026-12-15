package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EmailAlertParserTest {
    private val now = 1_765_700_000_000L

    @Test fun hdfcUpiDebitHtml() {
        val html = """
            <html><head><style>p{color:red}</style></head><body><table><tr><td>
            <p>Dear Customer,</p>
            <p>Rs.250.00 has been debited from account **1234 to VPA chaiwala@okaxis RAMESH TEA STALL on 15-12-26.</p>
            <p>Your UPI transaction reference number is 534912345678.</p>
            <p>If you did not authorize this transaction, please report it immediately by calling 18002586161 or SMS BLOCK UPI to 7308080808.</p>
            <p>Never share your OTP, PIN or password with anyone.</p>
            <p>Warm Regards,<br>HDFC Bank</p></td></tr></table></body></html>
        """.trimIndent()
        val tx = EmailAlertParser.parse("HDFC Bank InstaAlerts <alerts@hdfcbank.bank.in>", "You have done a UPI txn. Check details!", html, now)
        assertNotNull(tx); tx!!
        assertEquals(25_000L, tx.amountPaise)
        assertEquals(Direction.DEBIT, tx.direction)
        assertEquals(Bank.HDFC, tx.bank)
        assertEquals(CaptureSource.EMAIL, tx.source)
        assertEquals("1234", tx.last4)
        assertEquals("534912345678", tx.refNo)
    }

    @Test fun iciciCredit() {
        val body = "Dear Customer,\n\nYour ICICI Bank Account XX567 has been credited with INR 1,200.00 on 15-Dec-26. Info: UPI/534900001111/FROM ANITA. The Available Balance is INR 45,000.00.\n\nPlease call our customer care if you have not done this transaction."
        val tx = EmailAlertParser.parse("alert@icicibank.com", "Transaction alert", body, now)
        assertNotNull(tx); tx!!
        assertEquals(120_000L, tx.amountPaise)
        assertEquals(Direction.CREDIT, tx.direction)
        assertEquals(Bank.ICICI, tx.bank)
    }

    @Test fun canaraDebit() {
        val body = "An amount of INR 99.00 has been DEBITED to your account XXX890 on 15/12/2026 towards UPI/534911112222/SWIGGY. Total Avail.bal INR 10,000.00. - Canara Bank"
        val tx = EmailAlertParser.parse("canarabank@canarabank.com", null, body, now)
        assertNotNull(tx)
        assertEquals(9_900L, tx!!.amountPaise)
        assertEquals(Direction.DEBIT, tx.direction)
    }

    @Test fun offersAndOtherSendersIgnored() {
        assertNull(EmailAlertParser.parse("offers@hdfcbank.net", "Pre-approved loan", "<p>Get a pre-approved loan of up to Rs 5,00,000. Apply now!</p>", now))
        assertNull(EmailAlertParser.parse("orders@amazon.in", "Order", "Rs 500 debited for your order", now))
        assertNull(EmailAlertParser.parse("alerts@hdfcbank.net", "OTP", "Your OTP for transaction of Rs 500 is 123456", now))
    }
}
