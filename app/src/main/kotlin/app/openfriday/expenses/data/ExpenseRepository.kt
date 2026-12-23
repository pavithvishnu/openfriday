package app.openfriday.expenses.data

import android.content.Context
import androidx.room.withTransaction
import app.openfriday.core.db.AccountEntity
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.BudgetEntity
import app.openfriday.core.db.CategoryEntity
import app.openfriday.core.db.CategoryRuleEntity
import app.openfriday.core.db.MerchantEntity
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.db.TransactionEntity
import app.openfriday.finance.BillDates
import app.openfriday.parsing.CategoryRule
import app.openfriday.parsing.MerchantNormalizer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Writes that touch more than one table: merchants, learned rules, manual entries. */
@Singleton
class ExpenseRepository @Inject constructor(private val db: AppDatabase, @ApplicationContext private val context: Context) {

    suspend fun merchantFor(name: String?, upiId: String? = null): MerchantEntity? {
        val display = MerchantNormalizer.displayName(name, upiId) ?: return null
        val key = MerchantNormalizer.key(display)
        if (key.isEmpty()) return null
        db.merchants().byKey(key)?.let { return it }
        val id = db.merchants().insert(MerchantEntity(displayName = display, key = key))
        return if (id > 0) db.merchants().get(id) else db.merchants().byKey(key)
    }

    suspend fun learnedRules(): List<CategoryRule> {
        val cats = db.categories().all().associateBy { it.id }
        return db.rules().all().mapNotNull { r ->
            val cat = cats[r.categoryId] ?: return@mapNotNull null
            CategoryRule(CategoryRule.MatchType.valueOf(r.matchType), r.pattern, cat.name, r.learned, r.markTransfer)
        }
    }

    suspend fun addManual(
        amountPaise: Long,
        direction: String,
        merchantName: String?,
        categoryId: Long?,
        occurredAt: Long,
        note: String?,
        tags: String?,
        accountId: Long?,
    ): Long {
        val merchant = merchantFor(merchantName)
        return db.transactions().insert(
            TransactionEntity(
                accountId = accountId, amountPaise = amountPaise, direction = direction, merchantId = merchant?.id,
                categoryId = categoryId, occurredAt = occurredAt, source = "MANUAL", note = note?.ifBlank { null },
                tags = tags?.ifBlank { null },
            ),
        )
    }

    /**
     * Saves an edited transaction. When the category or transfer flag changed and the transaction has a merchant,
     * Openfriday learns it as a rule and, if [applyToMerchant], re-files that merchant's other transactions too.
     */
    suspend fun saveEdit(
        original: TransactionEntity,
        amountPaise: Long,
        direction: String,
        merchantName: String?,
        categoryId: Long?,
        occurredAt: Long,
        note: String?,
        tags: String?,
        isTransfer: Boolean,
        applyToMerchant: Boolean,
    ) = db.withTransaction {
        val merchant = merchantFor(merchantName)
        val updated = original.copy(
            amountPaise = amountPaise, direction = direction, merchantId = merchant?.id, categoryId = categoryId,
            occurredAt = occurredAt, note = note?.ifBlank { null }, tags = tags?.ifBlank { null }, isTransfer = isTransfer,
            updatedAt = System.currentTimeMillis(),
        )
        db.transactions().update(updated)
        // Remembered, so the transfer check never puts back what the user switched off.
        if (isTransfer != original.isTransfer) notTransfers.edit().apply {
            if (isTransfer) remove("${original.id}") else putBoolean("${original.id}", true)
        }.apply()
        val categoryChanged = categoryId != original.categoryId || isTransfer != original.isTransfer
        if (categoryChanged && merchant != null && categoryId != null) {
            val existing = db.rules().find("MERCHANT", merchant.key)
            db.rules().upsert(
                (existing ?: CategoryRuleEntity(matchType = "MERCHANT", pattern = merchant.key, categoryId = categoryId))
                    .copy(categoryId = categoryId, markTransfer = isTransfer, learned = true, updatedAt = System.currentTimeMillis()),
            )
            db.merchants().update(merchant.copy(defaultCategoryId = categoryId, updatedAt = System.currentTimeMillis()))
            if (applyToMerchant) db.transactions().recategorizeMerchant(merchant.id, categoryId, isTransfer)
        }
    }

    private val notTransfers get() = context.getSharedPreferences("not_transfers", Context.MODE_PRIVATE)

