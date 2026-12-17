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
        setContent { MaterialTheme { AppScaffold { WatchApp(start, screen) } } }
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
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text("Openfriday") } }
            item { Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(), label = { Text("Add expense") }) }
            item { FilledTonalButton(onClick = onAsk, modifier = Modifier.fillMaxWidth(), label = { Text("Ask") }, secondaryLabel = { Text("Speak a question") }) }
            s?.habits?.takeIf { it.isNotEmpty() }?.let { hs ->
                val due = hs.filter { it.dueToday }
                item { FilledTonalButton(onClick = onHabits, modifier = Modifier.fillMaxWidth(), label = { Text("Habits") },
                    secondaryLabel = { Text("${due.count { it.doneToday }} of ${due.size} today · 🔥 ${hs.maxOf { it.streak }}") }) }
            }
            if (!s?.devices.isNullOrEmpty() || !s?.scenes.isNullOrEmpty()) {
                item { FilledTonalButton(onClick = onDevices, modifier = Modifier.fillMaxWidth(), label = { Text("Home") }, secondaryLabel = { Text("Devices and scenes") }) }
            }
            val sum = s
            if (sum == null) {
                item { Text("Open Openfriday on your phone to sync.", textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp)) }
            } else {
                summaryLines(sum).forEach { (label, value) ->
                    item {
                        FilledTonalButton(onClick = {}, modifier = Modifier.fillMaxWidth(), label = { Text(value) }, secondaryLabel = { Text(label) })
                    }
                }
                item {
                    Text(
                        "Updated " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sum.updatedAt)),
                        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
            }
            item {
                TextButton(onClick = { scope.launch { PhoneLink.requestSync(context) } }, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
            }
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
            item { Text("₹" + digits.ifEmpty { "0" }, style = MaterialTheme.typography.displaySmall) }
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓")).forEach { row ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { k ->
                            TextButton(
                                onClick = {
                                    when (k) {
                                        "⌫" -> digits = digits.dropLast(1)
                                        "✓" -> digits.toLongOrNull()?.takeIf { it > 0 }?.let { onNext(it * 100) }
                                        else -> if (digits.length < 7) digits = (digits + k).trimStart('0')
                                    }
                                },
                                modifier = Modifier.size(48.dp),
                            ) { Text(k, style = MaterialTheme.typography.titleMedium) }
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
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text(compactRupees(amountPaise) + " for") } }
            status?.let { item { Text(it, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            s?.categories.orEmpty().forEach { c ->
                item { FilledTonalButton(onClick = { send(c.id) }, modifier = Modifier.fillMaxWidth(), label = { Text(c.name) }) }
            }
            item { TextButton(onClick = { send(null) }, modifier = Modifier.fillMaxWidth()) { Text("No category") } }
        }
    }
}
