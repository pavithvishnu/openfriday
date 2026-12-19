package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class XirrTest {
    @Test fun oneYearTenPercent() {
        val r = Xirr.compute(listOf(CashFlow(LocalDate.of(2025, 1, 1), -100_000.0), CashFlow(LocalDate.of(2026, 1, 1), 110_000.0)))!!
        assertEquals(0.10, r, 1e-4)
    }

    @Test fun monthlySip() {
        // 12 SIPs of 10,000 worth 1,30,000 at the end: roughly 14-15% a year.
        val flows = (0 until 12).map { CashFlow(LocalDate.of(2025, 1, 5).plusMonths(it.toLong()), -10_000.0) } +
            CashFlow(LocalDate.of(2026, 1, 5), 130_000.0)
        val r = Xirr.compute(flows)!!
        assertTrue("got $r", r in 0.13..0.17)
    }

    @Test fun loss() {
        val r = Xirr.compute(listOf(CashFlow(LocalDate.of(2025, 1, 1), -100.0), CashFlow(LocalDate.of(2026, 1, 1), 80.0)))!!
        assertEquals(-0.20, r, 1e-4)
    }

    @Test fun needsBothSigns() = assertNull(Xirr.compute(listOf(CashFlow(LocalDate.now(), -1.0))))
}

class DepositsAndLoansTest {
    @Test fun fdQuarterly() {
        // ₹1,00,000 at 7% compounded quarterly for 1 year ≈ ₹1,07,186
        val v = Deposits.maturityValue(1_00_000_00, 7.0, LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1))
        assertEquals(1_07_186_00.0, v.toDouble(), 100.0)
    }

    @Test fun fdStopsAtMaturity() {
        val a = Deposits.cumulativeValue(1_00_000_00, 7.0, LocalDate.of(2024, 1, 1), LocalDate.of(2027, 1, 1), LocalDate.of(2025, 1, 1))
        assertEquals(Deposits.maturityValue(1_00_000_00, 7.0, LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)), a)
    }

    @Test fun epfGrowth() {
        val v = Deposits.estimateBalance(10_00_000_00, 8.25, LocalDate.of(2026, 3, 31), LocalDate.of(2026, 9, 30))
        assertEquals(10_41_363_00.0, v.toDouble(), 100_00.0) // 183 days of 8.25%
    }

    @Test fun emi() {
        // ₹50 lakh at 8.5% for 20 years ≈ ₹43,391
        assertEquals(43_391_00.0, Loans.emi(50_00_000_00, 8.5, 240).toDouble(), 100.0)
        val out = Loans.outstanding(50_00_000_00, 8.5, Loans.emi(50_00_000_00, 8.5, 240), 240)
        assertTrue(out < 1_000_00)
    }
}

class AmfiTest {
    @Test fun parse() {
        val text = """
            Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date

            Open Ended Schemes(Equity Scheme - Large Cap Fund)

            Aditya Birla Sun Life Mutual Fund

            119551;INF209K01YY7;-;Aditya Birla Sun Life Frontline Equity Fund - Growth - Direct Plan;612.3456;12-Dec-2026
            120503;INF846K01EW2;INF846K01EX0;Axis Bluechip Fund - Direct Plan - IDCW;N.A.;12-Dec-2026
        """.trimIndent()
        val navs = AmfiNav.parse(text)
        assertEquals(1, navs.size)
        val byIsin = AmfiNav.byIsin(navs)
        assertEquals(612.3456, byIsin["INF209K01YY7"]!!.nav, 1e-9)
        assertEquals(LocalDate.of(2026, 12, 12), byIsin["INF209K01YY7"]!!.date)
    }
}

