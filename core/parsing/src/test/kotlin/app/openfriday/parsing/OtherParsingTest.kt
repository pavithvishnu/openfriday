package app.openfriday.parsing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantTidyTest {
    @Test fun tidy() {
        assertEquals("Spotify", MerchantNormalizer.tidy("Spotify P For Retrieval"))
        assertEquals("Airtel Bank", MerchantNormalizer.tidy("Airtel Bank Limi"))
        assertEquals("Acme Foods", MerchantNormalizer.tidy("Acme Foods Pvt Ltd"))
        assertEquals("Netflix", MerchantNormalizer.tidy("Netflix"))
        assertEquals("ICICI Bank card ••7001", MerchantNormalizer.tidy("ICICI Bank card ••7001"))
        assertEquals("Spotify", MerchantNormalizer.displayName("SPOTIFY P FOR RETRIEVAL"))
    }
}

class MoneyTest {
    @Test fun parse() {
        assertEquals(125050L, Money.parseToPaise("1,250.50"))
        assertEquals(12500000L, Money.parseToPaise("1,25,000"))
        assertEquals(50L, Money.parseToPaise("0.5"))
        assertNull(Money.parseToPaise("abc"))
    }

    @Test fun format() {
        assertEquals("₹1,23,456.78", Money.formatInr(12345678))
        assertEquals("₹999.00", Money.formatInr(99900))
        assertEquals("₹1,00,00,000", Money.formatInr(1_000_000_000, showPaise = false))
        assertEquals("-₹50.00", Money.formatInr(-5000))
    }
}

class NotificationParserTest {
    private val t = 1_765_700_000_000L

    @Test fun bankAppOffersAreNotPayments() {
        assertEquals(null, NotificationParser.parse("com.csam.icici.bank.imobile", "Make Year End Nights special", "Get a pre-approved personal loan up to Rs 19,80,000. Apply now", t))
    }

    @Test fun largeNotificationWithoutAccountIsHeld() {
        val p = ParsedTransaction(1_98_00_000_00L, Direction.DEBIT, null, InstrumentType.UPI_APP, null, "Someone", null, null, null, t, CaptureSource.NOTIFICATION, NotificationParser.GPAY)
        assert(ParseConfidence.doubts(p).isNotEmpty())
    }

    @Test fun gpayPaid() {
        val tx = NotificationParser.parse(NotificationParser.GPAY, "₹250 paid to Swiggy", "Paid via HDFC Bank ••1234", t)
        assertNotNull(tx)
        assertEquals(25000L, tx!!.amountPaise)
        assertEquals(Direction.DEBIT, tx.direction)
        assertEquals("Swiggy", tx.counterparty)
        assertEquals("1234", tx.last4)
    }

    @Test fun gpayReceived() {
        val tx = NotificationParser.parse(NotificationParser.GPAY, "Rahul Sharma sent you ₹1,000", "Tap to view", t)!!
        assertEquals(Direction.CREDIT, tx.direction)
        assertEquals("Rahul Sharma", tx.counterparty)
        assertEquals(100000L, tx.amountPaise)
    }

    @Test fun amazonPay() {
        val tx = NotificationParser.parse(NotificationParser.AMAZON, "Payment successful", "Payment of ₹349 to Blinkit was successful", t)!!
        assertEquals(34900L, tx.amountPaise)
        assertEquals("Blinkit", tx.counterparty)
        assertEquals(Direction.DEBIT, tx.direction)
    }

    @Test fun phonepeReceived() {
        val tx = NotificationParser.parse(NotificationParser.PHONEPE, "Received ₹500", "Received ₹500 from Anil Kumar", t)!!
        assertEquals(Direction.CREDIT, tx.direction)
        assertEquals("Anil Kumar", tx.counterparty)
    }

    @Test fun samsungWallet() {
        val tx = NotificationParser.parse(NotificationParser.SAMSUNG_WALLET, "Samsung Wallet", "₹1,200 spent at Croma", t)!!
        assertEquals("Croma", tx.counterparty)
    }

    @Test fun ignoresRequestsAndOrders() {
        assertNull(NotificationParser.parse(NotificationParser.GPAY, "Payment request", "Rahul requested ₹200", t))
        assertNull(NotificationParser.parse(NotificationParser.AMAZON, "Shipped", "Your order of ₹499 has shipped", t))
        assertNull(NotificationParser.parse("com.whatsapp", "Rahul", "paid ₹200 to you", t))
    }

    @Test fun bankAppUsesSmsParser() {
        val tx = NotificationParser.parse("com.csam.icici.bank.imobile", "Transaction alert",
            "ICICI Bank Acct XX123 debited for Rs 500.00 on 14-Dec-26; SWIGGY credited. UPI:434512345678.", t)!!
        assertEquals(CaptureSource.NOTIFICATION, tx.source)
        assertEquals(Bank.ICICI, tx.bank)
        assertEquals("SWIGGY", tx.counterparty)
    }
}

