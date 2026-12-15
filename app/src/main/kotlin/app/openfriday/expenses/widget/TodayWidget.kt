package app.openfriday.expenses.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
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
import androidx.glance.unit.ColorProvider
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import app.openfriday.ui.MainActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun db(): AppDatabase
    fun settings(): SettingsRepository
}

/** Home screen widget: spent this month, budget left, spent today, and a quick add button. */
class TodayWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ep = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
        val hide = ep.settings().current().hideAmounts
        val month = TimeRange.month()
        val today = TimeRange.day()
        val spent = ep.db().transactions().spent(month.first, month.last)
        val spentToday = ep.db().transactions().spent(today.first, today.last)
        val budget = ep.db().budgets().overall()?.limitPaise
        fun fmt(p: Long) = if (hide) "₹•••" else Money.formatInr(p, showPaise = false)

        val open = Intent(context, MainActivity::class.java)
        val add = Intent(MainActivity.ACTION_ADD_EXPENSE).setClass(context, MainActivity::class.java)

        provideContent {
            GlanceTheme {
                Column(
                    modifier = GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground)
                        .cornerRadius(20.dp).padding(14.dp).clickable(actionStartActivity(open)),
                ) {
                    Text("This month", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))
                    Text(fmt(spent), style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold))
                    if (budget != null) {
                        val left = budget - spent
                        Text(
                            if (left >= 0) "${fmt(left)} budget left" else "${fmt(-left)} over budget",
                            style = TextStyle(color = if (left >= 0) GlanceTheme.colors.primary else ColorProvider(Color(0xFFD32F2F)), fontSize = 13.sp),
                        )
                    }
                    Spacer(GlanceModifier.height(6.dp))
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Today ${fmt(spentToday)}", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp),
                            modifier = GlanceModifier.defaultWeight())
                        Text(
                            "+ Add",
                            style = TextStyle(color = GlanceTheme.colors.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                            modifier = GlanceModifier.background(GlanceTheme.colors.primary).cornerRadius(14.dp)
                                .padding(horizontal = 12.dp, vertical = 6.dp).clickable(actionStartActivity(add)),
                        )
                    }
                }
            }
        }
    }
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}
