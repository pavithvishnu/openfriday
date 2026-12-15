package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample messages follow the formats HDFC, ICICI and Canara Bank use. Banks change their wording, so the app keeps
 * a "not parsed" inbox for anything these patterns miss.
 */
class SmsParserTest {
    private val now = 1_765_700_000_000L

    private fun tx(sender: String, body: String): ParsedTransaction {
        val r = SmsParser.parse(sender, body, now)
        assertTrue("expected a transaction, got $r", r is SmsParseResult.Transaction)
        return (r as SmsParseResult.Transaction).tx
    }

    @Test fun hdfcUpiSent() {
        val t = tx("VM-HDFCBK-S", "Sent Rs.500.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 14/12/26\nRef 434512345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals(50000L, t.amountPaise)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals(Bank.HDFC, t.bank)
        assertEquals("1234", t.last4)
        assertEquals("SWIGGY", t.counterparty)
        assertEquals("434512345678", t.refNo)
        assertEquals(InstrumentType.BANK_ACCOUNT, t.instrument)
    }

    @Test fun hdfcCardSpend() {
        val t = tx("AD-HDFCBK", "Spent Rs.1,250.00 On HDFC Bank Card 5678 At AMAZON PAY INDIA On 2026-12-14:10:22:33.Not You? To Block+Reissue Call 18002323232/SMS BLOCK CC 5678 to 7308080808")
        assertEquals(125000L, t.amountPaise)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("5678", t.last4)
        assertEquals("AMAZON PAY INDIA", t.counterparty)
        assertEquals(InstrumentType.CREDIT_CARD, t.instrument)
    }

    @Test fun hdfcUpiDebitInfo() {
        val t = tx("VK-HDFCBK", "UPDATE: INR 1,000.00 debited from HDFC Bank XX1234 on 14-DEC-26. Info: UPI-ZOMATO-zomato@hdfcbank-HDFC0000001-434512345679-PAYMENT. Avl bal:INR 10,000.00")
        assertEquals(100000L, t.amountPaise)
        assertEquals("1234", t.last4)
        assertEquals("ZOMATO", t.counterparty)
        assertEquals(1000000L, t.balancePaise)
        assertEquals("434512345679", t.refNo)
    }

    @Test fun hdfcDeposit() {
        val t = tx("VM-HDFCBK", "Update! INR 5,000.00 deposited in HDFC Bank A/c XX1234 on 14-DEC-26 for NEFT Cr-XXXX-JOHN DOE.Avl bal INR 55,000.00. Cheque deposits in A/C are subject to clearing")
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals(500000L, t.amountPaise)
        assertEquals(5500000L, t.balancePaise)
        assertEquals("JOHN DOE", t.counterparty)
    }

    @Test fun hdfcMoneyReceived() {
        val t = tx("VM-HDFCBK", "Money Received - INR 200.00 in your HDFC Bank A/c xx1234 on 14-12-26 by A/c linked to VPA abc@okicici (UPI Ref No 123456789012).")
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals("abc@okicici", t.upiId)
        assertEquals("123456789012", t.refNo)
    }

    @Test fun iciciUpiDebit() {
        val t = tx("JD-ICICIB", "ICICI Bank Acct XX123 debited for Rs 500.00 on 14-Dec-26; SWIGGY credited. UPI:434512345678. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766.")
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals(Bank.ICICI, t.bank)
        assertEquals("123", t.last4)
        assertEquals("SWIGGY", t.counterparty)
        assertEquals("434512345678", t.refNo)
    }

    @Test fun iciciUpiCredit() {
        val t = tx("JD-ICICIB", "Dear Customer, Acct XX123 is credited with Rs 2,000.00 on 14-Dec-26 from JOHN DOE. UPI:434512345678-ICICI Bank.")
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals(200000L, t.amountPaise)
        assertEquals("JOHN DOE", t.counterparty)
    }

    @Test fun iciciCardSpend() {
        val t = tx("AX-ICICIT", "INR 1,499.00 spent using ICICI Bank Card XX9012 on 14-Dec-26 on AMAZON. Avl Limit: INR 85,000.00. If not you, call 1800 2662/SMS BLOCK 9012 to 9215676766.")
        assertEquals(149900L, t.amountPaise)
        assertEquals("9012", t.last4)
        assertEquals("AMAZON", t.counterparty)
        assertEquals(InstrumentType.CREDIT_CARD, t.instrument)
        assertNull(t.balancePaise)
    }

    @Test fun iciciAchNetflix() {
        val t = tx("VM-ICICIB", "Your ICICI Bank Account XX123 has been debited with INR 799.00 on 14-Dec-26. Info: ACH*NETFLIX. Available Balance is INR 9,000.00")
        assertEquals("NETFLIX", t.counterparty)
        assertEquals(900000L, t.balancePaise)
    }

    @Test fun canaraDebit() {
        val t = tx("CP-CANBNK", "An amount of INR 500.00 has been DEBITED to your account XXX1234 on 14/12/2026 towards UPI/434512345678/SWIGGY. Total Avail.bal INR 12,000.00. - Canara Bank")
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals(Bank.CANARA, t.bank)
        assertEquals("1234", t.last4)
        assertEquals("SWIGGY", t.counterparty)
        assertEquals("434512345678", t.refNo)
        assertEquals(1200000L, t.balancePaise)
    }

    @Test fun canaraPaidThru() {
        val t = tx("VM-CANBNK", "Rs.500.00 paid thru A/C XX1234 on 14-12-26 10:22:33 to SWIGGY, UPI Ref 434512345678. If not done, SMS BLOCKUPI to 9901771222.-Canara Bank")
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals("SWIGGY", t.counterparty)
        assertEquals("434512345678", t.refNo)
    }

    @Test fun canaraCredit() {
        val t = tx("CP-CANBNK", "An amount of INR 2,000.00 has been CREDITED to your account XXX1234 on 14/12/2026 towards UPI/434512345678/RAHUL. Total Avail.bal INR 14,000.00 - Canara Bank")
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals("RAHUL", t.counterparty)
    }

    @Test fun cardStatement() {
        val r = SmsParser.parse("VM-HDFCBK", "HDFC Bank Credit Card XX5678 Statement: Total due Rs.12,345.00, Min due Rs.620.00, Due date 05-01-2027.", now)
        assertTrue(r is SmsParseResult.Statement)
        val s = (r as SmsParseResult.Statement).statement
        assertEquals(1234500L, s.totalDuePaise)
        assertEquals(62000L, s.minDuePaise)
        assertEquals("5678", s.last4)
        assertEquals(DateParser.parseToEpochMillis("05-01-2027"), s.dueDate)
    }

    @Test fun otpIgnored() {
        val r = SmsParser.parse("VM-HDFCBK", "OTP for txn of Rs 500.00 at SWIGGY on HDFC Bank card 5678 is 123456. Valid for 5 mins.", now)
        assertTrue(r is SmsParseResult.Ignored)
    }

    @Test fun failedIgnored() {
        val r = SmsParser.parse("VM-ICICIB", "Your transaction of Rs 500 at SWIGGY using ICICI Bank Card XX9012 has been declined.", now)
        assertTrue(r is SmsParseResult.Ignored)
    }

    @Test fun collectRequestIgnored() {
        val r = SmsParser.parse("VM-HDFCBK", "abc@okicici has requested money from you on HDFC Bank UPI. Rs 500. Ignore if not you.", now)
        assertTrue(r is SmsParseResult.Ignored)
    }

    @Test fun personalSmsIgnored() {
        val r = SmsParser.parse("+919876543210", "Hey, send me Rs 500 for dinner", now)
        assertTrue(r is SmsParseResult.Ignored)
    }

    @Test fun unknownBankFormatGoesToInbox() {
        val r = SmsParser.parse("VM-SBIUPI", "Rs 300 for UPI txn at REF 12 via XYZ", now)
        assertTrue("got $r", r is SmsParseResult.Unrecognized)
    }

    @Test fun cardRepaymentIsTransfer() {
        val t = tx("VM-HDFCBK", "Payment of Rs.12,345.00 has been received on your HDFC Bank Credit Card XX5678 on 04-01-27. Thank you.")
        assertEquals(Direction.CREDIT, t.direction)
        assertTrue(t.selfTransferHint)
    }

    @Test fun promotionalAndShopSmsNotInInbox() {
        val noise = listOf(
            "VM-AIRTEL-P" to "Recharge of Rs 299 gives you 2GB/day. Recharge now: i.airtel.in/x",
            "VM-SWIGGY-P" to "Get Rs 100 off on your next order! Use code HUNGRY",
            "AX-AMAZON-T" to "Your order of Rs.1,299 has shipped and will arrive tomorrow.",
            "VM-JIOINF-T" to "Your bill of Rs 499 has been generated. Due date 20-Dec.",
        )
        for ((sender, body) in noise) {
            val r = SmsParser.parse(sender, body, now)
            assertTrue("$sender got $r", r !is SmsParseResult.Unrecognized && r !is SmsParseResult.Transaction)
        }
    }

    @Test fun businessSenderWithBankWordsStillGoesToInbox() {
        val r = SmsParser.parse("VM-NEWBNK-S", "Rs 500 debited from A/c XX1234 via UPI ref 1234", now)
        assertTrue("got $r", r is SmsParseResult.Unrecognized || r is SmsParseResult.Transaction)
    }
}