class CasParserTest {
    private val sample = """
        Consolidated Account Statement
        01-Apr-2026 To 14-Dec-2026
        Aditya Birla Sun Life Mutual Fund
        Folio No: 1234567890 / 12   PAN: ABCDE1234F   KYC: OK  PAN: OK
        B205DGG-Aditya Birla Sun Life Frontline Equity Fund - Growth-Direct Plan (Advisor: DIRECT) Registrar : CAMS
        ISIN: INF209K01YY7(Advisor: DIRECT)
        Opening Unit Balance: 100.000
        05-Apr-2026 SIP Purchase - Instalment 1/120 5,000.00 8.475 590.0000 108.475
        05-May-2026 SIP Purchase - Instalment 2/120 5,000.00 8.333 600.0000 116.808
        10-Oct-2026 Redemption (2,000.00) (3.226) 620.0000 113.582
        Closing Unit Balance: 113.582 NAV on 12-Dec-2026: INR 612.3456 Total Cost Value: 62,500.00 Market Value on 12-Dec-2026: INR 69,550.12
        HDFC Mutual Fund
        Folio No: 99887766 / 0
        H123-HDFC Liquid Fund - Direct Plan - Growth Option (Non-Demat) - ISIN: INF179KB1HP9 Registrar : CAMS
        Closing Unit Balance: 10.000 NAV on 12-Dec-2026: INR 5,012.1000 Total Cost Value: 49,000.00 Market Value on 12-Dec-2026: INR 50,121.00
    """.trimIndent()

    @Test fun schemes() {
        val r = CasParser.parse(sample)
        assertEquals(2, r.schemes.size)
        val a = r.schemes[0]
        assertEquals("INF209K01YY7", a.isin)
        assertEquals("1234567890/12", a.folio)
        assertEquals(113.582, a.closingUnits!!, 1e-9)
        assertEquals(612.3456, a.nav!!, 1e-9)
        assertEquals(62_500_00L, a.costPaise)
        assertEquals(3, a.transactions.size)
        assertEquals(CasParser.TxnType.SIP, a.transactions[0].type)
        assertEquals(CasParser.TxnType.SELL, a.transactions[2].type)
        assertEquals(-3.226, a.transactions[2].units, 1e-9)
        assertTrue(a.name.startsWith("Aditya Birla Sun Life Frontline Equity Fund"))
        val b = r.schemes[1]
        assertEquals("INF179KB1HP9", b.isin)
        assertEquals(5012.1, b.nav!!, 1e-9)
        assertEquals("99887766/0", b.folio)
    }

    @Test fun demat() {
        val r = CasParser.parse("INE002A01018 RELIANCE INDUSTRIES LIMITED 10 1,425.50 14,255.00\nINE009A01021 INFOSYS LIMITED 5.000 1,850.00 9,250.00")
        assertEquals(2, r.demat.size)
        assertEquals(10.0, r.demat[0].quantity, 0.0)
        assertEquals(14_255_00L, r.demat[0].valuePaise)
    }
}

class HoldingsImportTest {
    @Test fun growwStocksCsv() {
        val csv = """
            Name,Groww holdings
            Stock Name,ISIN,Quantity,Average buy price,Buy value,Closing price,Closing value,Unrealised P&L
            Reliance Industries,INE002A01018,10,"1,200.50","12,005.00",1425.5,14255,2250
            Total,,,,,,,
        """.trimIndent()
        val rows = HoldingsImport.parseCsv(csv)
        assertEquals(1, rows.size)
        assertEquals(HoldingsImport.Kind.STOCK, rows[0].kind)
        assertEquals(1200.50, rows[0].avgPrice!!, 1e-9)
        assertEquals(12_005_00L, rows[0].investedPaise)
        assertEquals("INE002A01018", rows[0].isin)
    }

    @Test fun mutualFundsCsv() {
        val csv = "Scheme Name,AMC,Category,Folio No.,Units,Invested Value,Current Value\n" +
            "Parag Parikh Flexi Cap Fund Direct Growth,PPFAS,Equity,123/45,250.123,\"20,000\",\"23,500.50\""
        val r = HoldingsImport.parseCsv(csv).single()
        assertEquals(HoldingsImport.Kind.MUTUAL_FUND, r.kind)
        assertEquals(250.123, r.quantity, 1e-9)
        assertEquals("123/45", r.folio)
        assertEquals(23_500_50L, r.currentValuePaise)
    }
}