class MerchantAndCategoryTest {
    @Test fun normalize() {
        assertEquals("Swiggy", MerchantNormalizer.displayName("SWIGGY LIMITED"))
        assertEquals("Swiggy", MerchantNormalizer.displayName(null, "swiggy@hdfcbank"))
        assertEquals("Netflix", MerchantNormalizer.displayName("ACH*NETFLIX"))
        assertEquals("Amazon Pay", MerchantNormalizer.displayName("AMAZON PAY INDIA"))
        assertEquals("swiggy", MerchantNormalizer.key("Swiggy"))
    }

    @Test fun builtInRules() {
        val c = Categorizer(emptyList())
        assertEquals("Food", c.categorize("SWIGGY", null, Direction.DEBIT, false).categoryName)
        assertEquals("Transport", c.categorize("UBER INDIA", null, Direction.DEBIT, false).categoryName)
        assertEquals("Investments", c.categorize("Groww", null, Direction.DEBIT, false).categoryName)
        assertEquals("Other", c.categorize("Ramesh Stores", null, Direction.DEBIT, false).categoryName)
        assertEquals("Income", c.categorize("ACME CORP", null, Direction.CREDIT, false).categoryName)
        val t = c.categorize("HDFC", null, Direction.CREDIT, true)
        assertEquals("Transfers", t.categoryName)
        assertTrue(t.isTransfer)
    }

    @Test fun learnedRuleWins() {
        val rules = listOf(CategoryRule(CategoryRule.MatchType.MERCHANT, "ramesh stores", "x", true).copy(pattern = "rameshstores", categoryName = "Groceries"))
        val c = Categorizer(rules)
        val d = c.categorize("RAMESH STORES", null, Direction.DEBIT, false)
        assertEquals("Groceries", d.categoryName)
        assertNotNull(d.fromRule)
    }
}

class DuplicateMatcherTest {
    private fun cap(src: CaptureSource, at: Long, ref: String? = null, last4: String? = null, amt: Long = 50000) =
        DuplicateMatcher.Capture(amt, Direction.DEBIT, at, src, ref, last4)

    @Test fun smsAndNotificationMerge() {
        assertTrue(DuplicateMatcher.isSamePayment(cap(CaptureSource.SMS, 0, "434512345678", "1234"), cap(CaptureSource.NOTIFICATION, 90_000, null, "1234")))
    }

    @Test fun differentRefsAreDifferent() {
        assertFalse(DuplicateMatcher.isSamePayment(cap(CaptureSource.SMS, 0, "111111111111"), cap(CaptureSource.SMS, 1000, "222222222222")))
    }

    @Test fun partialRefMatches() {
        assertTrue(DuplicateMatcher.isSamePayment(cap(CaptureSource.SMS, 0, "434512345678"), cap(CaptureSource.NOTIFICATION, 0, "12345678")))
    }

    @Test fun twoTeaPaymentsTenMinutesApart() {
        assertFalse(DuplicateMatcher.isSamePayment(cap(CaptureSource.SMS, 0), cap(CaptureSource.SMS, 600_000)))
    }

    @Test fun outsideWindow() {
        assertFalse(DuplicateMatcher.isSamePayment(cap(CaptureSource.SMS, 0), cap(CaptureSource.NOTIFICATION, 3_600_000)))
    }
}

class RecurringAndSpendTest {
    private val day = 86_400_000L

    @Test fun monthlyNetflix() {
        val p = (0 until 4).map { Payment("netflix", "Netflix", 64900, it * 30 * day + (it % 2) * day) }
        val r = RecurringDetector.detect(p)
        assertEquals(1, r.size)
        assertEquals(Cycle.MONTHLY, r[0].cycle)
        assertEquals(64900L, r[0].amountPaise)
    }

    @Test fun irregularIsNotRecurring() {
        val p = listOf(0L, 3L, 19L, 50L).map { Payment("swiggy", "Swiggy", 40000, it * day) }
        assertTrue(RecurringDetector.detect(p).isEmpty())
    }

    @Test fun budgetThresholds() {
        assertEquals(80, SpendRules.crossedThreshold(7000, 8500, 10000))
        assertEquals(100, SpendRules.crossedThreshold(7000, 10500, 10000))
        assertNull(SpendRules.crossedThreshold(8500, 9000, 10000))
    }

    @Test fun unusual() {
        assertTrue(SpendRules.isUnusual(150000, listOf(40000, 45000, 50000)))
        assertFalse(SpendRules.isUnusual(60000, listOf(40000, 45000, 50000)))
        assertFalse(SpendRules.isUnusual(150000, listOf(40000)))
    }

    @Test fun brief() {
        val b = BriefComposer.compose(
            BriefComposer.Input(123400, "Food", 2_000_000, 3_000_000, emptyList(),
                listOf(BriefComposer.BillDue("Netflix", 64900, DateParser.parseToEpochMillis("20-12-2026")!!)), false),
        )
        assertEquals("Yesterday you spent ₹1,234, mostly on food.", b.lines[0])
        assertEquals("This month: ₹20,000 spent, ₹10,000 of budget left.", b.lines[1])
        assertEquals("Netflix (₹649) due Sun 20 Dec.", b.lines[2])
    }
}
