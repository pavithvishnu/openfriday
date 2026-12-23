package app.openfriday.expenses.capture

import android.content.Context
import androidx.glance.appwidget.updateAll
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AccountEntity
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.BudgetAlertLogEntity
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.db.TransactionEntity
import app.openfriday.core.db.UnparsedMessageEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.expenses.data.ExpenseRepository
import app.openfriday.expenses.widget.TodayWidget
import app.openfriday.parsing.CaptureSource
import app.openfriday.parsing.CardStatement
import app.openfriday.parsing.Categorizer
import app.openfriday.parsing.DefaultCategory
import app.openfriday.parsing.Direction
import app.openfriday.parsing.DuplicateMatcher
import app.openfriday.parsing.InstrumentType
import app.openfriday.parsing.Money
import app.openfriday.parsing.NotificationParser
import app.openfriday.parsing.ParsedTransaction
import app.openfriday.parsing.SelfTransfers
import app.openfriday.parsing.SmsParseResult
import app.openfriday.parsing.SmsParser
import app.openfriday.parsing.SpendRules
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The single entry point for captured payments: parse, merge duplicates, file under a category, store,
 * then check budgets and unusual spending.
 */
@Singleton
class TransactionIngestor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val repo: ExpenseRepository,
    private val settings: SettingsRepository,
    private val notifier: Notifier,
    private val watch: app.openfriday.wear.WatchSync,
    private val renewals: app.openfriday.life.Renewals,
    private val splits: app.openfriday.life.Splits,
    private val epf: app.openfriday.portfolio.data.EpfSync,
    private val review: ReviewQueue,
    private val bus: app.openfriday.events.EventBus,
) {
    private val mutex = Mutex()

    sealed interface Outcome {
        data class Added(val id: Long) : Outcome
        data class Merged(val id: Long) : Outcome
        data object Statement : Outcome
        data object Unparsed : Outcome
        data object Skipped : Outcome
        /** Parsed, but unclear: held in "Payments to check". */
        data object Held : Outcome
    }

    /** [quiet] skips notifications, used when scanning old SMS. */
    suspend fun onSms(sender: String, body: String, receivedAt: Long, quiet: Boolean = false): Outcome {
        runCatching { renewals.onMessage(sender, body, receivedAt, quiet) }
        // EPFO balance messages update the EPF holding; they are not spending.
        if (runCatching { epf.onSms(sender, body, receivedAt, quiet) }.getOrDefault(false)) return Outcome.Skipped
        return when (val r = SmsParser.parse(sender, body, receivedAt)) {
            is SmsParseResult.Transaction -> ingest(r.tx, quiet)
            is SmsParseResult.Statement -> { onStatement(r.statement); Outcome.Statement }
            SmsParseResult.Unrecognized -> {
                mutex.withLock {
                    if (db.unparsed().exists(sender, receivedAt) == 0) {
                        db.unparsed().insert(UnparsedMessageEntity(sender = sender, body = body, receivedAt = receivedAt, source = "SMS"))
                    }
                }
                Outcome.Unparsed
            }
            is SmsParseResult.Ignored -> Outcome.Skipped
        }
    }

    /**
     * Reads every "Not parsed" message again, once after each app update, because only a new parser can read them
     * differently. Ones that now parse are added, ones that aren't banking messages are dropped, the rest stay for review.
     */
    suspend fun reparseUnparsedAfterUpdate() {
        val prefs = context.getSharedPreferences("ingest", Context.MODE_PRIVATE)
        val version = app.openfriday.BuildConfig.VERSION_CODE
        if (prefs.getInt("reparsed_with", 0) == version) return
        reparseUnparsed()
        prefs.edit().putInt("reparsed_with", version).apply()
    }

    suspend fun reparseUnparsed(): Pair<Int, Int> {
        var added = 0; var removed = 0
        for (m in db.unparsed().all()) {
            if (m.source != "SMS") continue
            if (runCatching { epf.onSms(m.sender, m.body, m.receivedAt, quiet = true) }.getOrDefault(false)) { db.unparsed().delete(m.id); removed++; continue }
            when (val r = SmsParser.parse(m.sender, m.body, m.receivedAt)) {
                is SmsParseResult.Transaction -> { if (ingest(r.tx, quiet = true) is Outcome.Added) added++; db.unparsed().delete(m.id); removed++ }
                is SmsParseResult.Statement -> { onStatement(r.statement); db.unparsed().delete(m.id); removed++ }
                is SmsParseResult.Ignored -> { db.unparsed().delete(m.id); removed++ }
                SmsParseResult.Unrecognized -> Unit
            }
        }
        return added to removed
    }

    suspend fun onNotification(pkg: String, title: String?, text: String?, postedAt: Long): Outcome {
        val tx = NotificationParser.parse(pkg, title, text, postedAt) ?: return Outcome.Skipped
        return ingest(tx, quiet = false)
    }

    suspend fun ingest(p: ParsedTransaction, quiet: Boolean, checked: Boolean = false): Outcome {
        if (!checked) {
            val doubts = app.openfriday.parsing.ParseConfidence.doubts(p)
            if (doubts.isNotEmpty()) { review.hold(p, doubts); return Outcome.Held }
        }
        val outcome = mutex.withLock { store(p) }
        if (outcome is Outcome.Added) {
            if (!quiet) afterInsert(outcome.id)
            // Old messages read in bulk aren't events, and the widgets and watch are updated once at the end.
            if (quiet) { refreshSoon(); return outcome }
            runCatching {
                val cat = db.transactions().get(outcome.id)?.categoryId?.let { db.categories().get(it)?.name }
                bus.publish(app.openfriday.events.FridayEvent.transaction(outcome.id, p.amountPaise, p.direction == Direction.DEBIT, cat, quiet))
            }
            refreshSurfaces()
        }
        return outcome
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var refresh: Job? = null

    /** Updates widgets and the watch once, two seconds after the last of a run of quiet additions. */
    @Synchronized private fun refreshSoon() {
        refresh?.cancel()
        refresh = scope.launch { delay(2_000); refreshSurfaces() }
    }

    private suspend fun refreshSurfaces() {
        app.openfriday.expenses.widget.updateAllWidgets(context)
        runCatching { watch.push() }
    }

    private suspend fun store(p: ParsedTransaction): Outcome {
        val direction = p.direction.name
        val capture = DuplicateMatcher.Capture(p.amountPaise, p.direction, p.occurredAt, p.source, p.refNo, p.last4)
        val window = DuplicateMatcher.CROSS_SOURCE_WINDOW_MS
        val existing = db.transactions().findCandidates(p.amountPaise, direction, p.occurredAt - window, p.occurredAt + window)
            .firstOrNull { e ->
                DuplicateMatcher.isSamePayment(
                    capture,
                    DuplicateMatcher.Capture(e.amountPaise, Direction.valueOf(e.direction), e.occurredAt,
                        CaptureSource.valueOf(e.source), e.refNo, e.last4),
                )
            }

        val account = accountFor(p)
        // An older message (a late email, an inbox scan) must not replace a newer balance.
        if (account != null && p.balancePaise != null && p.occurredAt >= (account.balanceAt ?: 0L)) {
            db.accounts().update(account.copy(balancePaise = p.balancePaise, balanceAt = p.occurredAt, updatedAt = System.currentTimeMillis()))
        }

        val saysTransfer = p.selfTransferHint || namesOtherOwnAccount(p, account)

        if (existing != null) {
            // Same payment seen twice (SMS + app notification). Keep the bank's details and fill any gaps.
            val merchant = if (existing.merchantId == null) repo.merchantFor(p.counterparty, p.upiId) else null
            db.transactions().update(
                existing.copy(
                    accountId = existing.accountId ?: account?.id,
                    refNo = existing.refNo ?: p.refNo,
                    last4 = existing.last4 ?: p.last4,
                    upiId = existing.upiId ?: p.upiId,
                    merchantId = existing.merchantId ?: merchant?.id,
                    source = if (p.source == CaptureSource.SMS) "SMS" else existing.source,
                    occurredAt = minOf(existing.occurredAt, p.occurredAt),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            markTransfers(existing.id, p.amountPaise, p.occurredAt, saysTransfer)
            return Outcome.Merged(existing.id)
        }

        val merchant = repo.merchantFor(p.counterparty, p.upiId)
        val decision = Categorizer(repo.learnedRules()).categorize(p.counterparty, p.upiId, p.direction, saysTransfer)
        val category = db.categories().byName(decision.categoryName)
        val id = db.transactions().insert(
            TransactionEntity(
                accountId = account?.id,
                amountPaise = p.amountPaise,
                direction = direction,
                merchantId = merchant?.id,
                categoryId = category?.id,
                occurredAt = p.occurredAt,
                source = p.source.name,
                refNo = p.refNo,
                last4 = p.last4,
                upiId = p.upiId,
                isTransfer = decision.isTransfer,
                origin = p.origin,
                note = if (p.autopay) "Autopay" else null,
            ),
        )
        markTransfers(id, p.amountPaise, p.occurredAt, saysTransfer)
        return Outcome.Added(id)
    }

    /** "Sent from A/c XX1234 to A/c XX5678", where both are the user's. */
    private suspend fun namesOtherOwnAccount(p: ParsedTransaction, account: AccountEntity?): Boolean {
        val other = p.otherLast4 ?: return false
        return account != null && db.accounts().all().any { a ->
            a.id != account.id && a.type == "BANK" && a.last4 != null && (a.last4.endsWith(other) || other.endsWith(a.last4))
        }
    }

    /** Checks a payment just stored, and the other side of it that may have come in earlier. */
    private suspend fun markTransfers(id: Long, amountPaise: Long, at: Long, saysTransfer: Boolean) {
        val window = SelfTransfers.REF_WINDOW_MS
        val near = Direction.entries.flatMap { db.transactions().findCandidates(amountPaise, it.name, at - window, at + window) }
        markTransfers(near, if (saysTransfer) setOf(id) else emptySet())
    }

    /** Marks the transfers among [txs]. What the user decided, by a learned rule or by switching it off, always stands. */
    private suspend fun markTransfers(txs: List<TransactionEntity>, known: Set<Long> = emptySet()): Int {
        val rules = Categorizer(repo.learnedRules())
        val accounts = db.accounts().all().associate { it.id to it.type }
        val names = txs.mapNotNull { it.merchantId }.distinct().associateWith { db.merchants().get(it)?.displayName }
        val open = txs.filter { t ->
            val rule = rules.categorize(t.merchantId?.let { names[it] }, t.upiId, Direction.valueOf(t.direction), false).fromRule
            t.source != "MANUAL" && !repo.saidNotTransfer(t.id) && (rule == null || rule.markTransfer)
        }
        val s = settings.current()
        val own = s.bankNames + listOf(s.userName).filter { SelfTransfers.isFullName(it) }
        val found = SelfTransfers.find(
            open.map { t ->
                SelfTransfers.Leg(
                    t.id, t.amountPaise, Direction.valueOf(t.direction), t.occurredAt, t.accountId?.takeIf { accounts[it] == "BANK" },
                    t.merchantId?.let { names[it] } ?: t.upiId?.substringBefore('@'), t.refNo, t.accountId?.takeIf { accounts[it] == "CARD" },
                )
            },
            own,
        )
        val fresh = found.learnedNames.filterNot { SelfTransfers.isOwnName(it, own) }
        if (fresh.isNotEmpty()) settings.addBankNames(fresh)
        val change = open.filter { !it.isTransfer && (it.id in found.ids || it.id in known) }
        if (change.isEmpty()) return 0
        val category = db.categories().byName(DefaultCategory.TRANSFERS.label)?.id
        change.forEach { db.transactions().markTransfer(it.id, category) }
        refreshSoon()
        return change.size
    }

    /** Looks for transfers in everything stored so far. Returns how many were newly marked. */
    suspend fun findPastTransfers(): Int = mutex.withLock {
        val first = markTransfers(db.transactions().all())
        // A name learned in the first pass can explain payments whose other side was never seen.
        first + markTransfers(db.transactions().all())
    }

    /** Corrects payments saved before transfers were matched across accounts. */
    suspend fun findPastTransfersOnce() {
        val prefs = context.getSharedPreferences("ingest", Context.MODE_PRIVATE)
        if (prefs.getBoolean("past_transfers_found", false)) return
        findPastTransfers()
        // Money received on a card with no sender is a bill payment, even when the bank side was never seen.
        mutex.withLock {
            val cards = db.accounts().all().filter { it.type == "CARD" }.map { it.id }.toSet()
            val paid = db.transactions().all().filter { it.direction == "CREDIT" && it.merchantId == null && it.upiId == null && it.accountId in cards }
            markTransfers(paid, paid.map { it.id }.toSet())
        }
        prefs.edit().putBoolean("past_transfers_found", true).apply()
    }

    private suspend fun accountFor(p: ParsedTransaction): AccountEntity? {
        val last4 = p.last4 ?: return null
        val all = db.accounts().all()
        val type = when (p.instrument) {
            InstrumentType.CREDIT_CARD, InstrumentType.DEBIT_CARD -> "CARD"
            InstrumentType.WALLET -> "WALLET"
            InstrumentType.UPI_APP, InstrumentType.BANK_ACCOUNT -> "BANK"
        }
        all.firstOrNull { a ->
            a.last4 != null && (a.last4.endsWith(last4) || last4.endsWith(a.last4)) &&
                (p.bank == null || a.bank == null || a.bank == p.bank?.name) &&
                (p.instrument == InstrumentType.UPI_APP || a.type == type)
        }?.let { return it }
        val bank = p.bank ?: return null
        val label = when (type) {
            "CARD" -> if (p.instrument == InstrumentType.DEBIT_CARD) "debit card" else "credit card"
            else -> "account"
        }
        val name = "${bank.displayName} $label ••$last4"
        val id = db.accounts().insert(AccountEntity(name = name, type = type, bank = bank.name, last4 = last4))
        return db.accounts().get(id)
    }

    private suspend fun onStatement(s: CardStatement) {
        val due = s.dueDate ?: return
        val last4 = s.last4 ?: "card"
        mutex.withLock {
            val existing = db.bills().cardDue(last4)
            val name = "${s.bank?.displayName ?: "Credit"} card ••$last4"
            if (existing == null) {
                db.bills().insert(
                    RecurringBillEntity(name = name, amountPaise = s.totalDuePaise, cycle = "MONTHLY", nextDue = due,
                        kind = "CARD_DUE", origin = "SMS", cardLast4 = last4),
                )
            } else {
                db.bills().update(existing.copy(amountPaise = s.totalDuePaise, nextDue = due, active = true,
                    updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private suspend fun afterInsert(id: Long) {
        val tx = db.transactions().get(id) ?: return
        val s = settings.current()
        val merchantName = tx.merchantId?.let { db.merchants().get(it)?.displayName }
        val category = tx.categoryId?.let { db.categories().get(it) }
        val amount = if (s.hideAmounts) "₹•••" else Money.formatInr(tx.amountPaise)

        if (s.notifyNewTransactions) {
            val verb = if (tx.direction == "DEBIT") "Paid" else "Received"
            val who = merchantName?.let { if (tx.direction == "DEBIT") " to $it" else " from $it" }.orEmpty()
            notifier.post(
                Notifier.Channel.TRANSACTIONS, (2_000_000 + id % 1_000_000).toInt(),
                if (tx.isTransfer) "Moved $amount between your accounts" else "$verb $amount$who", "Filed under ${category?.name ?: "Other"}. Tap to change.",
                route = "transaction/$id", actionLabel = "Change category", actionRoute = "transaction/$id",
            )
        }
        if (tx.direction == "CREDIT" && !tx.isTransfer) runCatching { splits.onCredit(merchantName ?: tx.upiId, tx.amountPaise) }
        if (tx.direction != "DEBIT" || tx.isTransfer || category?.isSpending == false) return

        checkBudgets(tx, category?.id, s.hideAmounts)

        if (s.unusualSpendAlerts && tx.merchantId != null) {
            val history = db.transactions().merchantDebitHistory(tx.merchantId, tx.id, tx.occurredAt - 180L * 86_400_000L)
            if (SpendRules.isUnusual(tx.amountPaise, history)) {
                notifier.post(
                    Notifier.Channel.UNUSUAL, (5_000_000 + id % 1_000_000).toInt(),
                    "Unusual charge at ${merchantName ?: "a merchant"}",
                    "$amount is about ${(tx.amountPaise / maxOf(1, history.sorted()[history.size / 2]))}x your usual spend there.",
                    route = "transaction/$id",
                )
            }
        }
    }

    private suspend fun checkBudgets(tx: TransactionEntity, categoryId: Long?, hide: Boolean) {
        val month = TimeRange.month(TimeRange.monthOf(tx.occurredAt))
        val monthKey = TimeRange.monthOf(tx.occurredAt).format(DateTimeFormatter.ofPattern("yyyy-MM"))
        val budgets = listOfNotNull(db.budgets().overall(), categoryId?.let { db.budgets().forCategory(it) })
        for (b in budgets) {
            val after = if (b.categoryId == null) db.transactions().spent(month.first, month.last)
            else db.transactions().spentInCategory(b.categoryId, month.first, month.last)
            val before = after - tx.amountPaise
            val pct = SpendRules.crossedThreshold(before, after, b.limitPaise, b.alertAtPct) ?: continue
            if (db.budgets().logAlert(BudgetAlertLogEntity(b.id, monthKey, pct)) == -1L) continue
            val name = b.categoryId?.let { db.categories().get(it)?.name } ?: "Monthly"
            val left = b.limitPaise - after
            val text = if (hide) "$name budget is at $pct%." else if (left >= 0) {
                "${Money.formatInr(after, false)} of ${Money.formatInr(b.limitPaise, false)} used, ${Money.formatInr(left, false)} left."
            } else {
                "${Money.formatInr(-left, false)} over the ${Money.formatInr(b.limitPaise, false)} budget."
            }
            notifier.post(Notifier.Channel.BUDGETS, (6_000_000 + b.id * 10 + pct / 10).toInt(),
                if (pct >= 100) "$name budget used up" else "$name budget at $pct%", text, route = "budgets")
        }
    }
}