class GainsAndAllocationTest {
    @Test fun fifoEquityLongAndShort() {
        val buys = listOf(CapitalGains.Lot(LocalDate.of(2024, 1, 10), 10.0, 100.0), CapitalGains.Lot(LocalDate.of(2026, 1, 10), 10.0, 150.0))
        val sales = listOf(CapitalGains.Sale(LocalDate.of(2026, 6, 1), 15.0, 200.0))
        val g = CapitalGains.realised(1, AssetClass.STOCK, buys, sales)
        assertEquals(2, g.size)
        assertEquals(CapitalGains.Term.LONG, g[0].term)
        assertEquals(1000_00L, g[0].gainPaise)
        assertEquals(CapitalGains.Term.SHORT, g[1].term)
        assertEquals(250_00L, g[1].gainPaise)
        val s = CapitalGains.summary(2026, g, mapOf(1L to AssetClass.STOCK))
        assertEquals(50_00L, s.estimatedTaxPaise) // 20% of 250 STCG; LTCG under the 1.25 lakh exemption
    }

    @Test fun grandfathering() {
        val g = CapitalGains.realised(1, AssetClass.STOCK, listOf(CapitalGains.Lot(LocalDate.of(2015, 5, 1), 1.0, 100.0)),
            listOf(CapitalGains.Sale(LocalDate.of(2026, 5, 1), 1.0, 500.0)), fmv2018 = 300.0)
        assertEquals(200_00L, g.single().gainPaise)
    }

    @Test fun debtFundAfter2023IsSlab() {
        assertEquals(CapitalGains.Term.SLAB, CapitalGains.termOf(AssetClass.DEBT_FUND, LocalDate.of(2023, 5, 1), LocalDate.of(2026, 5, 1)))
        assertEquals(2025, CapitalGains.fyOf(LocalDate.of(2026, 3, 31)))
        assertEquals(2026, CapitalGains.fyOf(LocalDate.of(2026, 4, 1)))
    }

    @Test fun allocationHints() {
        val lines = Allocation.compute(mapOf(Bucket.EQUITY to 80_000_00, Bucket.DEBT to 20_000_00), Allocation.defaultTarget)
        assertEquals(80.0, lines.first { it.bucket == Bucket.EQUITY }.pct, 1e-9)
        val hints = Allocation.hints(lines)
        assertTrue(hints.any { it.startsWith("Equity is 80%") })
    }

    @Test fun valuer() {
        val h = HoldingInput(1, AssetClass.MUTUAL_FUND, 10.0, 5000_00, 612.3456, 600.0, null, null, null, null, null, null)
        val v = Valuer.value(h, LocalDate.now())
        assertEquals(6123_46L, v.valuePaise)
        assertEquals(123_46L, v.dayChangePaise)
    }
}

class PriceFeedsTest {
    @Test fun yahoo() {
        val body = """{"chart":{"result":[{"meta":{"currency":"INR","symbol":"RELIANCE.NS","regularMarketPrice":1425.5,"chartPreviousClose":1400.0,"regularMarketTime":1765699200},
            "indicators":{"quote":[{"close":[1390.0,1410.0,null,1418.0,1425.5]}]}}],"error":null}}"""
        val q = PriceFeeds.parseYahooChart(body)!!
        assertEquals(1425.5, q.price, 1e-9)
        assertEquals(1418.0, q.previousClose!!, 1e-9)
    }

    @Test fun yahooUsdConvertedToRupees() {
        val body = """{"chart":{"result":[{"meta":{"currency":"USD","symbol":"AAPL","regularMarketPrice":200.0,"regularMarketTime":1765699200},
            "indicators":{"quote":[{"close":[195.0,200.0]}]}}],"error":null}}"""
        val q = PriceFeeds.parseYahooChart(body)!!
        assertEquals("USD", q.currency)
        val inr = q.times(90.0)
        assertEquals(18_000.0, inr.price, 1e-9)
        assertEquals(17_550.0, inr.previousClose!!, 1e-9)
        assertEquals("INR", inr.currency)
        assertEquals("USDINR=X", PriceFeeds.fxSymbol("usd"))
        assertEquals("BRK-B", PriceFeeds.usSymbol("brk.b"))
    }

    @Test fun yahooPence() {
        val body = """{"chart":{"result":[{"meta":{"currency":"GBp","regularMarketPrice":500.0}}],"error":null}}"""
        val q = PriceFeeds.parseYahooChart(body)!!
        assertEquals("GBP", q.currency)
        assertEquals(5.0, q.price, 1e-9)
    }

