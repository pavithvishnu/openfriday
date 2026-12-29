package app.openfriday.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.openfriday.core.settings.AppSettings
import app.openfriday.expenses.ui.AccountsScreen
import app.openfriday.expenses.ui.BillsScreen
import app.openfriday.expenses.ui.BudgetsScreen
import app.openfriday.expenses.ui.CategoriesScreen
import app.openfriday.expenses.ui.MoneyScreen
import app.openfriday.expenses.ui.SearchScreen
import app.openfriday.expenses.ui.TransactionEditScreen
import app.openfriday.expenses.ui.UnparsedScreen
import app.openfriday.portfolio.ui.AddAssetScreen
import app.openfriday.portfolio.ui.AlertsScreen
import app.openfriday.portfolio.ui.GoalsScreen
import app.openfriday.portfolio.ui.HoldingScreen
import app.openfriday.portfolio.ui.ImportScreen
import app.openfriday.portfolio.ui.InvestScreen
import app.openfriday.portfolio.ui.LoansScreen
import app.openfriday.portfolio.ui.TaxScreen
import app.openfriday.health.ui.HealthScreen
import app.openfriday.health.ui.RemindersScreen
import app.openfriday.ui.onboarding.OnboardingScreen
import app.openfriday.ui.settings.BackupScreen
import app.openfriday.ui.settings.SettingsScreen
import app.openfriday.ui.today.TodayScreen
import app.openfriday.home.ui.HomeScreen
import app.openfriday.assistant.AssistantButton
import app.openfriday.assistant.AssistantSheet
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("today", "Today", Icons.Outlined.WbSunny),
    Tab("money", "Money", Icons.Outlined.AccountBalanceWallet),
    Tab("invest", "Invest", Icons.Outlined.ShowChart),
    Tab("home", "Home", Icons.Outlined.Home),
    Tab("health", "Health", Icons.Outlined.FavoriteBorder),
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(settings: AppSettings, pendingRoute: String?, onRouteHandled: () -> Unit) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route

    // null = closed, false = typing, true = start listening straight away
    var assistant by rememberSaveable { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(pendingRoute, settings.onboardingDone) {
        if (pendingRoute != null && settings.onboardingDone) {
            when {
                pendingRoute.startsWith("assistant") -> assistant = pendingRoute.contains("voice=1")
                pendingRoute in tabs.map { it.route } -> nav.switchTab(pendingRoute)
                else -> nav.open(pendingRoute)
            }
            onRouteHandled()
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(entry?.id) { current?.let { app.openfriday.ui.tools.UsageCounts.opened(context, it.substringBefore('?')) } }

    app.openfriday.ui.common.Backdrop()
    val onTab = tabs.any { it.route == current }
    // The tab bar slides away while scrolling down and comes back on scrolling up (the Friday button stays).
    var barShown by remember { mutableStateOf(true) }
    var barHeld by remember { mutableStateOf(false) }
    LaunchedEffect(current) { barShown = true }
    val barScroll = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -6f) barShown = false else if (available.y > 6f) barShown = true
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    Scaffold { padding ->
      Box(Modifier.fillMaxSize().nestedScroll(barScroll)) {
       androidx.compose.runtime.CompositionLocalProvider(
           LocalOpenAssistant provides { voice -> assistant = voice },
           app.openfriday.ui.common.LocalBarInset provides (if (onTab) 100.dp else 0.dp),
       ) {
        NavHost(
            navController = nav,
            startDestination = if (settings.onboardingDone) "today" else "onboarding",
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
        ) {
            composable("onboarding") {
                OnboardingScreen(
                    onDone = { route ->
                        nav.navigate("today") { popUpTo("onboarding") { inclusive = true } }
                        if (route == "assistant") assistant = false else if (route != null) nav.open(route)
                    },
                    onOpenBackup = { nav.navigate("backup") }, onOpenGmail = { nav.navigate("gmail_alerts") },
                )
            }
            composable("today") { TodayScreen(nav) }
            composable("money") { MoneyScreen(nav) }
            composable("invest") { InvestScreen(nav) }
            composable("holding/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { HoldingScreen(nav) }
            composable(
                "addAsset?id={id}&loan={loan}",
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("loan") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { AddAssetScreen(nav) }
            composable("import") { ImportScreen(nav) }
            composable("goals") { PlanHub(nav, "goals") }
            composable("tax") { TaxHub(nav, "tax") }
            composable("alerts") { AlertsScreen(nav) }
            composable("loans") { LoansScreen(nav) }
            composable("home") { HomeScreen(nav) }
            composable("health") { HealthScreen(nav) }
            composable("reminders") { ToDoHub(nav, "reminders") }
            composable("fitness") { app.openfriday.health.ui.FitnessScreen(nav) }
            composable("tax_planner") { TaxHub(nav, "tax_planner") }
            composable("portfolio_checks") { PlanHub(nav, "portfolio_checks") }
            composable("fire") { PlanHub(nav, "fire") }
            composable("vehicles") { app.openfriday.life.VehiclesScreen(nav) }
            composable("mood") { CheckInHub(nav, "mood") }
            composable("screen_sleep") { CheckInHub(nav, "screen_sleep") }
            composable("symptoms") { CheckInHub(nav, "symptoms") }
            composable("habits") { app.openfriday.life.HabitsScreen(nav) }
            composable("life_review") { app.openfriday.life.LifeReviewScreen(nav) }
            composable("shopping") { app.openfriday.life.ShoppingScreen(nav) }
            composable("prices") { app.openfriday.shopping.PriceTrackerScreen(nav) }
            composable("price_item/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                app.openfriday.shopping.PriceItemScreen(nav, it.arguments?.getLong("id") ?: 0)
            }
            composable("sent_log") { app.openfriday.assistant.SentLogScreen(nav) }
            composable("agent_log") { app.openfriday.assistant.AgentLogScreen(nav) }
            composable("connection_health") { app.openfriday.ui.settings.ConnectionHealthScreen(nav) }
            composable("review_queue") { app.openfriday.expenses.ui.ReviewQueueScreen(nav) }
            composable("warranties") { DueHub(nav, "warranties") }
            // Electricity is a trend inside its Money category now; the old route still opens it.
            composable("electricity") { app.openfriday.expenses.ui.CategoryTrendScreen(nav, null) }
            composable("category_trend/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                app.openfriday.expenses.ui.CategoryTrendScreen(nav, it.arguments?.getLong("id"))
            }
            composable("health_detail/{metric}") { app.openfriday.health.ui.HealthDetailScreen(nav, it.arguments?.getString("metric")) }
            composable("lab_reports") { app.openfriday.health.ui.LabReportsScreen(nav) }
            composable("inbox?tab={tab}", arguments = listOf(navArgument("tab") { type = NavType.StringType; defaultValue = "todo" })) {
                val tab = it.arguments?.getString("tab") ?: "todo"
                if (tab == "todo") ToDoHub(nav, "inbox") else app.openfriday.life.InboxScreen(nav, tab)
            }
            composable("journal") { app.openfriday.life.JournalScreen(nav) }
            composable("my_reminders") { ToDoHub(nav, "my_reminders") }
            composable("add_reminder") { ToDoHub(nav, "my_reminders", adding = true) }
            composable("routines") { app.openfriday.life.RoutinesScreen(nav) }
            composable("settings?section={section}", arguments = listOf(navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                SettingsScreen(nav, it.arguments?.getString("section"))
            }
            composable("voice") { app.openfriday.assistant.VoiceSettingsScreen(nav) }
            composable("connections") { app.openfriday.assistant.ConnectionsScreen(nav) }
            composable("gmail_alerts") { app.openfriday.ui.settings.GmailAlertsScreen(onBack = { nav.popBackStack() }) }
            composable("notification_sounds") { app.openfriday.ui.settings.NotificationSoundsScreen(onBack = { nav.popBackStack() }) }
            composable("scan_receipt") { app.openfriday.expenses.ui.ReceiptScanScreen(nav) }
            composable("cards") { app.openfriday.expenses.ui.CardsScreen(nav) }
            composable("networth_history") { app.openfriday.portfolio.ui.NetWorthHistoryScreen(nav) }
            composable("documents") { app.openfriday.life.DocumentsScreen(nav) }
            composable("vision?mode={mode}", arguments = listOf(androidx.navigation.navArgument("mode") { nullable = true; defaultValue = null })) { e ->
                app.openfriday.vision.VisionScreen(nav, e.arguments?.getString("mode"))
            }
            composable("places") { ToDoHub(nav, "places") }
            composable("camera/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                app.openfriday.home.camera.CameraScreen(nav, it.arguments?.getLong("id") ?: 0L)
            }
            composable("subscriptions") { DueHub(nav, "subscriptions") }
            composable("due_month") { DueHub(nav, "due_month") }
            composable("owed") { OwedHub(nav, "owed") }
            composable("backup") { BackupScreen(onBack = { nav.popBackStack() }) }
            composable(
                "add?amount={amount}&note={note}&at={at}&unparsedId={unparsedId}&merchant={merchant}",
                arguments = listOf(
                    navArgument("amount") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("note") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("at") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("unparsedId") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("merchant") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { TransactionEditScreen(id = 0L, onDone = { nav.popBackStack() }) }
            composable("transaction/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                TransactionEditScreen(id = it.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable("budgets") { BudgetsScreen(onBack = { nav.popBackStack() }) }
            composable("bills") { DueHub(nav, "bills") }
            composable("splits") { OwedHub(nav, "splits") }
            composable("month_report") { app.openfriday.report.MonthlyReportScreen(nav) }
            composable("renewals") { DueHub(nav, "renewals") }
            composable("accounts") { AccountsScreen(onBack = { nav.popBackStack() }) }
            composable("categories") { CategoriesScreen(onBack = { nav.popBackStack() }) }
            composable("unparsed") { UnparsedScreen(nav) }
            composable("search") { SearchScreen(nav) }
            composable("agents") { app.openfriday.agents.AgentsScreen(nav) }
            composable("recall?q={q}", arguments = listOf(androidx.navigation.navArgument("q") { nullable = true; defaultValue = null })) { e ->
                app.openfriday.life.RecallScreen(nav, e.arguments?.getString("q"))
            }
            composable("tools") { app.openfriday.ui.tools.ToolsScreen(nav) }
        }
       }
        // The tab bar floats over the screen; content scrolls underneath it (screens add LocalBarInset at their end).
        if (onTab) {
            // A soft fade of the backdrop behind the bar, so content scrolling under it doesn't clash with it.
            val dark = androidx.compose.material3.MaterialTheme.colorScheme.let { (it.onSurface.red + it.onSurface.green + it.onSurface.blue) > 1.5f }
            val scrim = if (dark) androidx.compose.ui.graphics.Color(0xFF080B12) else androidx.compose.ui.graphics.Color(0xFFF3EFE8)
            val scrimAlpha by androidx.compose.animation.core.animateFloatAsState(if (barShown && !barHeld) 1f else 0.35f, label = "barScrim")
            // A short fade behind the bar only, so cards resting just above it keep their colour.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(104.dp).graphicsLayer { alpha = scrimAlpha }.background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to scrim.copy(alpha = 0f), 0.4f to scrim.copy(alpha = if (dark) 0.5f else 0.25f), 0.75f to scrim.copy(alpha = if (dark) 0.9f else 0.6f), 1f to scrim.copy(alpha = if (dark) 1f else 0.85f))))
            Box(Modifier.align(Alignment.BottomCenter)) {
                FloatingTabBar(current, shown = barShown && !barHeld, onHeld = { barHeld = it }, onAssistant = if (settings.onboardingDone) { voice -> assistant = voice } else null) { nav.switchTab(it) }
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(app.openfriday.ui.common.LocalBarInset provides (if (onTab) 78.dp else 0.dp)) {
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { app.openfriday.ui.common.UndoHost() }
        }
      }
    }

    assistant?.let { voice ->
        AssistantSheet(
            startVoice = voice,
            onNavigate = { route ->
                assistant = null
                if (route in tabs.map { it.route }) nav.switchTab(route) else nav.open(route)
            },
            onDismiss = { assistant = null },
        )
    }
}

/** Opens a page by name; an unknown one (from an old notification or a model's guess) is ignored instead of crashing. */
fun androidx.navigation.NavController.open(route: String) {
    runCatching { navigate(route) { launchSingleTop = true } }.onFailure { android.util.Log.w("AppRoot", "No page called ${route.substringBefore('?')}") }
}

fun androidx.navigation.NavController.switchTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** Opens the assistant sheet from any screen; true starts listening straight away. */
val LocalOpenAssistant = androidx.compose.runtime.staticCompositionLocalOf<(Boolean) -> Unit> { {} }


/** Floating pill tab bar: icons, with a soft pill and the name on the selected tab. */
@Composable
private fun FloatingTabBar(current: String?, shown: Boolean, onHeld: (Boolean) -> Unit, onAssistant: ((Boolean) -> Unit)?, onSelect: (String) -> Unit) {
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Light theme: a frosted white pill with dark icons; dark theme keeps the glossy black pill.
    val light = scheme.let { (it.onSurface.red + it.onSurface.green + it.onSurface.blue) < 1.5f }
    val gone by androidx.compose.animation.core.animateFloatAsState(if (shown) 0f else 1f, androidx.compose.animation.core.spring(0.85f, 400f), label = "barGone")
    // The pill and Friday's round button sit side by side, so nothing floats over the screen's content.
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Glossy black pill (only the Friday button wears suit colours).
        androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
            color = androidx.compose.ui.graphics.Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(1.dp, if (light) androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f)),
            shadowElevation = 10.dp,
            modifier = Modifier.weight(1f).height(54.dp)
                .graphicsLayer {
                    // Slides down and shrinks toward the Friday button as it goes.
                    translationY = gone * with(density) { 90.dp.toPx() }
                    alpha = 1f - gone
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)
                    scaleX = 1f - 0.25f * gone
                },
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxSize()
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        if (light) listOf(androidx.compose.ui.graphics.Color(0xF7FFFFFF), androidx.compose.ui.graphics.Color(0xF2F4F6FA), androidx.compose.ui.graphics.Color(0xEDEAEEF5))
                        else listOf(androidx.compose.ui.graphics.Color(0xFF1C1C1E), androidx.compose.ui.graphics.Color(0xFF0A0A0B), androidx.compose.ui.graphics.Color(0xFF000000))))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f), 0.45f to androidx.compose.ui.graphics.Color.Transparent))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = current == tab.route
                    val bg by androidx.compose.animation.animateColorAsState(
                        if (selected) androidx.compose.ui.graphics.Color(0xFFE9B949).copy(alpha = if (light) 0.28f else 0.22f) else androidx.compose.ui.graphics.Color.Transparent, label = "tabBg",
                    )
                    val tint by androidx.compose.animation.animateColorAsState(
                        if (selected) (if (light) androidx.compose.ui.graphics.Color(0xFFB86A0C) else androidx.compose.ui.graphics.Color(0xFFFFD36B))
                        else if (light) androidx.compose.ui.graphics.Color(0xFF1B2333).copy(alpha = 0.62f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.6f), label = "tabTint",
                    )
                    Box(
                        Modifier.weight(if (selected) 1.5f else 1f).fillMaxSize()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                            .background(bg)
                            .clickable(enabled = shown, onClickLabel = tab.label) { onSelect(tab.route) }
                            .animateContentSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(tab.icon, contentDescription = tab.label, tint = tint, modifier = Modifier.size(if (selected) 20.dp else 22.dp))
                            if (selected) androidx.compose.material3.Text(tab.label, color = tint, maxLines = 1,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp))
                        }
                    }
                }
            }
        }
        if (onAssistant != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
            AssistantButton(onOpen = onAssistant, onHeld = onHeld)
        }
    }
}
