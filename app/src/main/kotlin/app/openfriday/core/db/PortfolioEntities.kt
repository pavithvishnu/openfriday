package app.openfriday.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Prices are stored as rupees × 10,000 (Long) so NAVs keep their 4 decimals. Units are Double (MF units have
 * 3 decimals, gold is in grams). Money is paise.
 */
const val PRICE_SCALE = 10_000.0

@Serializable
@Entity(tableName = "holding", indices = [Index("assetClass"), Index("isin"), Index("symbol"), Index("goalId")])
data class HoldingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** [app.openfriday.finance.AssetClass] name */
    val assetClass: String,
    val name: String,
    /** Price lookup key: Yahoo symbol (RELIANCE.NS), CoinGecko id (bitcoin), "GOLD-INR-G", or the ISIN for MFs. */
    val symbol: String? = null,
    val isin: String? = null,
    val units: Double = 0.0,
    val avgCost1e4: Long? = null,
    val investedPaise: Long = 0,
    val folioOrDemat: String? = null,
    val platform: String? = null,
    val goalId: Long? = null,
    /** FD/RD principal. */
    val principalPaise: Long? = null,
    val ratePct: Double? = null,
    val startDate: String? = null,
    val maturityDate: String? = null,
    /** Typed value (real estate, NPS, other) or last known balance (EPF, PPF). */
    val manualValuePaise: Long? = null,
    val manualValueDate: String? = null,
    /** Manual price override, used when no feed price exists. */
    val manualPrice1e4: Long? = null,
    /** Fair value on 31 Jan 2018 for grandfathering. */
    val fmv2018_1e4: Long? = null,
    val counts80c: Boolean = false,
    val note: String? = null,
    val closed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "investment_txn", indices = [Index("holdingId"), Index("date")])
data class InvestmentTxnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val holdingId: Long,
    /** BUY, SIP, SELL, DIVIDEND, SWITCH_IN, SWITCH_OUT, DEPOSIT, WITHDRAWAL */
    val type: String,
    val units: Double,
    val price1e4: Long?,
    val amountPaise: Long,
    /** yyyy-MM-dd */
    val date: String,
    /** CAS, CSV, MANUAL */
    val source: String = "MANUAL",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "price", primaryKeys = ["symbolOrIsin", "date"])
data class PriceEntity(
    val symbolOrIsin: String,
    /** yyyy-MM-dd */
    val date: String,
    val close1e4: Long,
)

@Serializable
@Entity(tableName = "liability")
data class LiabilityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val principalPaise: Long,
    val ratePct: Double,
    val emiPaise: Long,
    /** yyyy-MM-dd */
    val start: String,
    val tenureMonths: Int,
    /** When set, used instead of the amortisation estimate. */
    val outstandingOverridePaise: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "net_worth_snapshot")
data class NetWorthSnapshotEntity(
    /** yyyy-MM-dd */
    @PrimaryKey val date: String,
    val assetsPaise: Long,
    val liabilitiesPaise: Long,
    val byClassJson: String,
)

@Serializable
@Entity(tableName = "goal")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetPaise: Long,
    /** yyyy-MM-dd */
    val targetDate: String?,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "price_alert")
