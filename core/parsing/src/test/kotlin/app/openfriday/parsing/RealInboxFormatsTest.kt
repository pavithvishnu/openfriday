package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real Indian bank SMS wording; names, numbers and digits replaced. */
class RealInboxFormatsTest {
    @Test fun everyInboxFormatIsReadOrIgnored() {
        val now = 1_765_700_000_000L
        val samples = listOf(
            "VM-HDFCBK-S" to "Sent Rs.1250.50 From HDFC Bank A/C *4321 To SWIGGY On 15/12/26 Ref 534912345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            "VM-HDFCBK-T" to "Sent Rs.150.00 From HDFC Bank A/C *4321 To abc@ybl On 15/12/26 Ref 534912345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            "VM-HDFCBK-S" to "UPI Mandate: Sent Rs.5000.00 from HDFC Bank A/c 4321 To Indian Clearing Corpor 15/12/26 Ref 534912345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            "VM-HDFCBK-S" to "Paid INR 349 On HDFC Bank Card 5678 at RAZ*Swiggy on 15-DEC-26 09:30 PM Bal INR 4500 Not You? Call 18002586161/SMS BLOCK CC 5678 to 7308080808",
            "VM-HDFCBK-S" to "Withdrawn Rs.2000 From HDFC Bank Card x5678 At MG ROAD ATM On 2026-12-15:10:20:30 Bal Rs.120000.50 Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808",
            "VM-HDFCBK-S" to "PAYMENT ALERT! INR 1500.00 deducted from HDFC Bank A/C No 4321 towards BAJAJ FINANCE UMRN: HDFC7020000000001234",
            "VM-HDFCBK-S" to "Update! INR 85,000.00 deposited in HDFC Bank A/c XX4321 on 15-DEC-26 for NEFT Cr-CITI0000001-ACME LTD-USER-CITIN26123456.Avl bal INR 1,20,000.00. Cheque deposits in A/C are subject to clearing",
            "VM-HDFCBK-S" to "HDFC Bank Cardmember, Payment of Rs 4500 was credited to your card ending 5678 on 15/DEC/2026.",
            "VM-HDFCBK-S" to "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 4500.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 5678 ON 5-12-2026.YOUR AVAILABLE LIMIT IS RS. 150000.00",
            "VM-HDFCBK-S" to "E-Mandate! Rs.199.00 will be deducted on 20/12/26, 00:00:00 For Netflix mandate UMN abc@hdfcbank Maintain Balance -HDFC Bank",
            "VM-HDFCBK-S" to "Update: Rs. 650.00 UPI mandate to Google Play has been cancelled from HDFC Bank A/c x4321. UMN: abc@hdfcbank",
            "VM-HDFCBK-S" to "RAVI from HDFC Bank tried reaching you regarding your loan of Rs 500000. Call 9999999999",
            "VM-CANBNK-S" to "Dear Customer, Acct XXXX1234 Dr. INR 412.50 on 15/12/26 to Swiggy Ltd; UPI: 534912345678; Bal INR 5,432.10.Not you?SMS BLOCKUPI to 9901771222-CanaraBank",
            "AX-ICICIT-S" to "Rs. 1,299.00 debited from ICICI Bank Acc XX123 on 15-Dec-26 MIN*RAZ Wixco. Bal Rs. 45,000.00. If not you call 18002662 or SMS BLOCK 123 to 9215676766",
            "AX-ICICIT-S" to "ICICI Bank Acc XX123 debited Rs. 12,000.00 on 15-Dec-26 InfoBIL*INFT*FLG9.Avl Bal Rs. 33,000.00.To dispute call 18002662 or SMS BLOCK 123 to 9215676766",
            "AX-ICICIT-S" to "Dear Customer, Acct XX123 is credited with Rs 5.00 on 15-Dec-26 from RAVI. UPI:534912345678-ICICI Bank.",
            "AX-ICICIT-S" to "Dear Customer, Payment of INR 12,000.00 has been received on your ICICI Bank Credit Card Account 4xxx1234 on 15-DEC-26.Thank you.",
            "AX-ICICIT-S" to "ICICI Bank SAVINGS Account XX123 will be debited for Rs 299.00 on 20-Dec-26 towards Autopay for Spotify, UPI Mandate, RRN 123456789012",
            "AX-ICICIT-S" to "We have activated Standing Instruction on ICICI Bank Debit Card XX1234 for Rs 500 for Amazon.",
        )
        for ((s, b) in samples) {
            val r = SmsParser.parse(s, b, now)
            val t = (r as? SmsParseResult.Transaction)?.tx
            assertTrue("$b -> $r", r !is SmsParseResult.Unrecognized)
            if (b.contains("will be") || b.contains("cancelled") || b.contains("tried reaching") || b.contains("activated")) {
                assertTrue("$b -> $r", r is SmsParseResult.Ignored)
            } else {
                assertTrue("$b -> $r", t != null && t.amountPaise > 0)
            }
        }
    }

    @Test fun canaraDrIsDebitWithPayee() {
        val t = (SmsParser.parse("VM-CANBNK-S", "Dear Customer, Acct XXXX1234 Dr. INR 412.50 on 15/12/26 to Swiggy Ltd; UPI: 534912345678; Bal INR 5,432.10.Not you?SMS BLOCKUPI to 9901771222-CanaraBank", 0L) as SmsParseResult.Transaction).tx
        assertEquals(Direction.DEBIT, t.direction); assertEquals(41_250L, t.amountPaise); assertEquals("Swiggy Ltd", t.counterparty)
    }

    @Test fun cardBillPaymentIsTransfer() {
        val t = (SmsParser.parse("VM-HDFCBK-S", "HDFC Bank Cardmember, Payment of Rs 4500 was credited to your card ending 5678 on 15/DEC/2026.", 0L) as SmsParseResult.Transaction).tx
        assertTrue(t.selfTransferHint)
    }
}
