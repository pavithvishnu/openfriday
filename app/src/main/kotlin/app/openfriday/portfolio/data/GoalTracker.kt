package app.openfriday.portfolio.data

import android.content.Context
import app.openfriday.core.db.GoalEntity
import app.openfriday.core.db.PortfolioDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.finance.GoalMath
import app.openfriday.parsing.Money
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Goal progress from linked holdings, with a notification at 25, 50, 75 and 100 percent. */
@Singleton
class GoalTracker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: PortfolioDao,
    private val repo: PortfolioRepository,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
) {
    data class Progress(val goal: GoalEntity, val havePaise: Long, val pace: GoalMath.Pace)

    private val prefs get() = context.getSharedPreferences("goals", Context.MODE_PRIVATE)

    suspend fun progress(): List<Progress> {
        val state = repo.state()
        val today = LocalDate.now()
        return dao.allGoals().map { g ->
            val have = state.holdings.filter { it.holding.goalId == g.id }.sumOf { it.value.valuePaise }
            Progress(g, have, pace(g, have, today))
        }
    }

    suspend fun checkMilestones() {
        val hide = settings.current().hideAmounts
        for (p in progress()) {
            val m = GoalMath.milestone(p.pace.fraction)
            val key = "m_${p.goal.id}"
            val last = prefs.getInt(key, -1)
            if (last == -1) { prefs.edit().putInt(key, m).apply(); continue } // first look: no alert for old progress
            if (m <= last) continue
            prefs.edit().putInt(key, m).apply()
            val amt = if (hide) "" else " (${Money.formatInr(p.havePaise, false)} of ${Money.formatInr(p.goal.targetPaise, false)})"
            notifier.post(
                Notifier.Channel.BUDGETS, (7_500_000 + p.goal.id).toInt(),
                if (m == 100) "Goal reached: ${p.goal.name}" else "${p.goal.name} is $m% there",
                (if (m == 100) "Well done." else "Keep going.") + amt, route = "goals",
            )
        }
    }

    /** Goals that have slipped enough to mention; the threshold is in [GoalMath.fallingBehind]. */
    suspend fun fallingBehind(): List<Progress> {
        val today = LocalDate.now()
        return progress().filter { p ->
            GoalMath.fallingBehind(p.pace, p.goal.targetPaise, Instant.ofEpochMilli(p.goal.createdAt).atZone(ZoneId.systemDefault()).toLocalDate(), today)
        }
    }

    companion object {
        fun pace(g: GoalEntity, have: Long, today: LocalDate): GoalMath.Pace {
            val start = Instant.ofEpochMilli(g.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
            return GoalMath.pace(have, g.targetPaise, start, g.targetDate?.let(LocalDate::parse), today)
        }

        fun describe(p: Progress, hide: Boolean): String {
            fun rs(x: Long) = if (hide) "₹•••" else Money.formatInr(x, false)
            val pct = (p.pace.fraction * 100).toInt()
            val base = "${p.goal.name} is $pct% there"
            if (pct >= 100) return "${p.goal.name} is reached"
            val ahead = p.pace.aheadPaise ?: return "$base."
            val sip = p.pace.monthlyWithReturnPaise
            return base + (if (ahead >= 0) ", on track" else ", ${rs(-ahead)} behind") + (sip?.let { "; about ${rs(it)} a month gets you there" } ?: "") + "."
        }
    }
}
