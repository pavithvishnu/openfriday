package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BillDatesTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun endOfMonthBillsDontDrift() {
        val feb = BillDates.next(d("2027-01-31"), "MONTHLY", 31)
        assertEquals(d("2027-02-28"), feb)
        assertEquals(d("2027-03-31"), BillDates.next(feb, "MONTHLY", 31))
        assertEquals(d("2027-03-30"), BillDates.next(feb, "MONTHLY", 30))
        assertEquals(d("2027-02-05"), BillDates.next(d("2027-01-05"), "MONTHLY"))
        assertEquals(d("2027-01-12"), BillDates.next(d("2027-01-05"), "WEEKLY"))
        assertEquals(d("2028-02-29"), BillDates.next(d("2027-02-28"), "YEARLY", 29))
    }

    private fun pay(on: String, name: String, rupees: Long, id: Long? = null) = BillDates.Payment(d(on), name, id, rupees * 100)

    @Test fun findsThePaymentThatSettledABill() {
        val list = listOf(pay("2027-01-05", "City Power Board", 900), pay("2027-02-07", "City Power Board", 950), pay("2027-02-07", "Tea shop", 950))
        assertEquals(d("2027-02-07"), BillDates.paidBy("Power bill", null, 90000, d("2027-02-05"), "MONTHLY", list)?.on)
        assertNull(BillDates.paidBy("Water", null, 90000, d("2027-02-05"), "MONTHLY", list))
        assertNull(BillDates.paidBy("Power bill", null, 500000, d("2027-02-05"), "MONTHLY", list))
    }

    @Test fun merchantIdWins() {
        val list = listOf(pay("2027-02-04", "Netflix", 199, id = 7), pay("2027-02-04", "Netflix gift", 199, id = 8))
        assertEquals(7L, BillDates.paidBy("Netflix", 7, 19900, d("2027-02-05"), "MONTHLY", list)?.merchantId)
        assertNull(BillDates.paidBy("Netflix", 9, 19900, d("2027-02-05"), "MONTHLY", list))
    }
}