    /** True when the user switched "Transfer between my accounts" off for this transaction. */
    fun saidNotTransfer(id: Long) = notTransfers.getBoolean("$id", false)

    suspend fun delete(id: Long) = db.transactions().delete(id)
    suspend fun restore(tx: app.openfriday.core.db.TransactionEntity) = db.transactions().insert(tx)

    suspend fun addCategory(name: String, colour: Long, isSpending: Boolean): Long =
        db.categories().insert(CategoryEntity(name = name.trim(), icon = "label", colour = colour, isSpending = isSpending, sortOrder = 100))

    suspend fun setBudget(categoryId: Long?, limitPaise: Long, alertAtPct: Int) {
        val existing = if (categoryId == null) db.budgets().overall() else db.budgets().forCategory(categoryId)
        db.budgets().upsert(
            (existing ?: BudgetEntity(categoryId = categoryId, limitPaise = limitPaise))
                .copy(limitPaise = limitPaise, alertAtPct = alertAtPct, updatedAt = System.currentTimeMillis()),
        )
    }

    suspend fun deleteBudget(id: Long) = db.budgets().delete(id)

    suspend fun addBill(name: String, amountPaise: Long?, cycle: String, nextDue: Long) =
        db.bills().insert(RecurringBillEntity(name = name, amountPaise = amountPaise, cycle = cycle, nextDue = nextDue, origin = "MANUAL"))

    suspend fun updateBill(b: RecurringBillEntity) = db.bills().update(b.copy(updatedAt = System.currentTimeMillis()))

    /** A bill Friday found itself is only hidden, so the next check doesn't find and add it again. */
    suspend fun deleteBill(b: RecurringBillEntity) {
        if (b.merchantId != null) db.bills().update(b.copy(active = false, origin = "REMOVED", updatedAt = System.currentTimeMillis()))
        else db.bills().delete(b.id)
    }

    /** Puts back a bill deleted a moment ago. */
    suspend fun undoDeleteBill(b: RecurringBillEntity) {
        if (db.bills().all().any { it.id == b.id }) db.bills().update(b) else db.bills().insert(b)
    }

    /** The real day of the month of bills due on the 29th to 31st, so short months don't move them for good. */
    private val billDays get() = context.getSharedPreferences("bill_days", Context.MODE_PRIVATE)

    /** Moves a paid (or skipped) bill to its next due date. */
    suspend fun advanceBill(b: RecurringBillEntity) {
        val zone = ZoneId.systemDefault()
        val due = Instant.ofEpochMilli(b.nextDue).atZone(zone)
        val saved = billDays.getInt("day_${b.id}", 0)
        // The saved day counts only while the date still fits it (the person may have changed the date).
        val day = if (saved > due.dayOfMonth && due.dayOfMonth == due.toLocalDate().lengthOfMonth()) saved else due.dayOfMonth
        BillDates.anchor(due.toLocalDate())?.let { if (it >= saved) billDays.edit().putInt("day_${b.id}", it).apply() }
        val next = BillDates.next(due.toLocalDate(), b.cycle, day).atTime(due.toLocalTime()).atZone(zone)
        updateBill(b.copy(nextDue = next.toInstant().toEpochMilli(), remindedForDue = null))
    }

    /**
     * Moves bills on once a matching payment has come in. Nothing is moved just because its date passed: such a bill
     * stays overdue until it's paid, skipped or deleted. Returns the names of the bills found paid.
     */
    suspend fun settlePaidBills(): List<String> {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val open = db.bills().all().filter { it.active && it.kind != "CARD_DUE" && it.nextDue < now + DAY }
        if (open.isEmpty()) return emptyList()
        val names = db.merchants().all().associate { it.id to it.displayName }
        val payments = db.transactions().debitsSince(open.minOf { it.nextDue } - 11 * DAY).map { t ->
            BillDates.Payment(Instant.ofEpochMilli(t.occurredAt).atZone(zone).toLocalDate(), t.merchantId?.let { names[it] } ?: t.note, t.merchantId, t.amountPaise)
        }
        return open.filter { b ->
            BillDates.paidBy(b.name, b.merchantId, b.amountPaise, Instant.ofEpochMilli(b.nextDue).atZone(zone).toLocalDate(), b.cycle, payments) != null
        }.onEach { advanceBill(it) }.map { it.name }
    }

    suspend fun renameAccount(a: AccountEntity, name: String) =
        db.accounts().update(a.copy(name = name, updatedAt = System.currentTimeMillis()))

    private companion object { const val DAY = 86_400_000L }
}
