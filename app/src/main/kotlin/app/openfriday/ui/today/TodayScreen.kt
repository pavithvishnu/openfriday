package app.openfriday.ui.today

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.brief.MorningBriefBuilder
import app.openfriday.core.TimeRange
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.core.settings.TodayWidget
import app.openfriday.home.Capabilities
import app.openfriday.home.data.HomeRepository
import app.openfriday.ui.LocalOpenAssistant
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.TransactionItem
import app.openfriday.ui.common.dayFormat
import app.openfriday.ui.common.format
import app.openfriday.ui.common.money
import app.openfriday.ui.switchTab
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    transactions: TransactionDao,
    budgets: BudgetDao,
    bills: RecurringBillDao,
    private val settings: SettingsRepository,
    briefBuilder: MorningBriefBuilder,
    portfolio: app.openfriday.portfolio.data.PortfolioRepository,
    health: app.openfriday.core.db.HealthDao,
    private val home: HomeRepository,
) : ViewModel() {
    private val month = TimeRange.month()
    private val today = TimeRange.day()
    private fun <T> kotlinx.coroutines.flow.Flow<T>.st(init: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), init)

    val appSettings = settings.settings.st(null)
    val monthSpent = transactions.observeSpent(month.first, month.last).st(0L)
    val todaySpent = transactions.observeSpent(today.first, today.last).st(0L)
    val budget = budgets.observeAll().map { b -> b.firstOrNull { it.categoryId == null }?.limitPaise }.st(null)
    val recent = transactions.observeRecent(5).st(emptyList())
    val billsDue = bills.observeActive().map { list ->
        val limit = System.currentTimeMillis() + 7 * 86_400_000L
        list.filter { it.nextDue <= limit }
    }.st(emptyList())
    val netWorth = portfolio.observeState().map { it.takeIf { s -> s.holdings.isNotEmpty() || s.liabilities.isNotEmpty() } }.st(null)
    val health = health.observeDailySince(LocalDate.now().toString()).map { it.lastOrNull() }.st(null)
    val brief = combine(settings.settings, monthSpent) { s, _ -> s }.mapLatest { briefBuilder.build(it) }.st(null)
    val devices = home.devices.map { all -> all.filter { it.favourite }.take(8) }.st(emptyList())
    val scenes = home.scenes.map { all -> all.sortedByDescending { it.favourite }.take(4) }.st(emptyList())
    val homeConnected = home.hasToken()
    val homeMessage = MutableStateFlow<String?>(null)

    fun isOn(d: DeviceEntity) = Capabilities.isOn(home.status(d))
    fun summary(d: DeviceEntity) = Capabilities.summary(home.kind(d), home.status(d))

    fun toggle(d: DeviceEntity) = viewModelScope.launch {
        val on = isOn(d) ?: return@launch
        runCatching { home.command(d.id, if (on) Capabilities.off() else Capabilities.on()); home.refreshStatus(listOf(d.id)) }
            .onFailure { homeMessage.value = "Couldn't reach SmartThings. Check the token on the Home tab." }
    }

    fun runScene(id: String, name: String) = viewModelScope.launch {
        homeMessage.value = runCatching { home.runScene(id); "Ran $name" }.getOrElse { "Couldn't reach SmartThings" }
    }

    fun refreshHome() = viewModelScope.launch { runCatching { home.refreshStatus(devices.value.map { it.id }) } }

    fun setWidgets(list: List<TodayWidget>) = viewModelScope.launch { settings.setTodayWidgets(list) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(nav: NavController, vm: TodayViewModel = hiltViewModel()) {
    val s by vm.appSettings.collectAsState()
    var customise by rememberSaveable { mutableStateOf(false) }
    val name = s?.userName.orEmpty()
    val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    val widgets = s?.todayWidgets ?: TodayWidget.entries

    androidx.compose.runtime.LaunchedEffect(Unit) { if (vm.homeConnected) vm.refreshHome() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(top = 8.dp)) {
                Text(LocalDate.now().format(dayFormat).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(if (name.isBlank()) greeting else "$greeting, $name", style = MaterialTheme.typography.headlineMedium)
            }
            IconButton(onClick = { customise = true }) { Icon(Icons.Outlined.Tune, "Customise this page") }
            IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Outlined.Settings, "Settings") }
        }
        if (widgets.isEmpty()) EmptyState("All cards are hidden. Tap the sliders icon to add some back.")
        widgets.forEach { w ->
            when (w) {
                TodayWidget.QUICK_ACTIONS -> QuickActions(nav, vm)
                TodayWidget.BRIEF -> BriefWidget(vm)
                TodayWidget.SPENDING -> SpendingWidget(nav, vm)
                TodayWidget.BILLS -> BillsWidget(nav, vm)
                TodayWidget.HOME -> HomeWidget(nav, vm)
                TodayWidget.NET_WORTH -> NetWorthWidget(nav, vm)
                TodayWidget.HEALTH -> HealthWidget(nav, vm)
                TodayWidget.RECENT -> RecentWidget(nav, vm)
            }
        }
    }

    if (customise) {
        ModalBottomSheet(onDismissRequest = { customise = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            CustomiseSheet(widgets, vm::setWidgets) { customise = false }
        }
    }
}

