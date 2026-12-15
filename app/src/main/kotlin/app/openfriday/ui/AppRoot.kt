package app.openfriday.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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

    LaunchedEffect(pendingRoute, settings.onboardingDone) {
        if (pendingRoute != null && settings.onboardingDone) {
            nav.navigate(pendingRoute) { launchSingleTop = true }
            onRouteHandled()
        }
    }

    Scaffold(
        bottomBar = {
            if (tabs.any { it.route == current }) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab.route,
                            onClick = { nav.switchTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = if (settings.onboardingDone) "today" else "onboarding",
            modifier = Modifier.padding(bottom = padding.calculateBottomPadding()),
        ) {
            composable("onboarding") {
                OnboardingScreen(onDone = { nav.navigate("today") { popUpTo("onboarding") { inclusive = true } } }, onOpenBackup = { nav.navigate("backup") })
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
            composable("goals") { GoalsScreen(nav) }
            composable("tax") { TaxScreen(nav) }
            composable("alerts") { AlertsScreen(nav) }
            composable("loans") { LoansScreen(nav) }
            composable("home") { ComingSoon("Home", "Smart home control comes next, through Google Home (free) since SmartThings now charges for API access.") }
            composable("health") { HealthScreen(nav) }
            composable("reminders") { RemindersScreen(nav) }
            composable("settings") { SettingsScreen(nav) }
            composable("backup") { BackupScreen(onBack = { nav.popBackStack() }) }
            composable(
                "add?amount={amount}&note={note}&at={at}&unparsedId={unparsedId}",
                arguments = listOf(
                    navArgument("amount") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("note") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("at") { type = NavType.LongType; defaultValue = 0L },
                    navArgument("unparsedId") { type = NavType.LongType; defaultValue = 0L },
                ),
            ) { TransactionEditScreen(id = 0L, onDone = { nav.popBackStack() }) }
            composable("transaction/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                TransactionEditScreen(id = it.arguments?.getLong("id") ?: 0L, onDone = { nav.popBackStack() })
            }
            composable("budgets") { BudgetsScreen(onBack = { nav.popBackStack() }) }
            composable("bills") { BillsScreen(onBack = { nav.popBackStack() }) }
            composable("accounts") { AccountsScreen(onBack = { nav.popBackStack() }) }
            composable("categories") { CategoriesScreen(onBack = { nav.popBackStack() }) }
            composable("unparsed") { UnparsedScreen(nav) }
            composable("search") { SearchScreen(nav) }
        }
    }
}

fun androidx.navigation.NavController.switchTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun ComingSoon(title: String, text: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(0.dp))
    }
}
