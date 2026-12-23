package app.openfriday.core.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/** All money is whole paise (Long). All timestamps are epoch millis. */

@Serializable
@Entity(tableName = "account", indices = [Index("bank", "last4")])
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** BANK, CARD, WALLET, UPI */
    val type: String,
    val bank: String?,
    val last4: String?,
    val balancePaise: Long? = null,
    val balanceAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(
    tableName = "transaction",
    indices = [Index("occurredAt"), Index("amountPaise"), Index("merchantId"), Index("categoryId"), Index("accountId")],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long?,
    val amountPaise: Long,
    /** DEBIT or CREDIT */
    val direction: String,
    val merchantId: Long?,
    val categoryId: Long?,
    val occurredAt: Long,
    /** SMS, NOTIFICATION, MANUAL, RECEIPT, IMPORT */
    val source: String,
    val refNo: String? = null,
    val last4: String? = null,
    val upiId: String? = null,
    val note: String? = null,
    /** Space separated, e.g. "#goa-trip #work" */
    val tags: String? = null,
    val isTransfer: Boolean = false,
    val splitId: Long? = null,
    /** SMS sender id or app package. */
    val origin: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "merchant", indices = [Index("key", unique = true)])
data class MerchantEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    val key: String,
    val defaultCategoryId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "category", indices = [Index("name", unique = true)])
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String,
    val colour: Long,
    val parentId: Long? = null,
    val isSpending: Boolean = true,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "category_rule", indices = [Index("matchType", "pattern", unique = true)])
data class CategoryRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** MERCHANT, UPI_ID, KEYWORD */
    val matchType: String,
    val pattern: String,
    val categoryId: Long,
    val learned: Boolean = true,
    val markTransfer: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "budget", indices = [Index("categoryId", unique = true)])
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Null means the overall monthly budget. Budgets repeat every month. */
    val categoryId: Long?,
    val limitPaise: Long,
    val alertAtPct: Int = 80,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/** Remembers which budget alerts were already sent, so each fires once a month. */
@Serializable
@Entity(tableName = "budget_alert_log", primaryKeys = ["budgetId", "month", "pct"])
data class BudgetAlertLogEntity(
    val budgetId: Long,
    /** yyyy-MM */
    val month: String,
    val pct: Int,
    val at: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "recurring_bill", indices = [Index("merchantId"), Index("nextDue")])
data class RecurringBillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amountPaise: Long?,
    /** WEEKLY, MONTHLY, QUARTERLY, YEARLY */
    val cycle: String,
    val nextDue: Long,
    val accountId: Long? = null,
    val merchantId: Long? = null,
    /** SUBSCRIPTION, BILL, CARD_DUE */
    val kind: String = "BILL",
    /** DETECTED, MANUAL, SMS, or REMOVED: deleted by the person, kept so detection doesn't add it again. */
    val origin: String = "MANUAL",
    val cardLast4: String? = null,
    val active: Boolean = true,
    /** The due date the last reminder was sent for. */
    val remindedForDue: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * Bank-looking messages the parser could not read. Kept on the phone only (encrypted) so the user can add them by hand;
 * deleted when dismissed. Never backed up.
 */
@Entity(tableName = "unparsed_message", indices = [Index("receivedAt")])
data class UnparsedMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val body: String,
    val receivedAt: Long,
    /** SMS or NOTIFICATION */
    val source: String,
)
