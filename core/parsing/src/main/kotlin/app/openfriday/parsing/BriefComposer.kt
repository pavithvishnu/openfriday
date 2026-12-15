package app.openfriday.parsing

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Builds the template-based morning brief. The on-device AI version comes in phase 5. */
object BriefComposer {

    data class BillDue(val name: String, val amountPaise: Long?, val dueAt: Long)
    data class BudgetLine(val category: String, val spentPaise: Long, val limitPaise: Long)

    data class Input(
        val yesterdaySpentPaise: Long,
        val yesterdayTopCategory: String?,
        val monthSpentPaise: Long,
        val monthBudgetPaise: Long?,
        val budgetsOver80: List<BudgetLine>,
        val billsDueSoon: List<BillDue>,
        val hideAmounts: Boolean,
        val zone: ZoneId = ZoneId.of("Asia/Kolkata"),
    )

    data class Brief(val title: String, val lines: List<String>)

    fun compose(input: Input): Brief {
        fun amt(p: Long) = if (input.hideAmounts) "₹•••" else Money.formatInr(p, showPaise = false)
        val lines = mutableListOf<String>()
        lines += if (input.yesterdaySpentPaise == 0L) {
            "No spending recorded yesterday."
        } else {
            "Yesterday you spent ${amt(input.yesterdaySpentPaise)}" +
                (input.yesterdayTopCategory?.let { ", mostly on ${it.lowercase()}." } ?: ".")
        }
        val budget = input.monthBudgetPaise
        lines += if (budget != null && budget > 0) {
            val left = budget - input.monthSpentPaise
            if (left >= 0) "This month: ${amt(input.monthSpentPaise)} spent, ${amt(left)} of budget left."
            else "This month: ${amt(input.monthSpentPaise)} spent, ${amt(-left)} over budget."
        } else {
            "This month so far: ${amt(input.monthSpentPaise)} spent."
        }
        input.budgetsOver80.take(3).forEach {
            val pct = if (it.limitPaise > 0) it.spentPaise * 100 / it.limitPaise else 0
            lines += "${it.category} budget is at $pct%."
        }
        val fmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH).withZone(input.zone)
        input.billsDueSoon.take(3).forEach {
            val a = it.amountPaise?.let { p -> " (${amt(p)})" }.orEmpty()
            lines += "${it.name}$a due ${fmt.format(Instant.ofEpochMilli(it.dueAt))}."
        }
        return Brief("Good morning", lines)
    }
}
