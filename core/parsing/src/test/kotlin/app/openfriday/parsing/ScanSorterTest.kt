package app.openfriday.parsing

import app.openfriday.parsing.ScanSorter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ScanSorterTest {
    private val bill = "SAMPLE STORES\nTax Invoice\nDate: 12/11/2026\nRice 5kg 410.00\nOil 1L 180.00\nGrand Total 590.00\nThank you"
    private val card = "WARRANTY CARD\nProduct: MIXER GRINDER 750W\nDealer: SAMPLE ELECTRONICS\nDate of purchase: 03/10/2026\nThis product carries a warranty of 2 years from the date of purchase.\nService within 7 days."
    private val strip = "SAMPLOL 650\nParacetamol Tablets IP 650 mg\nEach uncoated tablet contains\nBatch No. AB1234\nMFG. 08/2025\nEXP. 07/2028"

    @Test fun readsABill() {
        val s = ScanSorter.read(bill)
        assertEquals(Kind.BILL, s.kind)
        assertEquals(59_000L, s.totalPaise)
        assertEquals("Sample Stores", s.name)
        assertEquals(LocalDate.of(2026, 11, 12), s.date)
    }

    @Test fun readsAWarrantyCard() {
        val s = ScanSorter.read(card)
        assertEquals(Kind.WARRANTY, s.kind)
        assertEquals("Mixer Grinder 750W", s.name)
        assertEquals("Sample Electronics", s.shop)
        assertEquals(24, s.months)
        assertEquals(LocalDate.of(2026, 10, 3), s.date)
    }

    @Test fun readsAMedicineStrip() {
        val s = ScanSorter.read(strip)
        assertEquals(Kind.MEDICINE, s.kind)
        assertEquals("Samplol 650", s.name)
        assertEquals(YearMonth.of(2028, 7), s.expires)
    }

    @Test fun readsExpiryWithAMonthName() =
        assertEquals(YearMonth.of(2027, 8), ScanSorter.read("Samplecort 5 mg\nTablets\nExp AUG 2027", Kind.MEDICINE).expires)

    /** A bill that mentions a warranty, or a pharmacy bill, is still a bill. */
    @Test fun aTotalMeansABill() {
        assertEquals(Kind.BILL, ScanSorter.kindOf("Sample Mart\nPhone case\n1 year warranty\nTotal 499.00"))
        assertEquals(Kind.BILL, ScanSorter.kindOf("Sample Pharmacy\nTab 650 mg batch A1 exp 07/28\nNet amount 45.00"))
    }

    @Test fun thePersonCanOverrideTheGuess() = assertEquals(Kind.WARRANTY, ScanSorter.read(bill, Kind.WARRANTY).kind)

    @Test fun nothingReadableIsNotUseful() = assertFalse(ScanSorter.read("~~").useful)
}
