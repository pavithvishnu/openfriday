package app.openfriday.parsing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParseConfidenceTest {
    private fun tx(
        amount: Long = 25_000, bank: Bank? = Bank.HDFC, last4: String? = "1234", counterparty: String? = "Swiggy",
        upi: String? = null, ref: String? = null, source: CaptureSource = CaptureSource.SMS,
    ) = ParsedTransaction(amount, Direction.DEBIT, bank, InstrumentType.BANK_ACCOUNT, last4, counterparty, upi, ref, null, 0L, source, "VM-HDFCBK")

    @Test fun normalBankSmsIsClear() = assertTrue(ParseConfidence.isClear(tx()))
    @Test fun atmWithdrawalWithAccountIsClear() = assertTrue(ParseConfidence.isClear(tx(counterparty = null)))
    @Test fun upiAppNotificationIsClear() = assertTrue(ParseConfidence.isClear(tx(bank = null, last4 = null, upi = "shop@okaxis", source = CaptureSource.NOTIFICATION)))

    @Test fun smsWithNoBankOrAccountNeedsACheck() = assertFalse(ParseConfidence.isClear(tx(bank = null, last4 = null)))
    @Test fun nothingIdentifyingNeedsACheck() = assertFalse(ParseConfidence.isClear(tx(last4 = null, counterparty = null, source = CaptureSource.NOTIFICATION)))
    @Test fun bigAmountFromUnknownSenderNeedsACheck() = assertFalse(ParseConfidence.isClear(tx(amount = 7_500_000, bank = null, upi = "x@ybl")))
}
