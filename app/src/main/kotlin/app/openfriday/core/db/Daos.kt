package app.openfriday.core.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One transaction with its merchant, category and account names, for lists. */
data class TransactionRow(
    val id: Long,
    val amountPaise: Long,
    val direction: String,
    val occurredAt: Long,
    val source: String,
    val note: String?,
    val tags: String?,
    val isTransfer: Boolean,
    val refNo: String?,
    val last4: String?,
    val upiId: String?,
    val merchantId: Long?,
    val merchantName: String?,
    val categoryId: Long?,
    val categoryName: String?,
    val categoryColour: Long?,
    val categoryIcon: String?,
    val accountId: Long?,
    val accountName: String?,
)

data class CategoryTotal(val categoryId: Long?, val name: String?, val colour: Long?, val icon: String?, val totalPaise: Long)
data class DayTotal(val day: String, val totalPaise: Long)
data class MerchantTotal(val merchantId: Long?, val name: String?, val totalPaise: Long, val count: Int)

private const val ROW_SELECT = """
    SELECT t.id, t.amountPaise, t.direction, t.occurredAt, t.source, t.note, t.tags, t.isTransfer, t.refNo, t.last4,
           t.upiId, t.merchantId, m.displayName AS merchantName, t.categoryId, c.name AS categoryName,
           c.colour AS categoryColour, c.icon AS categoryIcon, t.accountId, a.name AS accountName
    FROM `transaction` t
    LEFT JOIN merchant m ON m.id = t.merchantId
    LEFT JOIN category c ON c.id = t.categoryId
    LEFT JOIN account a ON a.id = t.accountId
"""

/** Spending = debits minus refunds, leaving out transfers and categories that are not spending. */
private const val SPEND_FILTER = """
    t.isTransfer = 0 AND (c.isSpending IS NULL OR c.isSpending = 1)
"""
private const val SIGNED_AMOUNT = "CASE WHEN t.direction = 'DEBIT' THEN t.amountPaise ELSE -t.amountPaise END"

@Dao
interface TransactionDao {
    @Insert suspend fun insert(tx: TransactionEntity): Long
    @Update suspend fun update(tx: TransactionEntity)
    @Query("DELETE FROM `transaction` WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM `transaction` WHERE id = :id") suspend fun get(id: Long): TransactionEntity?

    @Query("$ROW_SELECT WHERE t.id = :id") fun observeRow(id: Long): Flow<TransactionRow?>

    @Query("$ROW_SELECT WHERE t.occurredAt BETWEEN :from AND :to ORDER BY t.occurredAt DESC")
    fun observeRows(from: Long, to: Long): Flow<List<TransactionRow>>

    @Query("$ROW_SELECT WHERE t.occurredAt BETWEEN :from AND :to ORDER BY t.occurredAt DESC")
    suspend fun rows(from: Long, to: Long): List<TransactionRow>

