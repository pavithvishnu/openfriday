package app.openfriday.expenses.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.openfriday.core.TimeRange
import app.openfriday.parsing.Money
import app.openfriday.ui.MainActivity
import dagger.hilt.android.EntryPointAccessors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun openRoute(context: Context, route: String) =
    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** Bank balances from the latest SMS or email alerts, plus today's spending. */
class BalanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ep = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
        val hide = ep.settings().current().hideAmounts
        val accounts = ep.db().accounts().all().filter { it.balancePaise != null }.sortedByDescending { it.balanceAt ?: 0 }.take(3)
        val today = TimeRange.day()
        val spentToday = ep.db().transactions().spent(today.first, today.last)
        fun fmt(p: Long) = if (hide) "₹•••" else Money.formatInr(p, showPaise = false)
        val total = accounts.sumOf { it.balancePaise ?: 0 }
        provideContent {
            GlanceTheme {
                Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(14.dp)
                    .clickable(actionStartActivity(openRoute(context, "accounts")))) {
                    Text("Balance", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))
                    Text(if (accounts.isEmpty()) "No balance yet" else fmt(total),
                        style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = if (accounts.isEmpty()) 16.sp else 24.sp, fontWeight = FontWeight.Bold))
                    accounts.forEach { a ->
                        Row(GlanceModifier.fillMaxWidth()) {
                            Text((a.bank ?: a.name) + (a.last4?.let { " ··$it" } ?: ""), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                                modifier = GlanceModifier.defaultWeight())
                            Text(fmt(a.balancePaise ?: 0), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 12.sp))
                        }
                    }
                    Spacer(GlanceModifier.height(4.dp))
                    Text("Spent today ${fmt(spentToday)}", style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium))
                }
            }
        }
    }
}

/** The next few reminders, with a button to add one. */
class RemindersWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ep = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val list = ep.db().life().openReminders().filter { it.at >= now - 3_600_000 }.take(4)
        val today = LocalDate.now(zone)
        val time = DateTimeFormatter.ofPattern("h:mm a")
        val day = DateTimeFormatter.ofPattern("EEE d MMM")
        fun whenOf(ms: Long): String {
            val t = Instant.ofEpochMilli(ms).atZone(zone)
            return when (t.toLocalDate()) { today -> t.format(time); today.plusDays(1) -> "Tomorrow " + t.format(time); else -> t.format(day) }
        }
        val add = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "add_reminder").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        provideContent {
            GlanceTheme {
                Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(14.dp)
                    .clickable(actionStartActivity(openRoute(context, "my_reminders")))) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Reminders", style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold), modifier = GlanceModifier.defaultWeight())
                        Text("+ Add", style = TextStyle(color = GlanceTheme.colors.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            modifier = GlanceModifier.background(GlanceTheme.colors.primary).cornerRadius(14.dp).padding(horizontal = 10.dp, vertical = 4.dp)
                                .clickable(actionStartActivity(add)))
                    }
                    Spacer(GlanceModifier.height(6.dp))
                    if (list.isEmpty()) Text("Nothing coming up", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp))
                    list.forEach { r ->
                        Column(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(r.text, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp))
                            Text(whenOf(r.at), style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp))
                        }
                    }
                }
            }
        }
    }
}

class BalanceWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = BalanceWidget() }
class RemindersWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = RemindersWidget() }

/** Refreshes every Friday widget; call after money or reminders change. */
suspend fun updateAllWidgets(context: Context) {
    runCatching { TodayWidget().updateAll(context) }
    runCatching { BalanceWidget().updateAll(context) }
    runCatching { RemindersWidget().updateAll(context) }
}
