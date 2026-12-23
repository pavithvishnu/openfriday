package app.openfriday.parsing

import kotlin.math.abs

/**
 * Finds money moved between the user's own accounts, including credit card bill
 * payments, which is neither spending nor income.
 *
 * Banks rarely say so in the message: one bank reports a debit to a person's name and the other a credit. So this
 * matches the two sides with each other, and recognises the user's own name as payee or payer when only one side is seen.
 */
object SelfTransfers {
    /** Both banks print the same reference, but a NEFT credit or a late email can come much later. */
    const val REF_WINDOW_MS = 3 * 24 * 60 * 60 * 1000L
    private const val NAMED_WINDOW_MS = 6 * 60 * 60 * 1000L
    private const val CARD_WINDOW_MS = 2 * 24 * 60 * 60 * 1000L
    private const val UNNAMED_WINDOW_MS = 30 * 60 * 1000L

    data class Leg(
        val id: Long,
        val amountPaise: Long,
        val direction: Direction,
        val occurredAt: Long,
        /** The user's own bank account this moved from or to; null when unknown, or when it is a card or wallet. */
        val bankAccountId: Long?,
        /** Payee or payer. */
        val name: String?,
        val refNo: String?,
        /** The user's own credit card, when the message was about one. */
        val cardId: Long? = null,
    )

    /** [ids] are transfers; [learnedNames] are names seen on both sides of a certain transfer, so they are the user's. */
    data class Found(val ids: Set<Long>, val learnedNames: Set<String>)

    fun find(legs: List<Leg>, ownNames: Collection<String>): Found {
        val ids = mutableSetOf<Long>()
        val learned = mutableSetOf<String>()

        val groups = legs.filter { it.bankAccountId != null }.groupBy { it.amountPaise }.values
            .map { g -> g.filter { it.direction == Direction.DEBIT } to g.filter { it.direction == Direction.CREDIT } }
            .filter { (debits, credits) -> debits.isNotEmpty() && credits.isNotEmpty() }

        // Same reference in two of the user's accounts: certain.
        for ((debits, credits) in groups) pair(debits, credits, ids) { d, c -> sameRef(d, c) && gap(d, c) <= REF_WINDOW_MS }
            .forEach { (d, c) ->
                val name = d.name
                if (name != null && c.name != null && learnable(name) && isOwnName(name, listOf(c.name))) learned += name
            }

        val own = ownNames + learned
        legs.filter { isOwnName(it.name, own) }.forEach { ids += it.id }

        // No shared reference: close in time, and neither side names somebody else.
        val named = ids.toSet()
        for ((debits, credits) in groups) {
            val matched = mutableSetOf<Long>()
            pair(debits, credits, matched) { d, c ->
                if (refsConflict(d, c) || !(d.name == null || isOwnName(d.name, own)) || !(c.name == null || isOwnName(c.name, own))) false
                else gap(d, c) <= if (d.id in named || c.id in named) NAMED_WINDOW_MS else UNNAMED_WINDOW_MS
            }
            ids += matched
        }

        // Credit card bills: the bank reports a debit to a biller and the card a payment received, up to days later.
        legs.filter { it.direction == Direction.DEBIT && isCardBill(it.name) }.forEach { ids += it.id }
        legs.groupBy { it.amountPaise }.values.forEach { g ->
            val matched = mutableSetOf<Long>()
            pair(g.filter { it.direction == Direction.DEBIT && it.bankAccountId != null }, g.filter { it.direction == Direction.CREDIT && it.cardId != null }, matched) { d, c ->
                when {
                    sameRef(d, c) -> gap(d, c) <= REF_WINDOW_MS
                    gap(d, c) > CARD_WINDOW_MS || !(c.name == null || isCardBill(c.name) || isOwnName(c.name, own)) -> false
                    else -> isCardBill(d.name) || isBiller(d.name) || (d.name == null && !refsConflict(d, c))
                }
            }
            ids += matched
        }
        return Found(ids, learned)
    }

    /** Pairs each debit with the closest credit in another account that [matches], using every leg once. */
    private fun pair(debits: List<Leg>, credits: List<Leg>, used: MutableSet<Long>, matches: (Leg, Leg) -> Boolean): List<Pair<Leg, Leg>> =
        debits.flatMap { d -> credits.filter { it.bankAccountId != d.bankAccountId && matches(d, it) }.map { d to it } }
            .sortedBy { (d, c) -> gap(d, c) }
            .filter { (d, c) -> (d.id !in used && c.id !in used).also { free -> if (free) { used += d.id; used += c.id } } }

    private fun gap(a: Leg, b: Leg) = abs(a.occurredAt - b.occurredAt)

    private fun sameRef(a: Leg, b: Leg): Boolean {
        val x = a.refNo?.takeIf { it.length >= 6 } ?: return false
        val y = b.refNo?.takeIf { it.length >= 6 } ?: return false
        return DuplicateMatcher.refsMatch(x, y)
    }

    /** UPI and IMPS give both banks the same 12 digit reference, so two different ones are two payments. */
    private fun refsConflict(a: Leg, b: Leg) = a.refNo?.length == 12 && b.refNo?.length == 12 && a.refNo != b.refNo

    private val cardBill = Regex("credit card|\\bcc (?:bill|payment)|card bill|^cred(?: club)?$", RegexOption.IGNORE_CASE)
    private val biller = Regex("^(?:billdesk|bill ?pay|bbps|(?:hdfc|icici|canara)(?: bank)?|google pay|gpay|amazon pay|phonepe)\\b", RegexOption.IGNORE_CASE)

    /** True when the payee is a credit card or a card bill service. */
    fun isCardBill(name: String?) = name != null && cardBill.containsMatchIn(name)

    /** Passes money on to many payees, so it only counts next to a card payment of the same amount. */
    private fun isBiller(name: String?) = name != null && biller.containsMatchIn(name)

    private val titles = setOf("mr", "mrs", "ms", "miss", "dr", "shri", "smt")
    private val notNames = setOf(
        "bank", "hdfc", "icici", "canara", "upi", "neft", "imps", "rtgs", "transfer", "fund", "funds", "account", "payment", "self",
    )

    private fun words(name: String) = name.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() && it !in titles }

    private fun learnable(name: String) = words(name).let { w -> w.count { it.length > 1 } >= 2 && w.none { it in notNames } }

    /** A single first name can be anybody's, so it only counts when the user gave it as a bank account name. */
    fun isFullName(name: String) = words(name).count { it.length > 1 } >= 2

    /**
     * True when [name] is one of [ownNames] as a bank would print it: any word order, joined up, cut short, or with
     * initials added or left out. Any extra full word makes it someone else (a relative or a shop).
     */
    fun isOwnName(name: String?, ownNames: Collection<String>): Boolean {
        val seen = words(name ?: return false)
        val joined = seen.joinToString("")
        if (joined.isEmpty()) return false
        return ownNames.any { own ->
            val mine = words(own)
            val mineJoined = mine.joinToString("")
            if (mineJoined.isEmpty()) return@any false
            if (joined == mineJoined) return@any true
            if (joined.length >= 10 && mineJoined.startsWith(joined)) return@any true
            val (seenFull, seenInitials) = seen.partition { it.length > 1 }
            val (mineFull, mineInitials) = mine.partition { it.length > 1 }
            seenFull.isNotEmpty() && seenFull.sorted() == mineFull.sorted() &&
                (seenInitials.isEmpty() || mineInitials.isEmpty() || seenInitials.sorted() == mineInitials.sorted())
        }
    }
}
