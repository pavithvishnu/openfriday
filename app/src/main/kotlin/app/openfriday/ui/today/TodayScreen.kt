package app.openfriday.ui.today

import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Mood

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.clickable
import app.openfriday.ui.common.isDark
import app.openfriday.ui.common.lift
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
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxHeight
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileRow
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.TileBar
import app.openfriday.ui.common.Ring
import app.openfriday.ui.common.CategoryRail
import app.openfriday.ui.common.GlassChip as AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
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
    healthGoals: app.openfriday.health.data.HealthPrefs,
    private val healthRepo: app.openfriday.health.data.HealthRepository,
    private val prices: app.openfriday.portfolio.prices.PriceRefresher,
    life: app.openfriday.core.db.LifeDao,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {
    /** Follows the date, so a screen left open overnight doesn't keep yesterday's totals. */
    private val day = kotlinx.coroutines.flow.flow {
        while (true) {
            val now = java.time.ZonedDateTime.now(TimeRange.zone)
            emit(now.toLocalDate())
            kotlinx.coroutines.delay(java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(TimeRange.zone)).toMillis().coerceIn(1_000, 15 * 60_000) + 500)
        }
    }.distinctUntilChanged()
    private fun <T> kotlinx.coroutines.flow.Flow<T>.st(init: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), init)

    val appSettings = settings.settings.st(null)
    val monthSpent = day.flatMapLatest { d -> TimeRange.month(java.time.YearMonth.from(d)).let { transactions.observeSpent(it.first, it.last) } }.st(0L)
    val todaySpent = day.flatMapLatest { d -> TimeRange.day(d).let { transactions.observeSpent(it.first, it.last) } }.st(0L)
    val budget = budgets.observeAll().map { b -> b.firstOrNull { it.categoryId == null }?.limitPaise }.st(null)
    val recent = transactions.observeRecent(5).st(emptyList())
    val billsDue = bills.observeActive().map { list ->
        val limit = System.currentTimeMillis() + 7 * 86_400_000L
        // Overdue ones stay until they're paid (card dues for two weeks: their payment isn't always recognised).
        list.filter { it.nextDue <= limit && (it.kind != "CARD_DUE" || it.nextDue >= System.currentTimeMillis() - 14 * 86_400_000L) }
    }.st(emptyList())
    /** Open reminders in the next 7 days and renewals due within 45 days. */
    val upcoming = combine(life.observeOpenReminders(), life.observeRenewals()) { rem, ren ->
        val now = System.currentTimeMillis()
        val r1 = rem.filter { it.at <= now + 7 * 86_400_000L }.map { Upcoming(it.text, it.at, false, "my_reminders") }
        val today = LocalDate.now()
        val r2 = ren.filter { !it.done }.mapNotNull { r ->
            val d = runCatching { LocalDate.parse(r.dueDate) }.getOrNull() ?: return@mapNotNull null
            if (d.isAfter(today.plusDays(45))) null
            else Upcoming(r.title, d.atStartOfDay(TimeRange.zone).toInstant().toEpochMilli(), true, "renewals")
        }
        (r1 + r2).sortedBy { it.at }.take(5)
    }.st(emptyList())

    fun toggleHide() = viewModelScope.launch { settings.setHideAmounts(!(appSettings.value?.hideAmounts ?: false)) }

    init {
        // Add the new "Coming up" card once for people who had customised their cards before it existed.
        viewModelScope.launch {
            val prefs = appContext.getSharedPreferences("today_cards", android.content.Context.MODE_PRIVATE)
            if (prefs.getBoolean("upcoming_added", false)) return@launch
            val cur = settings.current().todayWidgets
            if (TodayWidget.UPCOMING !in cur) {
                val i = cur.indexOf(TodayWidget.BILLS).let { if (it < 0) cur.size else it + 1 }
                settings.setTodayWidgets(cur.toMutableList().apply { add(i, TodayWidget.UPCOMING) })
            }
            prefs.edit().putBoolean("upcoming_added", true).apply()
        }
    }
    val netWorth = portfolio.observeState().map { it.takeIf { s -> s.holdings.isNotEmpty() || s.liabilities.isNotEmpty() || s.cashPaise > 0 } }.st(null)
    val stepGoal = healthGoals.goals.map { it.steps }.st(8000L)
    val health = day.flatMapLatest { health.observeDailySince(it.toString()) }.map { it.lastOrNull() }.st(null)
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
    val refreshing = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun refreshAll() = viewModelScope.launch {
        refreshing.value = true
        if (homeConnected) runCatching { home.refreshStatus(devices.value.map { it.id }) }
        runCatching { healthRepo.sync() }
        runCatching { prices.refresh() }
        refreshing.value = false
    }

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

    val refreshing by vm.refreshing.collectAsState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = refreshing, onRefresh = vm::refreshAll, modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp + app.openfriday.ui.common.LocalBarInset.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Samsung Health-style header: the greeting as the page title with plain icons on the right, the date under it.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (name.isBlank()) greeting else "$greeting, ${name.split(" ").joinToString(" ") { it.replaceFirstChar(Char::uppercase) }}",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(LocalDate.now().format(dayFormat), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val hidden = s?.hideAmounts == true
                HeaderButton(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (hidden) "Show amounts" else "Hide amounts", vm::toggleHide)
                // Customise and Settings live in a ⋮ menu, like Samsung Health's header.
                Box {
                    var more by remember { mutableStateOf(false) }
                    HeaderButton(androidx.compose.material.icons.Icons.Filled.MoreVert, "More") { more = true }
                    androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }, shape = RoundedCornerShape(18.dp)) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Customise this page") }, leadingIcon = { Icon(Icons.Outlined.Tune, null) }, onClick = { more = false; customise = true })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) }, onClick = { more = false; nav.navigate("settings") })
                    }
                }
            }
            app.openfriday.ui.common.ShortcutRail(
                listOf(
                    app.openfriday.ui.common.Shortcut("Today", Icons.Outlined.Dashboard, TileColors.Blue, selected = true) {},
                    app.openfriday.ui.common.Shortcut("Expense", Icons.Outlined.Add, TileColors.Blue) { nav.navigate("add") },
                    app.openfriday.ui.common.Shortcut("Reminder", Icons.Outlined.Alarm, TileColors.Green) { nav.navigate("add_reminder") },
                    app.openfriday.ui.common.Shortcut("Scan bill", Icons.Outlined.CameraAlt, TileColors.Sky) { nav.navigate("scan_receipt") },
                    app.openfriday.ui.common.Shortcut("Bills", Icons.Outlined.Receipt, TileColors.Orange) { nav.navigate("bills") },
                    app.openfriday.ui.common.Shortcut("Docs", Icons.Outlined.Description, TileColors.Indigo) { nav.navigate("documents") },
                    app.openfriday.ui.common.Shortcut("Places", Icons.Outlined.Place, TileColors.Teal) { nav.navigate("places") },
                    app.openfriday.ui.common.Shortcut("Inbox", Icons.Outlined.Inbox, TileColors.Blue) { nav.navigate("inbox") },
                    app.openfriday.ui.common.Shortcut("Journal", Icons.Outlined.AutoStories, TileColors.Pink) { nav.navigate("journal") },
                    app.openfriday.ui.common.Shortcut("Reminders", Icons.Outlined.EventNote, TileColors.Purple) { nav.navigate("my_reminders") },
                    app.openfriday.ui.common.Shortcut("Renewals", Icons.Outlined.Shield, TileColors.Gold) { nav.navigate("renewals") },
                    app.openfriday.ui.common.Shortcut("Workouts", Icons.Outlined.FitnessCenter, TileColors.Orange) { nav.navigate("fitness") },
                    app.openfriday.ui.common.Shortcut("Lab reports", Icons.Outlined.Science, TileColors.Red) { nav.navigate("lab_reports") },
                    app.openfriday.ui.common.Shortcut("Camera vision", Icons.Outlined.CenterFocusWeak, TileColors.Teal) { nav.navigate("vision") },
                    app.openfriday.ui.common.Shortcut("Splits", Icons.Outlined.Group, TileColors.Sky) { nav.navigate("splits") },
                    app.openfriday.ui.common.Shortcut("Habits", Icons.Outlined.LocalFireDepartment, TileColors.Orange) { nav.navigate("habits") },
                    app.openfriday.ui.common.Shortcut("Week", Icons.Outlined.Insights, TileColors.Indigo) { nav.navigate("life_review") },
                    app.openfriday.ui.common.Shortcut("Shopping", Icons.Outlined.ShoppingCart, TileColors.Green) { nav.navigate("shopping") },
                    app.openfriday.ui.common.Shortcut("Warranties", Icons.Outlined.VerifiedUser, TileColors.Indigo) { nav.navigate("warranties") },
                    app.openfriday.ui.common.Shortcut("Vehicles", Icons.Outlined.DirectionsCar, TileColors.Teal) { nav.navigate("vehicles") },
                    app.openfriday.ui.common.Shortcut("Electricity", Icons.Outlined.Bolt, TileColors.Gold) { nav.navigate("electricity") },
                    app.openfriday.ui.common.Shortcut("Mood", Icons.Outlined.Mood, TileColors.Purple) { nav.navigate("mood") },
                ),
            )
            val bills by vm.billsDue.collectAsState()
            val netWorth by vm.netWorth.collectAsState()
            val visible = widgets.filter { w ->
                when (w) { TodayWidget.BILLS -> bills.isNotEmpty(); TodayWidget.NET_WORTH -> netWorth != null; else -> true }
            }
            if (visible.isEmpty()) EmptyState("All cards are hidden. Open ⋮ at the top, then Customise this page.")
            val half = setOf(TodayWidget.BILLS, TodayWidget.UPCOMING, TodayWidget.NET_WORTH)
            val rows = buildList {
                var i = 0
                while (i < visible.size) {
                    if (visible[i] in half && i + 1 < visible.size && visible[i + 1] in half) { add(listOf(visible[i], visible[i + 1])); i += 2 }
                    else { add(listOf(visible[i])); i++ }
                }
            }
            rows.forEach { row ->
                if (row.size == 2) TileRow { row.forEach { TodayCard(it, nav, vm, Modifier.weight(1f).fillMaxHeight()) } }
                else TodayCard(row[0], nav, vm, Modifier.fillMaxWidth())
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
private fun TodayCard(w: TodayWidget, nav: NavController, vm: TodayViewModel, modifier: Modifier) {
    when (w) {
        TodayWidget.QUICK_ACTIONS -> QuickActions(nav, vm)
        TodayWidget.BRIEF -> BriefWidget(vm)
        TodayWidget.SPENDING -> SpendingWidget(nav, vm)
        TodayWidget.BILLS -> BillsWidget(nav, vm, modifier)
        TodayWidget.UPCOMING -> UpcomingWidget(nav, vm, modifier)
        TodayWidget.HOME -> HomeWidget(nav, vm)
        TodayWidget.NET_WORTH -> NetWorthWidget(nav, vm, modifier)
        TodayWidget.HEALTH -> HealthWidget(nav, vm)
        TodayWidget.RECENT -> RecentWidget(nav, vm)
    }
}

@Composable
private fun QuickActions(nav: NavController, vm: TodayViewModel) {
    val openAssistant = LocalOpenAssistant.current
    val scenes by vm.scenes.collectAsState()
    val message by vm.homeMessage.collectAsState()
    Column {
        // Expense, reminder, scan and bills now live in the shortcuts row at the top; this card keeps your favourite scene.
        scenes.firstOrNull { it.favourite }?.let { sc ->
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Action(sc.name, Icons.Outlined.PlayArrow, TileColors.Gold) { vm.runScene(sc.id, sc.name) } }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Column(
        Modifier.width(72.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(color), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(26.dp), tint = Color.White)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BriefWidget(vm: TodayViewModel) {
    val brief by vm.brief.collectAsState()
    val b = brief ?: return
    if (b.lines.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val hour = LocalTime.now().hour
    // Header sits straight on the backdrop; the swipe cards are the only cards, so there is no card inside a card.
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (hour in 4..16) Icons.Outlined.WbSunny else Icons.Outlined.Bedtime, null, Modifier.size(20.dp), tint = TileColors.Gold)
            Spacer(Modifier.width(8.dp))
            Text(if (hour < 12) "Morning brief" else "Your day so far", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("${b.lines.size} things", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        // One swipeable card per item, with page dots, so the brief stays the same size however much it says.
        val pager = androidx.compose.foundation.pager.rememberPagerState { b.lines.size }
        var open by remember { mutableStateOf<String?>(null) }
        // One frosted glass card (like Samsung Health's top card); each item swipes inside it, with the page dots at its foot.
        val dark = scheme.isDark()
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(28.dp),
            color = if (dark) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.6f),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color(0x14111827)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(bottom = 12.dp)) {
                androidx.compose.foundation.pager.HorizontalPager(pager, modifier = Modifier.fillMaxWidth()) { i ->
                    val line = b.lines[i]
                    val (icon, tint) = briefIcon(line, scheme)
                    Column(Modifier.fillMaxWidth().height(104.dp).clickable { open = line }.padding(horizontal = 20.dp, vertical = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(CircleShape).background(tint.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                                Icon(icon, null, Modifier.size(16.dp), tint = tint.lift(0.35f))
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(briefTitle(line), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(briefBody(line), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (b.lines.size > 1) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        repeat(b.lines.size) { i ->
                            val on = pager.currentPage == i
                            Box(Modifier.padding(horizontal = 3.dp).height(6.dp).width(if (on) 16.dp else 6.dp).clip(CircleShape)
                                .background(if (on) scheme.onSurface else scheme.onSurface.copy(alpha = 0.3f)))
                        }
                    }
                }
            }
        }
        open?.let { line ->
            androidx.compose.material3.AlertDialog(onDismissRequest = { open = null }, title = { Text(briefTitle(line)) }, text = { Text(briefBody(line)) },
                confirmButton = { app.openfriday.ui.common.PillTextButton(onClick = { open = null }) { Text("Close") } })
        }
    }
}

/** "News: …" → "News"; lines without a label get one from their topic. */
private fun briefTitle(line: String): String {
    val l = line.lowercase()
    Regex("""^([A-Za-z ]{3,16}):\s""").find(line)?.let { return it.groupValues[1].trim() }
    return when {
        l.startsWith("weather") -> "Weather"
        l.startsWith("calendar") -> "Calendar"
        l.startsWith("yesterday") -> "Yesterday"
        l.startsWith("this month") || "budget" in l -> "Budget"
        l.startsWith("slept") || "sleep" in l -> "Sleep"
        l.startsWith("net worth") -> "Net worth"
        "due" in l || "bill" in l || "renewal" in l -> "Due soon"
        else -> "Good to know"
    }
}

private fun briefBody(line: String): String =
    Regex("""^(News|Balances|Today|Calendar):\s""").find(line)?.let { line.substring(it.range.last + 1).replaceFirstChar { c -> c.uppercase() } } ?: line

private fun briefIcon(line: String, scheme: androidx.compose.material3.ColorScheme): Pair<ImageVector, Color> {
    val l = line.lowercase()
    return when {
        l.startsWith("weather") -> Icons.Outlined.WbSunny to TileColors.Sky
        l.startsWith("news:") -> Icons.Outlined.Newspaper to TileColors.Red
        l.startsWith("balances") -> Icons.Outlined.AccountBalance to TileColors.Teal
        l.startsWith("calendar") || l.startsWith("today:") -> Icons.Outlined.Event to TileColors.Blue
        l.startsWith("yesterday") -> Icons.Outlined.AccountBalanceWallet to TileColors.Purple
        l.startsWith("this month") || "budget" in l -> Icons.Outlined.PieChart to TileColors.Gold
        l.startsWith("slept") || "sleep" in l -> Icons.Outlined.Bedtime to TileColors.Indigo
        l.startsWith("net worth") -> Icons.Outlined.TrendingUp to (if ("down" in l) TileColors.Red else TileColors.Green)
        "due" in l || "bill" in l || "renewal" in l -> Icons.Outlined.Receipt to TileColors.Orange
        "weather" in l || "°" in l || "rain" in l -> Icons.Outlined.WbSunny to TileColors.Sky
        else -> Icons.Outlined.Lightbulb to TileColors.Teal
    }
}

@Composable
private fun UpcomingWidget(nav: NavController, vm: TodayViewModel, modifier: Modifier) {
    val items by vm.upcoming.collectAsState()
    Tile(modifier, title = "Coming up", color = TileColors.Green, art = Icons.Outlined.EventNote, onClick = { nav.navigate("my_reminders") }) {
        if (items.isEmpty()) {
            Text("Nothing in the next week.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
        }
        items.take(4).forEach { u ->
            Row(Modifier.fillMaxWidth().clickable { nav.navigate(u.route) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (u.renewal) Icons.Outlined.Shield else Icons.Outlined.Alarm, null, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(upcomingWhen(u), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f))
                }
            }
        }
        Spacer(Modifier.weight(1f, fill = false))
        Surface(onClick = { nav.navigate("add_reminder") }, shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.2f), contentColor = Color.White,
            modifier = Modifier.padding(top = 8.dp)) {
            Text("+ Reminder", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

private fun upcomingWhen(u: Upcoming): String {
    val zone = TimeRange.zone
    val d = java.time.Instant.ofEpochMilli(u.at).atZone(zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(zone), d.toLocalDate())
    val time = if (u.renewal) "" else " " + d.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH))
    return when {
        days < 0 -> if (u.renewal) "expired" else "overdue"
        days == 0L -> "today$time"
        days == 1L -> "tomorrow$time"
        days < 7 -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.ENGLISH)) + time
        else -> "in $days days"
    }
}

data class Upcoming(val title: String, val at: Long, val renewal: Boolean, val route: String)

@Composable
private fun SpendingWidget(nav: NavController, vm: TodayViewModel) {
    val monthSpent by vm.monthSpent.collectAsState()
    val todaySpent by vm.todaySpent.collectAsState()
    val budget by vm.budget.collectAsState()
    Tile(Modifier.fillMaxWidth(), title = "Spent this month", color = TileColors.Blue, onClick = { nav.switchTab("money") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                TileValue(money(monthSpent), "Today ${money(todaySpent)}")
                val limit = budget
                if (limit != null) {
                    val left = limit - monthSpent
                    val days = LocalDate.now().lengthOfMonth() - LocalDate.now().dayOfMonth + 1
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (left >= 0) "${money(left)} left\nabout ${money(left / days)} a day" else "${money(-left)} over budget",
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    Surface(onClick = { nav.navigate("budgets") }, shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.2f), contentColor = Color.White) {
                        Text("Set a budget", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }
            budget?.let { limit ->
                val f = monthSpent.toFloat() / limit
                Ring(f, if (f > 1f) Color(0xFFFFB4A9) else Color.White, Modifier.size(104.dp)) {
                    Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun startOfToday() = TimeRange.day(LocalDate.now(TimeRange.zone)).first

@Composable
private fun BillsWidget(nav: NavController, vm: TodayViewModel, modifier: Modifier) {
    val bills by vm.billsDue.collectAsState()
    if (bills.isEmpty()) return
    Tile(modifier, title = if (bills.any { it.nextDue < startOfToday() }) "Bills to pay" else "Bills this week", color = TileColors.Orange, art = Icons.Outlined.Receipt, onClick = { nav.navigate("bills") }) {
        bills.take(3).forEach { b ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(app.openfriday.parsing.MerchantNormalizer.tidy(b.name), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(listOfNotNull(b.amountPaise?.let { money(it) }, if (b.nextDue < startOfToday()) "overdue" else b.nextDue.format(dayFormat)).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
            }
        }
        if (bills.size > 3) Text("+${bills.size - 3} more", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun HomeWidget(nav: NavController, vm: TodayViewModel) {
    val devices by vm.devices.collectAsState()
    val scenes by vm.scenes.collectAsState()
    // A teal colour tile like its neighbours; devices and scenes are translucent chips on it.
    Tile(Modifier.fillMaxWidth(), title = "Home", color = TileColors.Teal, art = Icons.Outlined.Home, onClick = { nav.switchTab("home") }) {
        when {
            !vm.homeConnected -> Text("Connect SmartThings on the Home tab to control your devices here.", style = MaterialTheme.typography.bodyMedium)
            devices.isEmpty() && scenes.isEmpty() -> Text("Star devices on the Home tab to pin them here.", style = MaterialTheme.typography.bodyMedium)
            else -> {
                // Compact pills (Samsung-style quick controls): one line each, wrapping two to a row.
                val cells: List<Any> = devices + scenes
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2,
                ) {
                    cells.take(6).forEach { HomeCell(it, vm, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun HomeCell(item: Any, vm: TodayViewModel, m: Modifier) {
    val device = item as? DeviceEntity
    val scene = item as? app.openfriday.core.db.SceneEntity
    val on = device?.let { vm.isOn(it) }
    Surface(
        onClick = { if (device != null) vm.toggle(device) else if (scene != null) vm.runScene(scene.id, scene.name) },
        enabled = device == null || on != null,
        modifier = m.height(52.dp), shape = RoundedCornerShape(26.dp),
        color = Color.White.copy(alpha = if (on == true) 0.34f else 0.16f), contentColor = Color.White,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on == true) 0.95f else 0.22f)), contentAlignment = Alignment.Center) {
                Icon(if (scene != null) Icons.Outlined.PlayArrow else Icons.Outlined.PowerSettingsNew, null, Modifier.size(17.dp),
                    tint = if (on == true) TileColors.Teal else Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(device?.name ?: scene?.name ?: "", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (device != null) vm.summary(device) else "Scene", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NetWorthWidget(nav: NavController, vm: TodayViewModel, modifier: Modifier) {
    val netWorth by vm.netWorth.collectAsState()
    val s = netWorth ?: return
    Tile(modifier, title = "Net worth", color = TileColors.Purple, art = Icons.Outlined.ShowChart, onClick = { nav.switchTab("invest") }) {
        Spacer(Modifier.height(18.dp))
        Text(money(s.netWorthPaise), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text("Bank ${money(s.cashPaise)} · Investments ${money(s.assetsPaise)}", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (s.dayChangePaise != 0L) Text(
            (if (s.dayChangePaise > 0) "▲ " else "▼ ") + money(kotlin.math.abs(s.dayChangePaise)) + " today",
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun HealthWidget(nav: NavController, vm: TodayViewModel) {
    val health by vm.health.collectAsState()
    val h = health
    if (h == null) {
        Tile(Modifier.fillMaxWidth(), title = "Health", color = TileColors.Pink, art = Icons.Outlined.FavoriteBorder, onClick = { nav.switchTab("health") }) {
            Text("Connect Health Connect on the Health tab to see sleep, steps and heart rate here.")
        }
        return
    }
    TileRow {
        Tile(Modifier.weight(1f).fillMaxHeight(), title = "Steps", color = TileColors.Green, art = Icons.Outlined.DirectionsWalk, onClick = { nav.navigate("health_detail/steps") }) {
            val steps = h.steps ?: 0
            val goal by vm.stepGoal.collectAsState()
            Text("%,d".format(steps), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("/ %,d".format(goal), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
            Spacer(Modifier.height(12.dp))
            TileBar(steps / goal.coerceAtLeast(1).toFloat(), Color.White)
            h.restingHr?.let {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(16.dp), tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("$it bpm resting", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Tile(Modifier.weight(1f).fillMaxHeight(), title = "Sleep", color = TileColors.Indigo, art = Icons.Outlined.Bedtime, onClick = { nav.navigate("health_detail/sleep") }) {
            Spacer(Modifier.height(18.dp))
            Text(h.sleepMin?.let { app.openfriday.health.formatMinutes(it) } ?: "–", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("last night", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RecentWidget(nav: NavController, vm: TodayViewModel) {
    val recent by vm.recent.collectAsState()
    Tile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Latest transactions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { nav.switchTab("money") }) { Text("All") }
        }
        if (recent.isEmpty()) EmptyState("Transactions from your bank SMS and UPI apps will appear here.")
        recent.forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            TransactionItem(t) { nav.navigate("transaction/${t.id}") }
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


@Composable
private fun HeaderButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val dark = with(app.openfriday.ui.common.TileColors) { MaterialTheme.colorScheme.onSurface.red > 0.5f }
    // Samsung Health-style: small plain icons, no circles behind them.
    Box(Modifier.padding(start = 4.dp).size(40.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.92f else 0.80f)) }
}