// ---------- widgets ----------

@Composable
private fun Widget(
    title: String,
    icon: ImageVector,
    onClick: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize().let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                action?.invoke()
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun QuickActions(nav: NavController, vm: TodayViewModel) {
    val openAssistant = LocalOpenAssistant.current
    val scenes by vm.scenes.collectAsState()
    val message by vm.homeMessage.collectAsState()
    Column {
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Action("Add expense", Icons.Outlined.Add) { nav.navigate("add") } }
            item { Action("Ask Friday", Icons.Filled.AutoAwesome) { openAssistant(true) } }
            item { Action("Bills", Icons.Outlined.Receipt) { nav.navigate("bills") } }
            scenes.firstOrNull { it.favourite }?.let { sc -> item { Action(sc.name, Icons.Outlined.PlayArrow) { vm.runScene(sc.id, sc.name) } } }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp)) }
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        leadingIcon = { Icon(icon, null, Modifier.size(AssistChipDefaults.IconSize)) },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.height(44.dp),
    )
}

@Composable
private fun BriefWidget(vm: TodayViewModel) {
    val brief by vm.brief.collectAsState()
    val b = brief ?: return
    if (b.lines.isEmpty()) return
    Widget("Morning brief", Icons.Outlined.Lightbulb) {
        b.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
    }
}

@Composable
private fun SpendingWidget(nav: NavController, vm: TodayViewModel) {
    val monthSpent by vm.monthSpent.collectAsState()
    val todaySpent by vm.todaySpent.collectAsState()
    val budget by vm.budget.collectAsState()
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clickable { nav.switchTab("money") },
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
    ) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(scheme.primaryContainer, scheme.tertiaryContainer))).padding(20.dp),
        ) {
            Text("Spent this month", style = MaterialTheme.typography.labelLarge, color = scheme.onPrimaryContainer)
            Text(money(monthSpent), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = scheme.onPrimaryContainer)
            Text("Today ${money(todaySpent)}", style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer)
            budget?.let { limit ->
                val left = limit - monthSpent
                val days = LocalDate.now().lengthOfMonth() - LocalDate.now().dayOfMonth + 1
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { (monthSpent.toFloat() / limit).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                    color = if (left < 0) scheme.error else scheme.primary,
                    trackColor = scheme.surface.copy(alpha = 0.5f),
                    strokeCap = StrokeCap.Round,
                    drawStopIndicator = {},
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (left >= 0) "${money(left)} left · about ${money(left / days)} a day" else "${money(-left)} over budget",
                    style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer,
                )
            } ?: TextButton(onClick = { nav.navigate("budgets") }) { Text("Set a monthly budget") }
        }
    }
}

