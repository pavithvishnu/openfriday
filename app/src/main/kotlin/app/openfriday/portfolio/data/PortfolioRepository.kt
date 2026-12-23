package app.openfriday.portfolio.data

import androidx.room.withTransaction
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.GoalEntity
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.db.InvestmentTxnEntity
import app.openfriday.core.db.LiabilityEntity
import app.openfriday.core.db.NetWorthSnapshotEntity
import app.openfriday.core.db.PRICE_SCALE
import app.openfriday.core.db.PriceEntity
import app.openfriday.finance.AssetClass
import app.openfriday.finance.Bucket
import app.openfriday.finance.CapitalGains
import app.openfriday.finance.CashFlow
import app.openfriday.finance.HoldingInput
import app.openfriday.finance.HoldingValue
import app.openfriday.finance.Loans
import app.openfriday.finance.Valuer
import app.openfriday.finance.Xirr
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.Json
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** A holding with its current value worked out. */
data class ValuedHolding(
    val holding: HoldingEntity,
    val assetClass: AssetClass,
    val value: HoldingValue,
    val price: Double?,
    val priceDate: String?,
) {
    /** Where the value comes from and how fresh it is ("AMFI NAV · yesterday"). */
    val source: app.openfriday.finance.ValueSource.Info get() = app.openfriday.finance.ValueSource.of(
        assetClass, priceDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, holding.manualPrice1e4 != null,
        holding.manualValueDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            ?: java.time.Instant.ofEpochMilli(holding.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate(),
        epfFromSms = holding.platform == "EPFO",
    )
}

data class ValuedLiability(val liability: LiabilityEntity, val outstandingPaise: Long)

data class PortfolioState(
    val holdings: List<ValuedHolding>,
    val liabilities: List<ValuedLiability>,
    /** Latest bank and wallet balances (from SMS and email alerts). Cards are left out: their "balance" is a limit, not money. */
    val cashPaise: Long = 0,
) {
    /** Investments only (the portfolio value). */
    val assetsPaise get() = holdings.sumOf { it.value.valuePaise }
    val liabilitiesPaise get() = liabilities.sumOf { it.outstandingPaise }
    /** By design, net worth counts bank balances too: investments + bank and wallets − loans. */
    val netWorthPaise get() = assetsPaise + cashPaise - liabilitiesPaise
    val investedPaise get() = holdings.sumOf { it.value.investedPaise }
    val dayChangePaise get() = holdings.sumOf { it.value.dayChangePaise ?: 0L }
    val byBucket: Map<Bucket, Long> get() {
        val m = mutableMapOf<Bucket, Double>()
        holdings.forEach { h ->
            app.openfriday.finance.BucketSplit.of(h.assetClass, h.holding.name).forEach { (b, share) -> m[b] = (m[b] ?: 0.0) + h.value.valuePaise * share }
        }
        return m.mapValues { it.value.toLong() }
    }
    val byClass: Map<AssetClass, Long> get() = holdings.groupBy { it.assetClass }.mapValues { (_, v) -> v.sumOf { it.value.valuePaise } }
}

fun HoldingEntity.cls(): AssetClass = runCatching { AssetClass.valueOf(assetClass) }.getOrDefault(AssetClass.OTHER)

/** The price key for a holding: MFs by ISIN, everything else by symbol. */
fun HoldingEntity.priceKey(): String? = when (cls()) {
    AssetClass.MUTUAL_FUND, AssetClass.DEBT_FUND -> isin ?: symbol
    else -> symbol ?: isin
}

@Singleton
class PortfolioRepository @Inject constructor(private val db: AppDatabase) {
    private val dao = db.portfolio()

    fun observeState(): Flow<PortfolioState> =
        combine(dao.observeHoldings(), dao.observePrices(), dao.observeLiabilities(), db.accounts().observeAll()) { holdings, prices, liabilities, accounts ->
            build(holdings, prices, liabilities, accounts)
        }

    suspend fun state(): PortfolioState = build(dao.allHoldings().filter { !it.closed }, dao.allPrices(), dao.allLiabilities(), db.accounts().all())

    private fun cash(accounts: List<app.openfriday.core.db.AccountEntity>) =
        accounts.filter { it.type == "BANK" || it.type == "WALLET" }.sumOf { it.balancePaise ?: 0L }

    private fun build(holdings: List<HoldingEntity>, prices: List<PriceEntity>, liabilities: List<LiabilityEntity>, accounts: List<app.openfriday.core.db.AccountEntity>): PortfolioState {
        val today = LocalDate.now()
        val byKey = prices.groupBy { it.symbolOrIsin }.mapValues { (_, v) -> v.sortedByDescending { it.date } }
        val valued = holdings.map { h ->
            val series = h.priceKey()?.let { byKey[it] }.orEmpty()
            val latest = series.getOrNull(0)
            val prev = series.getOrNull(1)
            val price = latest?.close1e4?.div(PRICE_SCALE) ?: h.manualPrice1e4?.div(PRICE_SCALE)
            val input = HoldingInput(
                id = h.id, assetClass = h.cls(), units = h.units, investedPaise = h.investedPaise,
                latestPrice = price, previousPrice = if (latest != null) prev?.close1e4?.div(PRICE_SCALE) else null,
                principalPaise = h.principalPaise, ratePct = h.ratePct,
                startDate = h.startDate?.let(LocalDate::parse), maturityDate = h.maturityDate?.let(LocalDate::parse),
                manualValuePaise = h.manualValuePaise, manualValueDate = h.manualValueDate?.let(LocalDate::parse),
            )
            ValuedHolding(h, h.cls(), Valuer.value(input, today), price, latest?.date)
        }.sortedByDescending { it.value.valuePaise }
        val libs = liabilities.map { l ->
            val out = l.outstandingOverridePaise ?: Loans.outstanding(
                l.principalPaise, l.ratePct, l.emiPaise, Loans.monthsPaid(LocalDate.parse(l.start), today),
            )
            ValuedLiability(l, out)
        }
        return PortfolioState(valued, libs, cash(accounts))
    }

    /** Overall XIRR from every investment transaction plus today's value. */
    suspend fun xirr(holdingId: Long? = null, currentValuePaise: Long): Double? {
        val txns = if (holdingId == null) dao.allTxns() else dao.txns(holdingId)
        val flows = txns.mapNotNull { t ->
            val sign = when (t.type) {
                "BUY", "SIP", "SWITCH_IN", "DEPOSIT" -> -1.0
                "SELL", "SWITCH_OUT", "DIVIDEND", "WITHDRAWAL" -> 1.0
                else -> return@mapNotNull null
            }
            CashFlow(LocalDate.parse(t.date), sign * t.amountPaise / 100.0)
        } + CashFlow(LocalDate.now(), currentValuePaise / 100.0)
        return Xirr.compute(flows)
    }

    /** Realised gains in every financial year, FIFO per holding. */
    suspend fun realisedGains(): Pair<List<CapitalGains.Gain>, Map<Long, AssetClass>> {
        val holdings = dao.allHoldings()
        val classes = holdings.associate { it.id to it.cls() }
        val txns = dao.allTxns().groupBy { it.holdingId }
        val gains = holdings.flatMap { h ->
            val list = txns[h.id].orEmpty()
            val buys = list.filter { it.type in setOf("BUY", "SIP", "SWITCH_IN") && it.units > 0 }
                .map { CapitalGains.Lot(LocalDate.parse(it.date), it.units, unitPrice(it)) }
            val sells = list.filter { it.type in setOf("SELL", "SWITCH_OUT") }
                .map { CapitalGains.Sale(LocalDate.parse(it.date), kotlin.math.abs(it.units), unitPrice(it)) }
            if (sells.isEmpty()) emptyList()
            else CapitalGains.realised(h.id, h.cls(), buys, sells, h.fmv2018_1e4?.div(PRICE_SCALE))
        }
        return gains to classes
    }

    private fun unitPrice(t: InvestmentTxnEntity): Double =
        t.price1e4?.div(PRICE_SCALE) ?: if (t.units != 0.0) kotlin.math.abs(t.amountPaise / 100.0 / t.units) else 0.0

    /** 80C investments in a financial year: buys into holdings marked as 80C (ELSS, PPF, EPF voluntary). */
    suspend fun section80c(fy: Int): Long {
        val ids = dao.allHoldings().filter { it.counts80c }.map { it.id }.toSet()
        val range = CapitalGains.fyRange(fy)
        return dao.allTxns().filter { it.holdingId in ids && it.type in setOf("BUY", "SIP", "DEPOSIT") && LocalDate.parse(it.date) in range }
            .sumOf { it.amountPaise }
    }

    suspend fun snapshotNetWorth() {
        val s = state()
        val json = Json.encodeToString(s.byClass.mapKeys { it.key.name })
        dao.upsertSnapshot(NetWorthSnapshotEntity(LocalDate.now().toString(), s.assetsPaise + s.cashPaise, s.liabilitiesPaise, json))
    }

    // ---- edits ----

    suspend fun saveHolding(h: HoldingEntity): Long =
        if (h.id == 0L) dao.insertHolding(h) else { dao.updateHolding(h.copy(updatedAt = System.currentTimeMillis())); h.id }

    /** Deletes a holding with its buys and sells, and offers to bring it all back. */
    suspend fun deleteHolding(id: Long) {
        val h = dao.holding(id)
        val txns = dao.allTxns().filter { it.holdingId == id }
        db.withTransaction { dao.deleteTxnsFor(id); dao.deleteHolding(id) }
        if (h != null) app.openfriday.ui.common.Undo.offer("Deleted ${h.name}") { db.withTransaction { dao.insertHolding(h); dao.insertTxns(txns) } }
    }

    /** Records a buy or sell and updates units, invested amount and average cost. */
    suspend fun addTrade(holdingId: Long, type: String, units: Double, price: Double, date: LocalDate) = db.withTransaction {
        val h = dao.holding(holdingId) ?: return@withTransaction
        val amount = Math.round(units * price * 100)
        dao.insertTxn(InvestmentTxnEntity(holdingId = holdingId, type = type, units = if (type == "SELL") -units else units,
            price1e4 = Math.round(price * PRICE_SCALE), amountPaise = amount, date = date.toString()))
        val updated = if (type == "SELL") {
            val remaining = (h.units - units).coerceAtLeast(0.0)
            val invested = if (h.units > 0) Math.round(h.investedPaise * remaining / h.units) else 0L
            h.copy(units = remaining, investedPaise = invested)
        } else {
            val newUnits = h.units + units
            val invested = h.investedPaise + amount
            h.copy(units = newUnits, investedPaise = invested, avgCost1e4 = if (newUnits > 0) Math.round(invested / 100.0 / newUnits * PRICE_SCALE) else null)
        }
        dao.updateHolding(updated.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun setManualPrice(key: String, price: Double) =
        dao.upsertPrice(PriceEntity(key, LocalDate.now().toString(), Math.round(price * PRICE_SCALE)))

    suspend fun saveLiability(l: LiabilityEntity) = if (l.id == 0L) dao.insertLiability(l) else { dao.updateLiability(l); l.id }
    suspend fun deleteLiability(id: Long) {
        val old = dao.allLiabilities().firstOrNull { it.id == id }
        dao.deleteLiability(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.name}") { dao.insertLiability(old) }
    }

    suspend fun saveGoal(g: GoalEntity) = if (g.id == 0L) dao.insertGoal(g) else { dao.updateGoal(g); g.id }
    suspend fun deleteGoal(id: Long) {
        val old = dao.allGoals().firstOrNull { it.id == id }
        val linked = dao.allHoldings().filter { it.goalId == id }.map { it.id }
        db.withTransaction { dao.unlinkGoal(id); dao.deleteGoal(id) }
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.name}") {
            db.withTransaction { dao.insertGoal(old); linked.forEach { h -> dao.holding(h)?.let { dao.updateHolding(it.copy(goalId = id)) } } }
        }
    }
}
