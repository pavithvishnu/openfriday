package app.openfriday.parsing

import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.assertEquals

class ReceiptParserTest {
    @Test fun restaurantBill() {
        val r = ReceiptParser.parse(
            """
            TAX INVOICE
            MEGHANA FOODS
            Koramangala, Bengaluru
            GSTIN 29ABCDE1234F1Z5
            Date: 14/12/2026  Time 21:05
            Chicken Biryani   2   640.00
            Sub Total              640.00
            CGST 2.5%               16.00
            SGST 2.5%               16.00
            Grand Total            672.00
            Thank you, visit again
            """.trimIndent(),
        )
        assertEquals("Meghana Foods", r.merchant)
        assertEquals(67200L, r.totalPaise)
        assertEquals(LocalDate.of(2026, 12, 14), r.date)
    }

    @Test fun totalOnNextLineAndMonthName() {
        val r = ReceiptParser.parse(
            """
            More Supermarket
            Bill No 12345  16-Dec-2026
            Total Qty 7
            You saved 45.00
            NET PAYABLE
            ₹ 1,234.50
            """.trimIndent(),
        )
        assertEquals("More Supermarket", r.merchant)
        assertEquals(123450L, r.totalPaise)
        assertEquals(LocalDate.of(2026, 12, 16), r.date)
    }
}
