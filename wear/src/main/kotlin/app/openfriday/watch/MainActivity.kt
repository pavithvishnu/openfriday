package app.openfriday.watch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import app.openfriday.wearproto.QuickExpense
import app.openfriday.wearproto.WatchSummary
import app.openfriday.wearproto.compactRupees
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SummaryStore.load(this)
        val screen = intent?.getStringExtra(EXTRA_SCREEN)
        val start = when {
            screen == "add" -> "add"
            screen == "ask" -> "ask"
            screen == "devices" -> "devices"
            screen != null && (screen.startsWith("toggle:") || screen.startsWith("scene:")) -> "run"
            else -> "home"
        }
        setContent { FridayTheme { AppScaffold { WatchApp(start, screen) } } }
    }

    companion object { const val EXTRA_SCREEN = "screen" }
}

@Composable
private fun WatchApp(start: String, action: String?) {
    val nav = rememberSwipeDismissableNavController()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        SummaryStore.pull(context)
        PhoneLink.requestSync(context)
    }
    SwipeDismissableNavHost(navController = nav, startDestination = start) {
        composable("home") { HomeScreen(onAdd = { nav.navigate("add") }, onDevices = { nav.navigate("devices") }, onAsk = { nav.navigate("ask") }, onHabits = { nav.navigate("habits") }) }
        composable("habits") { HabitsScreen() }
        composable("devices") { DevicesScreen() }
        composable("ask") { AskScreen() }
        composable("run") { RunScreen(action.orEmpty()) }
        composable("add") { AmountScreen(onNext = { paise -> nav.navigate("category/$paise") }) }
        composable("category/{amount}") { entry ->
            val amount = entry.arguments?.getString("amount")?.toLongOrNull() ?: 0L
            CategoryScreen(amount, onDone = { nav.popBackStack("home", inclusive = false) || nav.popBackStack() })
        }
    }
}

@Composable
private fun HomeScreen(onAdd: () -> Unit, onDevices: () -> Unit, onAsk: () -> Unit, onHabits: () -> Unit) {
    val s by SummaryStore.summary.collectAsState()
    val state = rememberScalingLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val sum = s
            item { Header("Friday", sum?.let { "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.updatedAt)) }) }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
                    RoundAction("+", "Expense", Brand.Orange, onAdd)
                    RoundAction("", "Ask", Brand.Blue, onAsk, icon = R.drawable.ic_stat_friday)
                }
            }
            if (sum == null) {
                item { StatusPill("Open Openfriday on your phone to sync.") }
            } else {
                val h = sum.hideAmounts
                item {
                    CardRow {
                        GlossyCard("Today", compactRupees(sum.spentTodayPaise, h), Brand.Blue, Modifier.weight(1f))
                        sum.budgetLeftPaise?.let { GlossyCard("Budget left", compactRupees(it, h), Brand.Purple, Modifier.weight(1f)) }
                            ?: GlossyCard("This month", compactRupees(sum.monthSpentPaise, h), Brand.Purple, Modifier.weight(1f))
                    }
                }
                sum.nextBillName?.let { bill ->
                    item { GlossyCard("Next bill", bill.take(18) + (sum.nextBillPaise?.let { p -> " · " + compactRupees(p, h) } ?: ""), Brand.Teal, Modifier.fillMaxWidth()) }
                }
                sum.netWorthPaise?.let { nw ->
                    val c = sum.netWorthDayChangePaise ?: 0
                    item { GlossyCard("Net worth", compactRupees(nw, h), Brand.Indigo, Modifier.fillMaxWidth(), note = "${if (c >= 0) "+" else "-"}${compactRupees(kotlin.math.abs(c), h)} today") }
                }
                if (sum.steps != null || sum.sleepMinutes != null) item {
                    CardRow {
                        sum.steps?.let { GlossyCard("Steps", "%,d".format(it), Brand.Green, Modifier.weight(1f), note = "of %,d".format(sum.stepsGoal)) }
                        sum.sleepMinutes?.let { GlossyCard("Sleep", "${it / 60}h ${it % 60}m", Brand.Pink, Modifier.weight(1f)) }
                    }
                }
                sum.restingHr?.let { hr -> item { GlassChip("$hr bpm", secondary = "Resting heart rate", leading = "❤") } }
            }
            s?.habits?.takeIf { it.isNotEmpty() }?.let { hs ->
                val due = hs.filter { it.dueToday }
                item { GlassChip("Habits", secondary = "${due.count { it.doneToday }} of ${due.size} today · best streak ${hs.maxOf { it.streak }}", leading = "🔥", onClick = onHabits) }
            }
            if (!s?.devices.isNullOrEmpty() || !s?.scenes.isNullOrEmpty()) {
                item { GlassChip("Home", secondary = "Devices and scenes", leading = "🏠", onClick = onDevices) }
            }
            item { GlassChip("Refresh", leading = "↻", onClick = { scope.launch { PhoneLink.requestSync(context) } }) }
        }
    }
}

