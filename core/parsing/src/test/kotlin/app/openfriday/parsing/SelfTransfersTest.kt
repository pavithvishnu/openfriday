package app.openfriday.parsing

import app.openfriday.parsing.SelfTransfers.Leg
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class SelfTransfersTest {
    private val hdfc = 1L
    private val icici = 2L
    private val me = listOf("Asha Menon")
    private fun min(n: Int) = n * 60_000L
    private fun out(id: Long, name: String?, ref: String? = null, at: Long = 0, account: Long? = hdfc, amount: Long = 5_000_00) =
        Leg(id, amount, Direction.DEBIT, at, account, name, ref)
    private fun into(id: Long, name: String?, ref: String? = null, at: Long = min(1), account: Long? = icici, amount: Long = 5_000_00) =
        Leg(id, amount, Direction.CREDIT, at, account, name, ref)
    private fun ids(vararg legs: Leg, own: List<String> = emptyList()) = SelfTransfers.find(legs.toList(), own).ids

    @Test fun sameReferenceInTwoOwnAccounts() {
        val r = SelfTransfers.find(listOf(out(1, "Asha Menon", "434512345678"), into(2, "ASHA MENON K", "434512345678")), emptyList())
        assertEquals(setOf(1L, 2L), r.ids)
        assertEquals(setOf("Asha Menon"), r.learnedNames)
    }

    @Test fun learnedNameExplainsPaymentWithoutOtherSide() =
        assertEquals(setOf(1L, 2L, 3L), ids(out(1, "Asha Menon", "434512345678"), into(2, "Asha Menon", "434512345678"), out(3, "ASHA MENON", "999912345678", amount = 100)))

    @Test fun differentNamesAreNotLearned() =
        assertTrue(SelfTransfers.find(listOf(out(1, "Leela Menon", "434512345678"), into(2, "Asha Menon", "434512345678")), emptyList()).learnedNames.isEmpty())

    @Test fun ownNameAloneIsEnough() {
        assertEquals(setOf(1L), ids(out(1, "Asha Menon", account = null), own = me))
        assertTrue(ids(out(1, "Asha Menon Stores"), out(2, "Leela Menon"), own = me).isEmpty())
    }

    @Test fun unnamedSidesCloseInTime() {
        assertEquals(setOf(1L, 2L), ids(out(1, null), into(2, null)))
        assertTrue(ids(out(1, null), into(2, null, at = min(45))).isEmpty())
        assertEquals(setOf(1L, 2L), ids(out(1, "Asha Menon"), into(2, null, at = min(120)), own = me))
    }

    @Test fun payingOneFriendAndGettingTheSameFromAnotherIsNotATransfer() {
        assertTrue(ids(out(1, "Rahul"), into(2, "Priya")).isEmpty())
        assertTrue(ids(out(1, "Rahul", "434512345678"), into(2, "Rahul", "434512340000")).isEmpty())
        assertTrue(ids(out(1, null, "434512345678"), into(2, null, "434512340000")).isEmpty())
    }

    @Test fun refundsToTheSameAccountOrACardPaymentAreNot() {
        assertTrue(ids(out(1, "Swiggy", "434512345678"), into(2, "Swiggy", "434512345678", account = hdfc)).isEmpty())
        assertTrue(ids(out(1, null, account = null), into(2, null)).isEmpty())
    }

    @Test fun eachSideIsUsedOnce() =
        assertEquals(setOf(1L, 2L), ids(out(1, null), into(2, null), out(3, null, at = min(20))))

    @Test fun namesAsBanksPrintThem() {
        val own = listOf("Asha Menon")
        listOf("ASHA MENON", "Mrs Asha Menon", "MENON ASHA", "K ASHA MENON", "ashamenon").forEach { assertTrue(it, SelfTransfers.isOwnName(it, own)) }
        assertTrue(SelfTransfers.isOwnName("ASHALATHA MENO", listOf("Ashalatha Menon")))
        listOf("Asha", "ASHA M", "Asha Menon Traders", "Leela Menon", "ashamenon99", "", null).forEach { assertFalse("$it", SelfTransfers.isOwnName(it, own)) }
        assertFalse(SelfTransfers.isOwnName("Asha Menon K", listOf("Asha Menon P")))
    }

    private fun card(id: Long, name: String? = null, ref: String? = null, at: Long = 0) =
        Leg(id, 5_000_00, Direction.CREDIT, at, null, name, ref, cardId = 9)

    @Test fun cardBillAndBankDebit() {
        assertEquals(setOf(1L, 2L), ids(out(1, "Billdesk", "434512345678"), card(2, ref = "999912345678", at = min(24 * 60))))
        assertEquals(setOf(1L), ids(out(1, "ICICI Bank Credit Card")))
        assertEquals(setOf(1L), ids(out(1, "Cred Club")))
        assertTrue(ids(out(1, "Rahul"), card(2)).isEmpty())
        assertTrue(ids(out(1, "Billdesk"), card(2, name = "Amazon")).isEmpty())
        assertTrue(ids(out(1, "Billdesk")).isEmpty())
    }

    @Test fun moneyReceivedOnCardIsBillPaymentUnlessRefund() {
        assertTrue(sms("AD-ICICIT-S", "Dear Customer, Payment of Rs 5,000.00 has been received for your ICICI Bank Credit Card XX5678 on 14-Dec-26.").selfTransferHint)
        assertTrue(sms("VM-HDFCBK-S", "Rs.5000.00 credited on HDFC Bank Credit Card XX5678 on 14/12/26.").selfTransferHint)
        assertFalse(sms("VM-HDFCBK-S", "Refund of Rs.500.00 credited on HDFC Bank Credit Card XX5678 on 14/12/26.").selfTransferHint)
        assertFalse(sms("AD-ICICIT-S", "Rs 500.00 credited to ICICI Bank Card XX5678 on 14-Dec-26 from AMAZON.").selfTransferHint)
    }

    private fun sms(sender: String, body: String) = (SmsParser.parse(sender, body, 0) as SmsParseResult.Transaction).tx

    /** From the two banks' own messages through to the match. */
    @Test fun realMessagesPair() {
        val a = sms("VM-HDFCBK-S", "Sent Rs.5000.00\nFrom HDFC Bank A/C *1234\nTo ASHA MENON\nOn 14/12/26\nRef 434512345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        val b = sms("AD-ICICIT-S", "Dear Customer, Acct XX567 is credited with Rs 5000.00 on 14-Dec-26 from ASHA MENON. UPI:434512345678-ICICI Bank.")
        assertFalse(a.selfTransferHint)
        fun leg(id: Long, account: Long, p: ParsedTransaction) =
            Leg(id, p.amountPaise, p.direction, p.occurredAt, account, MerchantNormalizer.displayName(p.counterparty, p.upiId), p.refNo)
        assertEquals(setOf(1L, 2L), ids(leg(1, hdfc, a), leg(2, icici, b)))
    }

    @Test fun otherAccountInMessage() {
        val t = sms("VM-HDFCBK", "IMPS INR 5,000.00 sent from HDFC Bank A/c XX1234 on 14-12-26 To A/c xxxxxxxx5678 Ref-434512345678 Not you? Call 18002586161")
        assertEquals("1234", t.last4)
        assertEquals("5678", t.otherLast4)
        assertNull(sms("VM-HDFCBK-S", "Sent Rs.500.00\nFrom HDFC Bank A/C *1234\nTo SWIGGY\nOn 14/12/26\nRef 434512345678").otherLast4)
    }
}
