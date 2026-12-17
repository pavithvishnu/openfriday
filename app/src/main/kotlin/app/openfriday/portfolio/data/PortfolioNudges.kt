package app.openfriday.portfolio.data

import android.content.Context
import app.openfriday.core.notify.Notifier
import app.openfriday.finance.Allocation
import app.openfriday.finance.AssetClass
import app.openfriday.portfolio.ui.InvestPrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Once a month: a nudge if the asset mix drifted more than 5 points. A week before an FD or RD matures: a reminder. */
@Singleton
class PortfolioNudges @Inject constructor(
    @ApplicationContext context: Context,
    private val repo: PortfolioRepository,
    private val prefs: InvestPrefs,
    private val notifier: Notifier,
) {
    private val store = context.getSharedPreferences("portfolio_nudges", Context.MODE_PRIVATE)

    suspend fun run(today: LocalDate = LocalDate.now()) {
        val s = repo.state()
        if (s.holdings.isEmpty()) return
        val month = YearMonth.from(today).toString()
        if (today.dayOfMonth >= 2 && store.getString("rebalance", null) != month) {
            val hints = Allocation.hints(Allocation.compute(s.byBucket, prefs.target.first()))
            if (hints.isNotEmpty()) {
                store.edit().putString("rebalance", month).apply()
                notifier.post(Notifier.Channel.BRIEF, 7_960_001, "Your mix has drifted", hints.first(), route = "portfolio_checks", bigText = hints.joinToString("\n"))
            }
        }
        s.holdings.filter { it.assetClass in setOf(AssetClass.FD, AssetClass.RD) && it.holding.maturityDate != null }.forEach { h ->
            val m = runCatching { LocalDate.parse(h.holding.maturityDate) }.getOrNull() ?: return@forEach
            val days = ChronoUnit.DAYS.between(today, m)
            val key = "fd_${h.holding.id}_$m"
            if (days in 0..7 && !store.getBoolean(key, false)) {
                store.edit().putBoolean(key, true).apply()
                notifier.post(Notifier.Channel.BILLS, 7_960_100 + (h.holding.id % 900).toInt(), "${h.holding.name} matures ${if (days == 0L) "today" else "in $days days"}",
                    "Decide whether to renew, move it, or let it pay out.", route = "portfolio_checks")
            }
        }
    }
}
