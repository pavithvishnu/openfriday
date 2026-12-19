package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ValueSourceTest {
    private val today = LocalDate.of(2026, 12, 19)

    @Test fun mutualFundShowsAmfiAndDate() {
        val i = ValueSource.of(AssetClass.MUTUAL_FUND, LocalDate.of(2026, 12, 18), false, null, today = today)
        assertEquals("AMFI NAV · yesterday", i.short(today))
        assertFalse(i.stale)
    }

    @Test fun oldStockPriceIsStale() = assertTrue(ValueSource.of(AssetClass.STOCK, LocalDate.of(2026, 12, 10), false, null, today = today).stale)
    @Test fun typedPriceSaysSo() = assertEquals("Your price", ValueSource.of(AssetClass.STOCK, null, true, null, today = today).short(today))
    @Test fun epfFromSms() = assertEquals("EPFO SMS, grown at 8.25% · 2 Dec", ValueSource.of(AssetClass.EPF, null, false, LocalDate.of(2026, 12, 2), epfFromSms = true, today = today).short(today))
}
