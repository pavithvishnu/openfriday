package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GainsImportTest {
    @Test fun growwStocksPnl() {
        val rows = listOf(
            listOf("Realised P&L Report"),
            listOf("Client code", "ABC123"),
            listOf(),
            listOf("Stock name", "ISIN", "Quantity", "Buy date", "Buy price", "Buy value", "Sell date", "Sell price", "Sell value", "Realised P&L"),
            listOf("Tata Motors", "INE155A01022", "10", "12-06-2023", "560.5", "5605", "15-07-2025", "690", "6900", "1295"),
            listOf("Infosys", "INE009A01021", "5", "45231", "", "7000", "2025-02-10", "", "9000", "2000"),
            listOf("Total", "", "", "", "", "", "", "", "", "3295"),
        )
        val r = GainsImport.parseTable(rows)
        assertEquals(2, r.size)
        assertEquals(LocalDate.of(2023, 6, 12), r[0].buyDate)
        assertEquals(690.0, r[0].sellPrice, 1e-9)
        assertEquals(LocalDate.of(2023, 11, 1), r[1].buyDate) // Excel serial
        assertEquals(1400.0, r[1].buyPrice, 1e-9)
    }

    @Test fun mfCapitalGains() {
        val rows = listOf(
            listOf("Scheme Name", "Folio Number", "ISIN", "Matched Quantity", "Purchase Date", "Purchase Price", "Redeem Date", "Redeem Price"),
            listOf("Parag Parikh Flexi Cap Fund Direct Growth", "123", "INF879O01027", "12.345", "05-Jan-2022", "45.1", "10-Aug-2025", "88.2"),
        )
        val r = GainsImport.parseTable(rows).single()
        assertTrue(r.isFund)
        assertEquals(LocalDate.of(2022, 1, 5), r.buyDate)
        assertEquals(LocalDate.of(2025, 8, 10), r.sellDate)
    }

    @Test fun holdingsSheetIsNotGains() {
        assertTrue(GainsImport.parseTable(listOf(listOf("Stock name", "Quantity", "Avg price"), listOf("TCS", "2", "3500"))).isEmpty())
    }
}

class GainsDateTest {
    @Test fun dates() {
        assertEquals(LocalDate.of(2025, 7, 15), GainsImport.date("15-JUL-2025"))
        assertEquals(LocalDate.of(2025, 7, 15), GainsImport.date("15 July 2025"))
        assertEquals(LocalDate.of(2025, 7, 15), GainsImport.date("15-07-2025 10:30:00"))
        assertEquals(LocalDate.of(2025, 7, 15), GainsImport.date("2025-07-15T00:00:00"))
        assertEquals(LocalDate.of(2025, 7, 5), GainsImport.date("05/07/25"))
    }
}