    @Test fun yahooSearch() {
        val body = """{"quotes":[{"symbol":"RELIANCE.BO"},{"symbol":"RELIANCE.NS"}]}"""
        assertEquals("RELIANCE.NS", PriceFeeds.parseYahooSearch(body))
    }

    @Test fun coinGecko() {
        val m = PriceFeeds.parseCoinGecko("""{"bitcoin":{"inr":8500000.5,"inr_24h_change":-1.25},"ethereum":{"inr":310000}}""")
        assertEquals(8500000.5, m["bitcoin"]!!.inr, 1e-9)
        assertNull(m["ethereum"]!!.change24hPct)
        assertEquals("bitcoin", PriceFeeds.coinGeckoId("btc"))
    }

    @Test fun gold() {
        // $2,600/oz at ₹85 with 6% duty ≈ ₹7,531/g
        assertEquals(7531.0, PriceFeeds.goldPerGramInr(2600.0, 85.0), 2.0)
    }

    @Test fun sip() {
        val p = (0 until 5).map { SipTracker.Purchase(1, LocalDate.of(2026, 6, 5).plusMonths(it.toLong()), 5000_00) }
        val s = SipTracker.detect(p, LocalDate.of(2026, 12, 15)).single()
        assertTrue(s.missed) // November done, December 5 has passed by more than 5 days without a purchase... last is Oct 5
        assertNotNull(s.nextDate)
    }

    @Test fun goldFundsCountAsGold() {
        assertEquals(mapOf(Bucket.GOLD to 1.0), BucketSplit.of(AssetClass.MUTUAL_FUND, "SBI Gold Direct Plan Growth"))
        assertEquals(mapOf(Bucket.GOLD to 1.0), BucketSplit.of(AssetClass.MUTUAL_FUND, "LIC MF Gold ETF FoF Direct Growth"))
        assertEquals(0.5, BucketSplit.of(AssetClass.MUTUAL_FUND, "HDFC Balanced Advantage Fund Direct Growth")[Bucket.DEBT])
        assertEquals(mapOf(Bucket.EQUITY to 1.0), BucketSplit.of(AssetClass.MUTUAL_FUND, "ICICI Prudential Nifty200 Value 30 Index Fund"))
        assertEquals(mapOf(Bucket.DEBT to 1.0), BucketSplit.of(AssetClass.MUTUAL_FUND, "Parag Parikh Liquid Fund"))
        assertEquals(mapOf(Bucket.EQUITY to 1.0), BucketSplit.of(AssetClass.STOCK, "Gold Plus Glass"))
    }

    @Test fun yahooSearchPicksUsListing() {
        val body = """{"quotes":[{"symbol":"APC.F","quoteType":"EQUITY"},{"symbol":"AAPL","quoteType":"EQUITY"},{"symbol":"AAPL.MX","quoteType":"EQUITY"}]}"""
        assertEquals("AAPL", PriceFeeds.parseYahooSearchUs(body))
        assertEquals("BRK-B", PriceFeeds.parseYahooSearchUs("""{"quotes":[{"symbol":"BRK-B","quoteType":"EQUITY"}]}"""))
        assertNull(PriceFeeds.parseYahooSearchUs("""{"quotes":[]}"""))
    }

    @Test fun indmoneyUsDollarReport() {
        val csv = "Holdings Details\nAs Of Date,2026-12-15\n" +
            "Symbol,Name,Quantity,($) Cost Price,($) Invested Value,($) Market Price,($) Market Value,($) Unrealized Returns,Broker\n" +
            "AAPL,Apple,0.09113241,273.558,24.93,332.67,30.317,5.387,INDMONEY GLOBAL\n" +
            "Disclaimer:-"
        val r = HoldingsImport.parseCsv(csv).single()
        assertEquals("USD", r.currency)
        assertEquals("AAPL", r.symbol)
        assertEquals(24_93L, r.investedPaise)
        assertEquals(30_32L, r.currentValuePaise)
        assertEquals(273.558, r.avgPrice!!, 1e-9)
    }

    @Test fun rupeeReportStaysInr() {
        val csv = "Stock Name,ISIN,Quantity,Average buy price,Buy value\nReliance Industries,INE002A01018,10,1200.50,12005"
        assertEquals("INR", HoldingsImport.parseCsv(csv).single().currency)
    }
}