private fun summaryLines(s: WatchSummary): List<Pair<String, String>> = buildList {
    val h = s.hideAmounts
    add("Spent today" to compactRupees(s.spentTodayPaise, h))
    s.budgetLeftPaise?.let { add("Budget left this month" to compactRupees(it, h)) } ?: add("Spent this month" to compactRupees(s.monthSpentPaise, h))
    s.nextBillName?.let { add("Next bill" to (it.take(16) + (s.nextBillPaise?.let { p -> " " + compactRupees(p, h) } ?: ""))) }
    s.netWorthPaise?.let { nw ->
        val c = s.netWorthDayChangePaise ?: 0
        add("Net worth, ${if (c >= 0) "+" else "-"}${compactRupees(kotlin.math.abs(c), h)} today" to compactRupees(nw, h))
    }
    s.steps?.let { add("Steps of %,d".format(s.stepsGoal) to "%,d".format(it)) }
    s.sleepMinutes?.let { add("Sleep last night" to "${it / 60}h ${it % 60}m") }
    s.restingHr?.let { add("Resting heart rate" to "$it bpm") }
}

@Composable
private fun AmountScreen(onNext: (Long) -> Unit) {
    var digits by rememberSaveable { mutableStateOf("") }
    val state = rememberScalingLazyListState()
    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            item { Text("₹" + digits.ifEmpty { "0" }, style = MaterialTheme.typography.displaySmall, color = androidx.compose.ui.graphics.Color.White) }
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓")).forEach { row ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { k ->
                            KeyButton(k, accent = k == "✓") {
                                when (k) {
                                    "⌫" -> digits = digits.dropLast(1)
                                    "✓" -> digits.toLongOrNull()?.takeIf { it > 0 }?.let { onNext(it * 100) }
                                    else -> if (digits.length < 7) digits = (digits + k).trimStart('0')
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryScreen(amountPaise: Long, onDone: () -> Unit) {
    val s by SummaryStore.summary.collectAsState()
    val ack by SummaryStore.ack.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val state = rememberScalingLazyListState()

    LaunchedEffect(ack) { if (status != null && ack != null) { status = ack; SummaryStore.ack.value = null } }

    fun send(categoryId: Long?) = scope.launch {
        status = "Sending…"
        val ok = PhoneLink.addExpense(context, QuickExpense(amountPaise, categoryId, null, System.currentTimeMillis()))
        status = if (ok) "Sent to phone" else "Phone not reachable"
        if (ok) { kotlinx.coroutines.delay(1200); onDone() }
    }

    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Header(compactRupees(amountPaise) + " for") }
            status?.let { item { StatusPill(it) } }
            s?.categories.orEmpty().forEach { c ->
                item { GlassChip(c.name, onClick = { send(c.id) }) }
            }
            item { GlassChip("No category", onClick = { send(null) }) }
        }
    }
}

/** A frosted round key; [accent] makes it the glossy blue confirm key. */
@Composable
private fun KeyButton(k: String, accent: Boolean, onClick: () -> Unit) {
    val shape = androidx.compose.foundation.shape.CircleShape
    androidx.compose.foundation.layout.Box(
        Modifier.size(44.dp).clip(shape)
            .then(Modifier.background(if (accent) Brand.Blue else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f), shape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(k, style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.White) }
}
