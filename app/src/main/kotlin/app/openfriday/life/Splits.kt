package app.openfriday.life

import android.content.Context
import android.net.Uri
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.SplitEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.parsing.Money
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared expenses: who owes you and whom you owe. Positive amounts are owed to you. A UPI credit from someone
 * for the amount they owe settles their entry by itself.
 */
@Singleton
class Splits @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LifeDao,
    private val notifier: Notifier,
) {
    val all = dao.observeSplits()
    private val prefs get() = context.getSharedPreferences("splits", Context.MODE_PRIVATE)

    var myUpiId: String
        get() = prefs.getString("upi", "").orEmpty()
        set(v) = prefs.edit().putString("upi", v.trim()).apply()

    data class Balance(val person: String, val paise: Long, val open: Int)

    /** Splits [totalPaise] equally between you and [people]; each of them owes their share. */
    suspend fun splitEqually(totalPaise: Long, people: List<String>, note: String?, transactionId: Long?, includeMe: Boolean = true): Long {
        val names = people.map { it.trim().replaceFirstChar(Char::uppercase) }.filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty() || totalPaise <= 0) return 0
        val share = totalPaise / (names.size + if (includeMe) 1 else 0)
        names.forEach { dao.upsertSplit(SplitEntity(person = it, amountPaise = share, note = note, transactionId = transactionId)) }
        return share
    }

    suspend fun add(person: String, paise: Long, note: String?) {
        dao.upsertSplit(SplitEntity(person = person.trim().replaceFirstChar(Char::uppercase), amountPaise = paise, note = note))
    }

    suspend fun settle(person: String) {
        val now = System.currentTimeMillis()
        dao.splits().filter { !it.settled && it.person.equals(person, true) }.forEach { dao.upsertSplit(it.copy(settled = true, settledAt = now)) }
    }

    suspend fun settleOne(s: SplitEntity) = dao.upsertSplit(s.copy(settled = true, settledAt = System.currentTimeMillis()))
    suspend fun delete(id: Long) {
        val old = dao.splits().firstOrNull { it.id == id }
        dao.deleteSplit(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Split deleted") { dao.upsertSplit(old) }
    }

    suspend fun balances(): List<Balance> = balancesOf(dao.splits())

    /**
     * A credit from [from] that matches what that person owes (one entry or their whole balance) settles it.
     * Returns the person's name when something was settled.
     */
    suspend fun onCredit(from: String?, paise: Long): String? {
        if (from.isNullOrBlank()) return null
        val open = dao.splits().filter { !it.settled && it.amountPaise > 0 }
        val person = open.map { it.person }.distinct().firstOrNull { nameMatches(it, from) } ?: return null
        val mine = open.filter { it.person == person }
        val now = System.currentTimeMillis()
        val hit = when {
            mine.sumOf { it.amountPaise } == paise -> mine
            else -> listOfNotNull(mine.firstOrNull { it.amountPaise == paise })
        }
        if (hit.isEmpty()) return null
        hit.forEach { dao.upsertSplit(it.copy(settled = true, settledAt = now)) }
        notifier.post(Notifier.Channel.TRANSACTIONS, 7_600_000 + Math.floorMod(person.hashCode(), 1000),
            "$person paid you back", "${Money.formatInr(paise, false)} settled.", route = "splits")
        return person
    }

    /** A UPI payment link for [person] to pay you, or null without your UPI ID. */
    fun requestLink(person: String, paise: Long, note: String?): String? {
        val vpa = myUpiId.takeIf { it.contains('@') } ?: return null
        return Uri.Builder().scheme("upi").authority("pay")
            .appendQueryParameter("pa", vpa)
            .appendQueryParameter("am", "%.2f".format(paise / 100.0))
            .appendQueryParameter("cu", "INR")
            .appendQueryParameter("tn", (note ?: "Split").take(40))
            .build().toString()
    }

    fun requestText(person: String, paise: Long, note: String?): String {
        val link = requestLink(person, paise, note)
        return "Hi $person, your share" + (note?.let { " for $it" } ?: "") + " is ${Money.formatInr(paise, false)}." +
            (link?.let { "\nPay by UPI: $it" } ?: myUpiId.takeIf { it.isNotBlank() }?.let { "\nUPI: $it" }.orEmpty())
    }

    companion object {
        fun balancesOf(list: List<SplitEntity>): List<Balance> =
            list.filter { !it.settled }.groupBy { it.person.lowercase() }
                .map { (_, l) -> Balance(l.first().person, l.sumOf { it.amountPaise }, l.size) }
                .filter { it.paise != 0L }.sortedByDescending { kotlin.math.abs(it.paise) }

        /** "Ravi" matches "RAVI KUMAR S" or "ravikumar@okaxis"; needs 3+ letters. */
        fun nameMatches(person: String, from: String): Boolean {
            val p = person.lowercase().filter(Char::isLetter)
            if (p.length < 3) return false
            val f = from.lowercase()
            return f.split(Regex("[^a-z]+")).any { it == p || (p.length >= 4 && it.startsWith(p)) } || f.substringBefore('@').filter(Char::isLetter).startsWith(p)
        }
    }
}