    @Query("$ROW_SELECT ORDER BY t.occurredAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionRow>>

    @Query(
        """$ROW_SELECT WHERE (:query = '' OR m.displayName LIKE '%' || :query || '%' OR t.note LIKE '%' || :query || '%'
           OR t.tags LIKE '%' || :query || '%' OR t.upiId LIKE '%' || :query || '%')
           AND (:categoryId IS NULL OR t.categoryId = :categoryId)
           AND (:accountId IS NULL OR t.accountId = :accountId)
           AND t.amountPaise BETWEEN :minPaise AND :maxPaise
           AND t.occurredAt BETWEEN :from AND :to
           ORDER BY t.occurredAt DESC LIMIT 500"""
    )
    fun search(
        query: String, categoryId: Long?, accountId: Long?, minPaise: Long, maxPaise: Long, from: Long, to: Long,
    ): Flow<List<TransactionRow>>

    @Query(
        """SELECT * FROM `transaction` WHERE amountPaise = :amountPaise AND direction = :direction
           AND occurredAt BETWEEN :from AND :to"""
    )
    suspend fun findCandidates(amountPaise: Long, direction: String, from: Long, to: Long): List<TransactionEntity>

    @Query(
        """SELECT COALESCE(SUM($SIGNED_AMOUNT), 0) FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.occurredAt BETWEEN :from AND :to"""
    )
    fun observeSpent(from: Long, to: Long): Flow<Long>

    @Query(
        """SELECT COALESCE(SUM($SIGNED_AMOUNT), 0) FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.occurredAt BETWEEN :from AND :to"""
    )
    suspend fun spent(from: Long, to: Long): Long

    @Query(
        """SELECT COALESCE(SUM($SIGNED_AMOUNT), 0) FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.accountId = :accountId AND t.occurredAt BETWEEN :from AND :to"""
    )
    suspend fun spentOnAccount(accountId: Long, from: Long, to: Long): Long

    @Query(
        """SELECT COALESCE(SUM($SIGNED_AMOUNT), 0) FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.categoryId = :categoryId AND t.occurredAt BETWEEN :from AND :to"""
    )
    suspend fun spentInCategory(categoryId: Long, from: Long, to: Long): Long

    @Query(
        """SELECT t.categoryId AS categoryId, c.name AS name, c.colour AS colour, c.icon AS icon,
                  SUM($SIGNED_AMOUNT) AS totalPaise
           FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.occurredAt BETWEEN :from AND :to
           GROUP BY t.categoryId HAVING totalPaise > 0 ORDER BY totalPaise DESC"""
    )
    fun observeByCategory(from: Long, to: Long): Flow<List<CategoryTotal>>

    @Query(
        """SELECT t.categoryId AS categoryId, c.name AS name, c.colour AS colour, c.icon AS icon,
                  SUM($SIGNED_AMOUNT) AS totalPaise
           FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.occurredAt BETWEEN :from AND :to
           GROUP BY t.categoryId HAVING totalPaise > 0 ORDER BY totalPaise DESC"""
    )
    suspend fun byCategory(from: Long, to: Long): List<CategoryTotal>

    @Query(
        """SELECT strftime('%Y-%m-%d', (t.occurredAt / 1000) + :offsetSeconds, 'unixepoch') AS day,
                  SUM($SIGNED_AMOUNT) AS totalPaise
           FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId
           WHERE $SPEND_FILTER AND t.occurredAt BETWEEN :from AND :to
           GROUP BY day ORDER BY day"""
    )
    fun observeByDay(from: Long, to: Long, offsetSeconds: Long): Flow<List<DayTotal>>

    @Query(
        """SELECT t.merchantId AS merchantId, m.displayName AS name, SUM($SIGNED_AMOUNT) AS totalPaise,
                  COUNT(*) AS count
           FROM `transaction` t LEFT JOIN category c ON c.id = t.categoryId LEFT JOIN merchant m ON m.id = t.merchantId
           WHERE $SPEND_FILTER AND t.merchantId IS NOT NULL AND t.occurredAt BETWEEN :from AND :to
           GROUP BY t.merchantId HAVING totalPaise > 0 ORDER BY totalPaise DESC LIMIT :limit"""
    )
    fun observeTopMerchants(from: Long, to: Long, limit: Int): Flow<List<MerchantTotal>>

    @Query(
        """SELECT amountPaise FROM `transaction` WHERE merchantId = :merchantId AND direction = 'DEBIT'
           AND id != :excludeId AND occurredAt > :since"""
    )
    suspend fun merchantDebitHistory(merchantId: Long, excludeId: Long, since: Long): List<Long>

    @Query("SELECT * FROM `transaction` WHERE direction = 'DEBIT' AND isTransfer = 0 AND merchantId IS NOT NULL AND occurredAt > :since")
    suspend fun debitsSince(since: Long): List<TransactionEntity>

    @Query("UPDATE `transaction` SET categoryId = :categoryId, isTransfer = :isTransfer, updatedAt = :now WHERE merchantId = :merchantId")
    suspend fun recategorizeMerchant(merchantId: Long, categoryId: Long, isTransfer: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE `transaction` SET isTransfer = 1, categoryId = COALESCE(:categoryId, categoryId), updatedAt = :now WHERE id = :id")
    suspend fun markTransfer(id: Long, categoryId: Long?, now: Long = System.currentTimeMillis())

    @Query("SELECT * FROM `transaction`") suspend fun all(): List<TransactionEntity>
    @Insert suspend fun insertAll(items: List<TransactionEntity>)
}

@Dao
interface AccountDao {
    @Insert suspend fun insert(a: AccountEntity): Long
    @Update suspend fun update(a: AccountEntity)
    @Query("SELECT * FROM account WHERE id = :id") suspend fun get(id: Long): AccountEntity?
    @Query("SELECT * FROM account ORDER BY name") fun observeAll(): Flow<List<AccountEntity>>
    @Query("SELECT * FROM account") suspend fun all(): List<AccountEntity>
    @Query("DELETE FROM account WHERE id = :id") suspend fun delete(id: Long)
    @Insert suspend fun insertAll(items: List<AccountEntity>)
}

@Dao
interface MerchantDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(m: MerchantEntity): Long
    @Update suspend fun update(m: MerchantEntity)
    @Query("SELECT * FROM merchant WHERE `key` = :key") suspend fun byKey(key: String): MerchantEntity?
    @Query("SELECT * FROM merchant WHERE id = :id") suspend fun get(id: Long): MerchantEntity?
    @Query("SELECT * FROM merchant") suspend fun all(): List<MerchantEntity>
    @Insert suspend fun insertAll(items: List<MerchantEntity>)
}

@Dao
interface CategoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(c: CategoryEntity): Long
    @Update suspend fun update(c: CategoryEntity)
    @Query("SELECT * FROM category ORDER BY sortOrder, name") fun observeAll(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM category ORDER BY sortOrder, name") suspend fun all(): List<CategoryEntity>
    @Query("SELECT * FROM category WHERE name = :name COLLATE NOCASE") suspend fun byName(name: String): CategoryEntity?
    @Query("SELECT * FROM category WHERE id = :id") suspend fun get(id: Long): CategoryEntity?
    @Query("SELECT COUNT(*) FROM category") suspend fun count(): Int
    @Insert suspend fun insertAll(items: List<CategoryEntity>)
}

@Dao
interface CategoryRuleDao {
    @Upsert suspend fun upsert(r: CategoryRuleEntity)
    @Query("SELECT * FROM category_rule WHERE matchType = :type AND pattern = :pattern")
    suspend fun find(type: String, pattern: String): CategoryRuleEntity?
    @Query("SELECT * FROM category_rule") suspend fun all(): List<CategoryRuleEntity>
    @Query("SELECT * FROM category_rule ORDER BY updatedAt DESC") fun observeAll(): Flow<List<CategoryRuleEntity>>
    @Delete suspend fun delete(r: CategoryRuleEntity)
    @Insert suspend fun insertAll(items: List<CategoryRuleEntity>)
}

@Dao
interface BudgetDao {
    @Upsert suspend fun upsert(b: BudgetEntity)
    @Query("DELETE FROM budget WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM budget") fun observeAll(): Flow<List<BudgetEntity>>
    @Query("SELECT * FROM budget") suspend fun all(): List<BudgetEntity>
    @Query("SELECT * FROM budget WHERE categoryId IS NULL LIMIT 1") suspend fun overall(): BudgetEntity?
    @Query("SELECT * FROM budget WHERE categoryId = :categoryId LIMIT 1") suspend fun forCategory(categoryId: Long): BudgetEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun logAlert(log: BudgetAlertLogEntity): Long
    @Insert suspend fun insertAll(items: List<BudgetEntity>)
}

@Dao
interface RecurringBillDao {
    @Insert suspend fun insert(b: RecurringBillEntity): Long
    @Update suspend fun update(b: RecurringBillEntity)
    @Query("DELETE FROM recurring_bill WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM recurring_bill WHERE active = 1 ORDER BY nextDue") fun observeActive(): Flow<List<RecurringBillEntity>>
    @Query("SELECT * FROM recurring_bill WHERE origin != 'REMOVED' ORDER BY active DESC, nextDue") fun observeAll(): Flow<List<RecurringBillEntity>>
    @Query("SELECT * FROM recurring_bill") suspend fun all(): List<RecurringBillEntity>
    @Query("SELECT * FROM recurring_bill WHERE merchantId = :merchantId LIMIT 1") suspend fun byMerchant(merchantId: Long): RecurringBillEntity?
    @Query("SELECT * FROM recurring_bill WHERE kind = 'CARD_DUE' AND cardLast4 = :last4 LIMIT 1") suspend fun cardDue(last4: String): RecurringBillEntity?
    @Query("SELECT * FROM recurring_bill WHERE active = 1 AND nextDue BETWEEN :from AND :to ORDER BY nextDue")
    suspend fun dueBetween(from: Long, to: Long): List<RecurringBillEntity>
    @Insert suspend fun insertAll(items: List<RecurringBillEntity>)
}

@Dao
interface UnparsedDao {
    @Insert suspend fun insert(m: UnparsedMessageEntity): Long
    @Query("SELECT COUNT(*) FROM unparsed_message WHERE sender = :sender AND receivedAt = :receivedAt")
    suspend fun exists(sender: String, receivedAt: Long): Int
    @Query("SELECT * FROM unparsed_message ORDER BY receivedAt DESC") fun observeAll(): Flow<List<UnparsedMessageEntity>>
    @Query("SELECT COUNT(*) FROM unparsed_message") fun observeCount(): Flow<Int>
    @Query("DELETE FROM unparsed_message WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM unparsed_message") suspend fun all(): List<UnparsedMessageEntity>
}

@Dao
interface MaintenanceDao {
    @Query("DELETE FROM `transaction`") suspend fun clearTransactions()
    @Query("DELETE FROM account") suspend fun clearAccounts()
    @Query("DELETE FROM merchant") suspend fun clearMerchants()
    @Query("DELETE FROM category") suspend fun clearCategories()
    @Query("DELETE FROM category_rule") suspend fun clearRules()
    @Query("DELETE FROM budget") suspend fun clearBudgets()
    @Query("DELETE FROM budget_alert_log") suspend fun clearAlertLog()
    @Query("DELETE FROM recurring_bill") suspend fun clearBills()

    suspend fun clearBackedUpTables() {
        clearTransactions(); clearRules(); clearBudgets(); clearAlertLog(); clearBills()
        clearMerchants(); clearAccounts(); clearCategories()
    }
}
