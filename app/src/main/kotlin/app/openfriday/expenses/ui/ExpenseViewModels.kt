package app.openfriday.expenses.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AccountDao
import app.openfriday.core.db.AccountEntity
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.CategoryDao
import app.openfriday.core.db.CategoryEntity
import app.openfriday.core.db.CategoryRuleDao
import app.openfriday.core.db.CategoryRuleEntity
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.db.TransactionEntity
import app.openfriday.core.db.UnparsedDao
import app.openfriday.core.db.UnparsedMessageEntity
import app.openfriday.expenses.data.ExpenseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

private fun <T> kotlinx.coroutines.flow.Flow<T>.state(vm: ViewModel, initial: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MoneyViewModel @Inject constructor(
    private val transactions: TransactionDao,
    budgets: BudgetDao,
    unparsed: UnparsedDao,
    private val settingsRepo: app.openfriday.core.settings.SettingsRepository,
    review: app.openfriday.expenses.capture.ReviewQueue,
) : ViewModel() {
    val toCheck = review.items
    fun toggleHide() = viewModelScope.launch { settingsRepo.setHideAmounts(!settingsRepo.current().hideAmounts) }
    val month = MutableStateFlow(YearMonth.now(TimeRange.zone))
    private val range = month.map { TimeRange.month(it) }

    val spent = range.flatMapLatest { transactions.observeSpent(it.first, it.last) }.state(this, 0L)
    val byCategory = range.flatMapLatest { transactions.observeByCategory(it.first, it.last) }.state(this, emptyList())
    val byDay = range.flatMapLatest { transactions.observeByDay(it.first, it.last, TimeRange.offsetSeconds()) }.state(this, emptyList())
    val topMerchants = range.flatMapLatest { transactions.observeTopMerchants(it.first, it.last, 5) }.state(this, emptyList())
    val rows = range.flatMapLatest { transactions.observeRows(it.first, it.last) }.state(this, emptyList())
    val overallBudget = budgets.observeAll().map { all -> all.firstOrNull { it.categoryId == null }?.limitPaise }.state(this, null)
    val unparsedCount = unparsed.observeCount().state(this, 0)

    /** What changed versus last month: the same days of last month while the month is still running. */
    val insights = byCategory.map { _ ->
        val m = month.value
        val cur = TimeRange.month(m)
        val prev = TimeRange.month(m.minusMonths(1))
        val now = System.currentTimeMillis()
        val running = now < cur.last
        val end = if (running) now else cur.last
        val prevEnd = if (running) minOf(prev.last, prev.first + (now - cur.first)) else prev.last
        fun toMap(l: List<app.openfriday.core.db.CategoryTotal>) = l.groupBy { it.name ?: "Other" }.mapValues { (_, v) -> v.sumOf { it.totalPaise } }
        app.openfriday.finance.SpendInsights.compare(
            toMap(transactions.byCategory(cur.first, end)), toMap(transactions.byCategory(prev.first, prevEnd)),
        )
    }.state(this, emptyList())

    fun previousMonth() { month.value = month.value.minusMonths(1) }
    fun nextMonth() { if (month.value < YearMonth.now(TimeRange.zone)) month.value = month.value.plusMonths(1) }
}

@HiltViewModel
class TransactionEditViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val transactions: TransactionDao,
    private val repo: ExpenseRepository,
    private val unparsed: UnparsedDao,
    private val merchants: app.openfriday.core.db.MerchantDao,
    categories: CategoryDao,
    accounts: AccountDao,
) : ViewModel() {
    val id: Long = savedState.get<Long>("id") ?: 0L
    val prefillAmount: Long = savedState.get<Long>("amount") ?: 0L
    val prefillNote: String? = savedState.get<String>("note")
    val prefillAt: Long = savedState.get<Long>("at") ?: 0L
    val prefillMerchant: String? = savedState.get<String>("merchant")
    private val unparsedId: Long = savedState.get<Long>("unparsedId") ?: 0L

    val categories = categories.observeAll().state(this, emptyList())
    val accounts = accounts.observeAll().state(this, emptyList())

    data class Loaded(val tx: TransactionEntity, val merchantName: String?)
    val loaded = MutableStateFlow<Loaded?>(null)

    init {
        if (id != 0L) viewModelScope.launch {
            val tx = transactions.get(id) ?: return@launch
            loaded.value = Loaded(tx, tx.merchantId?.let { merchants.get(it)?.displayName })
        }
    }

    fun save(
        amountPaise: Long, direction: String, merchant: String?, categoryId: Long?, at: Long, note: String?,
        tags: String?, isTransfer: Boolean, accountId: Long?, applyToMerchant: Boolean, done: () -> Unit,
    ) = viewModelScope.launch {
        val original = loaded.value?.tx
        if (original == null) {
            repo.addManual(amountPaise, direction, merchant, categoryId, at, note, tags, accountId)
            if (unparsedId != 0L) unparsed.delete(unparsedId)
        } else {
            repo.saveEdit(original.copy(accountId = accountId), amountPaise, direction, merchant, categoryId, at, note, tags, isTransfer, applyToMerchant)
        }
        done()
    }

    fun delete(done: () -> Unit) = viewModelScope.launch {
        val old = loaded.value?.tx
        repo.delete(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Payment deleted") { repo.restore(old) }
        done()
    }
}

@HiltViewModel
class BudgetsViewModel @Inject constructor(
    private val repo: ExpenseRepository,
    budgets: BudgetDao,
    categories: CategoryDao,
    private val transactions: TransactionDao,
) : ViewModel() {
    private val month = TimeRange.month()
    val categories = categories.observeAll().state(this, emptyList())
    val budgets = budgets.observeAll().state(this, emptyList())
    val spentByCategory = transactions.observeByCategory(month.first, month.last)
        .map { list -> list.associate { it.categoryId to it.totalPaise } }.state(this, emptyMap())
    val spentTotal = transactions.observeSpent(month.first, month.last).state(this, 0L)

    fun set(categoryId: Long?, limitPaise: Long, alertAt: Int) = viewModelScope.launch { repo.setBudget(categoryId, limitPaise, alertAt) }
    fun delete(id: Long) = viewModelScope.launch {
        val old = budgets.value.firstOrNull { it.id == id }
        repo.deleteBudget(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Budget removed") { repo.setBudget(old.categoryId, old.limitPaise, old.alertAtPct) }
    }

    /** Limits based on the last three full months, by category (null = everything together). */
    val suggestions = kotlinx.coroutines.flow.MutableStateFlow<Map<Long?, Long>>(emptyMap())
    init {
        viewModelScope.launch {
            val now = java.time.YearMonth.now(TimeRange.zone)
            val months = (1..3L).map { m -> TimeRange.month(now.minusMonths(m)).let { transactions.byCategory(it.first, it.last) } }
            val ids = months.flatten().mapNotNull { it.categoryId }.toSet()
            suggestions.value = buildMap {
                ids.forEach { id -> app.openfriday.finance.BudgetHints.suggest(months.map { l -> l.filter { it.categoryId == id }.sumOf { it.totalPaise } })?.let { put(id, it) } }
                app.openfriday.finance.BudgetHints.suggest(months.map { l -> l.sumOf { it.totalPaise } })?.let { put(null, it) }
            }
        }
    }
}

@HiltViewModel
class BillsViewModel @Inject constructor(private val repo: ExpenseRepository, bills: RecurringBillDao) : ViewModel() {
    val bills = bills.observeAll().state(this, emptyList())
    fun add(name: String, amountPaise: Long?, cycle: String, nextDue: Long) = viewModelScope.launch { repo.addBill(name, amountPaise, cycle, nextDue) }
    fun setActive(b: RecurringBillEntity, active: Boolean) = viewModelScope.launch { repo.updateBill(b.copy(active = active)) }
    fun delete(b: RecurringBillEntity) = viewModelScope.launch {
        repo.deleteBill(b)
        app.openfriday.ui.common.Undo.offer("Deleted ${b.name}") { repo.undoDeleteBill(b) }
    }

    init { viewModelScope.launch { runCatching { repo.settlePaidBills() } } }

    /** Moves the bill to its next due date (a card bill moves a month; the next statement SMS corrects it). */
    fun markPaid(b: RecurringBillEntity) = viewModelScope.launch {
        repo.advanceBill(if (b.kind == "CARD_DUE") b.copy(cycle = "MONTHLY") else b)
        app.openfriday.ui.common.Undo.offer("${b.name} moved to its next due date") { repo.updateBill(b) }
    }
}

@HiltViewModel
class AccountsViewModel @Inject constructor(private val repo: ExpenseRepository, private val dao: AccountDao) : ViewModel() {
    val accounts = dao.observeAll().state(this, emptyList())
    fun rename(a: AccountEntity, name: String) = viewModelScope.launch { repo.renameAccount(a, name) }
    fun delete(a: AccountEntity) = viewModelScope.launch { dao.delete(a.id) }
}

@HiltViewModel
class CategoriesViewModel @Inject constructor(
    private val repo: ExpenseRepository,
    private val rulesDao: CategoryRuleDao,
    categories: CategoryDao,
) : ViewModel() {
    val categories = categories.observeAll().state(this, emptyList())
    val rules = combine(rulesDao.observeAll(), categories.observeAll()) { rules, cats ->
        val byId = cats.associateBy(CategoryEntity::id)
        rules.map { it to (byId[it.categoryId]?.name ?: "?") }
    }.state(this, emptyList())

    fun addCategory(name: String, colour: Long, isSpending: Boolean) = viewModelScope.launch { repo.addCategory(name, colour, isSpending) }
    fun deleteRule(r: CategoryRuleEntity) = viewModelScope.launch { rulesDao.delete(r); app.openfriday.ui.common.Undo.offer("Rule for ${r.pattern} deleted") { rulesDao.upsert(r) } }
}

@HiltViewModel
class UnparsedViewModel @Inject constructor(private val dao: UnparsedDao) : ViewModel() {
    val messages = dao.observeAll().state(this, emptyList())
    fun delete(m: UnparsedMessageEntity) = viewModelScope.launch { dao.delete(m.id); app.openfriday.ui.common.Undo.offer("Message removed") { dao.insert(m) } }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(transactions: TransactionDao, categories: CategoryDao, accounts: AccountDao) : ViewModel() {
    data class Filter(val query: String = "", val categoryId: Long? = null, val accountId: Long? = null, val minRupees: Long? = null, val maxRupees: Long? = null)
    val filter = MutableStateFlow(Filter())
    val categories = categories.observeAll().state(this, emptyList())
    val accounts = accounts.observeAll().state(this, emptyList())
    val results = filter.flatMapLatest { f ->
        transactions.search(
            f.query.trim(), f.categoryId, f.accountId, (f.minRupees ?: 0) * 100, (f.maxRupees?.times(100)) ?: Long.MAX_VALUE,
            0L, Long.MAX_VALUE,
        )
    }.state(this, emptyList())
}
