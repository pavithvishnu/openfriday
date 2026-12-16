package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Test

class AutopayTest {
    private fun autopay(sender: String, body: String) =
        (SmsParser.parse(sender, body, 1_765_000_000_000L) as SmsParseResult.Transaction).tx.autopay

    @Test fun marksMandateDebits() {
        assertEquals(true, autopay("VM-HDFCBK-S", "UPDATE: INR 25,000.00 debited from HDFC Bank XX4321 on 14-OCT-26. Info: ACH D- ZERODHA BROKING. Avl bal:INR 1,95,000.00"))
        assertEquals(true, autopay("VM-HDFCBK-S", "UPI-Mandate: For Rs. 10000.00 To Indian Clearing Corp Ref 534912345678 Not you? Call 18002586161/ SMS BLOCK UPI to 7308080808 -HDFC Bank"))
        assertEquals(false, autopay("JM-ICICIT-S", "ICICI Bank Acct XX123 debited for Rs 250.00 on 14-Jul-26; SWIGGY credited. UPI:534912345678. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766."))
    }
}
