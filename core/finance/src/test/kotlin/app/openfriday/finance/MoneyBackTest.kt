package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyBackTest {
    @Test fun matchesByNameAndAmount() {
        val e = MoneyBack.Expected(1, MoneyBack.Kind.LENT, "Ravi Kumar", 150_000, 1000)
        val credits = listOf(
            MoneyBack.Credit(10, 150_000, 500, "RAVI KUMAR"), // before it was lent
            MoneyBack.Credit(11, 150_000, 2000, "Anu"),
            MoneyBack.Credit(12, 150_100, 3000, "RAVI K"),
        )
        assertEquals(12L, MoneyBack.match(e, credits)?.id)
        assertNull(MoneyBack.match(e, credits.take(2)))
    }

    @Test fun refundWithoutName() {
        val e = MoneyBack.Expected(2, MoneyBack.Kind.REFUND, "Amazon", 89_900, 0)
        assertEquals(5L, MoneyBack.match(e, listOf(MoneyBack.Credit(5, 89_900, 10, "AMZN MKTP")))?.id)
        assertEquals(1_216_666L, MoneyBack.yearly(100_000, 30))
        assertTrue(MoneyBack.priceRise(19_900, 29_900))
    }
}
