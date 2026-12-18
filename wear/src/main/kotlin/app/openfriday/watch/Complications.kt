package app.openfriday.watch

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import app.openfriday.wearproto.WatchSummary
import app.openfriday.wearproto.compactRupees

private fun plain(t: String) = PlainComplicationText.Builder(t).build()

abstract class SummaryComplicationService : SuspendingComplicationDataSourceService() {
    abstract fun data(type: ComplicationType, s: WatchSummary): ComplicationData?

    protected fun tap(screen: String): PendingIntent = PendingIntent.getActivity(
        this, screen.hashCode(),
        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val s = SummaryStore.load(this) ?: return null
        return data(request.complicationType, s)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        data(type, WatchSummary(updatedAt = 0, spentTodayPaise = 45000, monthSpentPaise = 2_10_000_00, monthBudgetPaise = 3_00_000_00, netWorthPaise = 25_40_000_00, netWorthDayChangePaise = 12_500_00))
}

class BudgetComplicationService : SummaryComplicationService() {
    override fun data(type: ComplicationType, s: WatchSummary): ComplicationData? {
        val budget = s.monthBudgetPaise ?: return ShortTextComplicationData.Builder(plain(compactRupees(s.monthSpentPaise, s.hideAmounts)), plain("Spent this month"))
            .setTitle(plain("Month")).setTapAction(tap("home")).build()
        val left = budget - s.monthSpentPaise
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = left.coerceIn(0, budget).toFloat(), min = 0f, max = budget.toFloat(), contentDescription = plain("Budget left"),
            ).setText(plain(compactRupees(left, s.hideAmounts))).setTitle(plain("Left")).setTapAction(tap("home")).build()
            else -> ShortTextComplicationData.Builder(plain(compactRupees(left, s.hideAmounts)), plain("Budget left"))
                .setTitle(plain("Left")).setTapAction(tap("home")).build()
        }
    }
}

class NetWorthComplicationService : SummaryComplicationService() {
    override fun data(type: ComplicationType, s: WatchSummary): ComplicationData? {
        val change = s.netWorthDayChangePaise ?: return null
        val text = (if (change >= 0) "+" else "-") + compactRupees(kotlin.math.abs(change), s.hideAmounts).removePrefix("₹")
        return ShortTextComplicationData.Builder(plain(text), plain("Net worth change today")).setTitle(plain("NW")).setTapAction(tap("home")).build()
    }
}

class SpentComplicationService : SummaryComplicationService() {
    override fun data(type: ComplicationType, s: WatchSummary): ComplicationData =
        ShortTextComplicationData.Builder(plain(compactRupees(s.spentTodayPaise, s.hideAmounts)), plain("Spent today"))
            .setTitle(plain("Today")).setTapAction(tap("add")).build()
}

/** A one-tap "Ask Friday" on the watch face. */
class AskComplicationService : SuspendingComplicationDataSourceService() {
    private fun data(): ComplicationData = ShortTextComplicationData.Builder(plain("Ask"), plain("Ask Friday"))
        .setTitle(plain("Friday"))
        .setTapAction(PendingIntent.getActivity(this, 7001,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, "ask").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .build()
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData = data()
    override fun getPreviewData(type: ComplicationType): ComplicationData = data()
}