@Composable
private fun BillsWidget(nav: NavController, vm: TodayViewModel) {
    val bills by vm.billsDue.collectAsState()
    if (bills.isEmpty()) return
    Widget("Bills this week", Icons.Outlined.Receipt, onClick = { nav.navigate("bills") }) {
        bills.forEach { b ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(b.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                b.amountPaise?.let { Text(money(it), fontWeight = FontWeight.Medium) }
                Spacer(Modifier.width(10.dp))
                Text(b.nextDue.format(dayFormat), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeWidget(nav: NavController, vm: TodayViewModel) {
    val devices by vm.devices.collectAsState()
    val scenes by vm.scenes.collectAsState()
    Widget("Home", Icons.Outlined.Home, action = { TextButton(onClick = { nav.switchTab("home") }) { Text("All") } }) {
        when {
            !vm.homeConnected -> Text("Connect SmartThings on the Home tab to control your devices here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            devices.isEmpty() && scenes.isEmpty() -> Text("Star devices on the Home tab to pin them here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                devices.forEach { d ->
                    val on = vm.isOn(d)
                    FilterChip(
                        selected = on == true,
                        onClick = { vm.toggle(d) },
                        enabled = on != null,
                        label = {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(vm.summary(d), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                    )
                }
                scenes.forEach { sc ->
                    AssistChip(onClick = { vm.runScene(sc.id, sc.name) }, label = { Text(sc.name) },
                        leadingIcon = { Icon(Icons.Outlined.PlayArrow, null, Modifier.size(AssistChipDefaults.IconSize)) }, shape = RoundedCornerShape(16.dp))
                }
            }
        }
    }
}

@Composable
private fun NetWorthWidget(nav: NavController, vm: TodayViewModel) {
    val netWorth by vm.netWorth.collectAsState()
    val s = netWorth ?: return
    Widget("Net worth", Icons.Outlined.ArrowUpward, onClick = { nav.switchTab("invest") }) {
        Text(money(s.netWorthPaise), style = MaterialTheme.typography.headlineMedium)
        if (s.dayChangePaise != 0L) Text(
            (if (s.dayChangePaise > 0) "▲ " else "▼ ") + money(kotlin.math.abs(s.dayChangePaise)) + " today",
            color = if (s.dayChangePaise > 0) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun HealthWidget(nav: NavController, vm: TodayViewModel) {
    val health by vm.health.collectAsState()
    Widget("Health", Icons.Outlined.FavoriteBorder, onClick = { nav.switchTab("health") }) {
        val h = health
        if (h == null) {
            Text("Connect Health Connect on the Health tab to see sleep, steps and heart rate here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else Row(Modifier.fillMaxWidth()) {
            Stat(Icons.Outlined.DirectionsWalk, "Steps", "%,d".format(h.steps ?: 0), Modifier.weight(1f))
            Stat(Icons.Outlined.Bedtime, "Sleep", h.sleepMin?.let { app.openfriday.health.formatMinutes(it) } ?: "–", Modifier.weight(1f))
            Stat(Icons.Outlined.FavoriteBorder, "Resting HR", h.restingHr?.let { "$it" } ?: "–", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(icon: ImageVector, label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun RecentWidget(nav: NavController, vm: TodayViewModel) {
    val recent by vm.recent.collectAsState()
    Widget("Latest transactions", Icons.Outlined.Receipt, action = { TextButton(onClick = { nav.switchTab("money") }) { Text("All") } }) {
        if (recent.isEmpty()) EmptyState("Transactions from your bank SMS and UPI apps will appear here.")
        Column(Modifier.padding(horizontal = 0.dp)) {
            recent.forEachIndexed { i, t ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                TransactionItem(t) { nav.navigate("transaction/${t.id}") }
            }
        }
    }
}

// ---------- customise ----------

@Composable
private fun CustomiseSheet(current: List<TodayWidget>, onChange: (List<TodayWidget>) -> Unit, onDone: () -> Unit) {
    var order by remember { mutableStateOf(current + TodayWidget.entries.filter { it !in current }) }
    var shown by remember { mutableStateOf(current.toSet()) }
    fun save() = onChange(order.filter { it in shown })
    Column(Modifier.padding(bottom = 24.dp)) {
        Text("Customise Today", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        Text("Choose cards and their order.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        order.forEachIndexed { i, w ->
            ListItem(
                headlineContent = { Text(w.label) },
                supportingContent = { Text(w.description) },
                leadingContent = {
                    Row {
                        IconButton(onClick = {
                            order = order.toMutableList().also { l -> l.add(i - 1, l.removeAt(i)) }; save()
                        }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, "Move up") }
                        IconButton(onClick = {
                            order = order.toMutableList().also { l -> l.add(i + 1, l.removeAt(i)) }; save()
                        }, enabled = i < order.size - 1) { Icon(Icons.Outlined.ArrowDownward, "Move down") }
                    }
                },
                trailingContent = { Switch(w in shown, { on -> shown = if (on) shown + w else shown - w; save() }) },
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { order = TodayWidget.entries.toList(); shown = order.toSet(); save() }) { Text("Reset") }
            TextButton(onClick = onDone) { Text("Done") }
        }
    }
}