data class PriceAlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Yahoo symbol such as ^NSEI (Nifty 50), or any holding's price key. */
    val symbol: String,
    val label: String,
    /** DROP_PCT_DAY, RISE_PCT_DAY, ABOVE, BELOW */
    val kind: String,
    val value: Double,
    val enabled: Boolean = true,
    val lastFiredDate: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface PortfolioDao {
    @Insert suspend fun insertHolding(h: HoldingEntity): Long
    @Update suspend fun updateHolding(h: HoldingEntity)
    @Query("DELETE FROM holding WHERE id = :id") suspend fun deleteHolding(id: Long)
    @Query("DELETE FROM investment_txn WHERE holdingId = :id") suspend fun deleteTxnsFor(id: Long)
    @Query("SELECT * FROM holding WHERE id = :id") suspend fun holding(id: Long): HoldingEntity?
    @Query("SELECT * FROM holding WHERE id = :id") fun observeHolding(id: Long): Flow<HoldingEntity?>
    @Query("SELECT * FROM holding WHERE closed = 0 ORDER BY assetClass, name") fun observeHoldings(): Flow<List<HoldingEntity>>
    @Query("SELECT * FROM holding") suspend fun allHoldings(): List<HoldingEntity>
    @Query("SELECT * FROM holding WHERE isin = :isin AND (:folio IS NULL OR folioOrDemat = :folio) LIMIT 1")
    suspend fun byIsin(isin: String, folio: String?): HoldingEntity?
    @Query("SELECT * FROM holding WHERE name = :name AND assetClass = :assetClass LIMIT 1")
    suspend fun byName(name: String, assetClass: String): HoldingEntity?

    @Insert suspend fun insertTxn(t: InvestmentTxnEntity): Long
    @Query("DELETE FROM investment_txn WHERE id = :id") suspend fun deleteTxn(id: Long)
    @Query("SELECT * FROM investment_txn WHERE holdingId = :holdingId ORDER BY date") suspend fun txns(holdingId: Long): List<InvestmentTxnEntity>
    @Query("SELECT * FROM investment_txn WHERE holdingId = :holdingId ORDER BY date DESC") fun observeTxns(holdingId: Long): Flow<List<InvestmentTxnEntity>>
    @Query("SELECT * FROM investment_txn ORDER BY date") suspend fun allTxns(): List<InvestmentTxnEntity>
    @Query("SELECT * FROM investment_txn ORDER BY date") fun observeAllTxns(): Flow<List<InvestmentTxnEntity>>
    @Query("SELECT COUNT(*) FROM investment_txn WHERE holdingId = :holdingId AND date = :date AND type = :type AND ABS(units - :units) < 0.0005")
    suspend fun txnExists(holdingId: Long, date: String, type: String, units: Double): Int

    @Upsert suspend fun upsertPrice(p: PriceEntity)
    @Query("SELECT * FROM price WHERE symbolOrIsin = :key ORDER BY date DESC LIMIT 2") suspend fun latestTwo(key: String): List<PriceEntity>
    @Query("SELECT * FROM price") fun observePrices(): Flow<List<PriceEntity>>
    @Query("SELECT * FROM price") suspend fun allPrices(): List<PriceEntity>
    @Query("DELETE FROM price WHERE date < :before") suspend fun prunePrices(before: String)

    @Insert suspend fun insertLiability(l: LiabilityEntity): Long
    @Update suspend fun updateLiability(l: LiabilityEntity)
    @Query("DELETE FROM liability WHERE id = :id") suspend fun deleteLiability(id: Long)
    @Query("SELECT * FROM liability ORDER BY name") fun observeLiabilities(): Flow<List<LiabilityEntity>>
    @Query("SELECT * FROM liability") suspend fun allLiabilities(): List<LiabilityEntity>

    @Upsert suspend fun upsertSnapshot(s: NetWorthSnapshotEntity)
    @Query("SELECT * FROM net_worth_snapshot ORDER BY date") fun observeSnapshots(): Flow<List<NetWorthSnapshotEntity>>
    @Query("SELECT * FROM net_worth_snapshot ORDER BY date") suspend fun allSnapshots(): List<NetWorthSnapshotEntity>

    @Insert suspend fun insertGoal(g: GoalEntity): Long
    @Update suspend fun updateGoal(g: GoalEntity)
    @Query("DELETE FROM goal WHERE id = :id") suspend fun deleteGoal(id: Long)
    @Query("UPDATE holding SET goalId = NULL WHERE goalId = :id") suspend fun unlinkGoal(id: Long)
    @Query("SELECT * FROM goal ORDER BY targetDate") fun observeGoals(): Flow<List<GoalEntity>>
    @Query("SELECT * FROM goal") suspend fun allGoals(): List<GoalEntity>

    @Insert suspend fun insertAlert(a: PriceAlertEntity): Long
    @Update suspend fun updateAlert(a: PriceAlertEntity)
    @Query("DELETE FROM price_alert WHERE id = :id") suspend fun deleteAlert(id: Long)
    @Query("SELECT * FROM price_alert ORDER BY label") fun observeAlerts(): Flow<List<PriceAlertEntity>>
    @Query("SELECT * FROM price_alert WHERE enabled = 1") suspend fun enabledAlerts(): List<PriceAlertEntity>
    @Query("SELECT * FROM price_alert") suspend fun allAlerts(): List<PriceAlertEntity>

    // Restore helpers
    @Insert suspend fun insertHoldings(items: List<HoldingEntity>)
    @Insert suspend fun insertTxns(items: List<InvestmentTxnEntity>)
    @Insert suspend fun insertPrices(items: List<PriceEntity>)
    @Insert suspend fun insertLiabilities(items: List<LiabilityEntity>)
    @Insert suspend fun insertSnapshots(items: List<NetWorthSnapshotEntity>)
    @Insert suspend fun insertGoals(items: List<GoalEntity>)
    @Insert suspend fun insertAlerts(items: List<PriceAlertEntity>)
    @Query("DELETE FROM holding") suspend fun clearHoldings()
    @Query("DELETE FROM investment_txn") suspend fun clearTxns()
    @Query("DELETE FROM price") suspend fun clearPrices()
    @Query("DELETE FROM liability") suspend fun clearLiabilities()
    @Query("DELETE FROM net_worth_snapshot") suspend fun clearSnapshots()
    @Query("DELETE FROM goal") suspend fun clearGoals()
    @Query("DELETE FROM price_alert") suspend fun clearAlerts()
}
