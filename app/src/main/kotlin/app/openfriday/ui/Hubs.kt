package app.openfriday.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import app.openfriday.expenses.ui.BillsScreen
import app.openfriday.expenses.ui.DueScreen
import app.openfriday.expenses.ui.OwedScreen
import app.openfriday.expenses.ui.SubscriptionsScreen
import app.openfriday.health.ui.MoodScreen
import app.openfriday.health.ui.RemindersScreen
import app.openfriday.health.ui.ScreenSleepScreen
import app.openfriday.health.ui.SymptomsScreen
import app.openfriday.life.InboxScreen
import app.openfriday.life.PlacesScreen
import app.openfriday.life.RemindersListScreen
import app.openfriday.life.RenewalsScreen
import app.openfriday.life.SplitsScreen
import app.openfriday.life.WarrantyScreen
import app.openfriday.portfolio.ui.FireScreen
import app.openfriday.portfolio.ui.GoalsScreen
import app.openfriday.portfolio.ui.PortfolioChecksScreen
import app.openfriday.portfolio.ui.TaxPlannerScreen
import app.openfriday.portfolio.ui.TaxScreen
import app.openfriday.ui.common.Hub
import app.openfriday.ui.common.HubTab

/** Everything with a date to pay or renew by. */
@Composable
fun DueHub(nav: NavController, start: String) = Hub("Due", start, listOf(
    HubTab("due_month", "All") { DueScreen(nav) },
    HubTab("bills", "Bills") { BillsScreen(onBack = { nav.popBackStack() }) },
    HubTab("subscriptions", "Subscriptions") { SubscriptionsScreen(nav) },
    HubTab("renewals", "Renewals") { RenewalsScreen(nav) },
    HubTab("warranties", "Warranties") { WarrantyScreen(nav) },
))

@Composable
fun OwedHub(nav: NavController, start: String) = Hub("Owed", start, listOf(
    HubTab("owed", "Refunds and loans") { OwedScreen(nav) },
    HubTab("splits", "Splits with friends") { SplitsScreen(nav) },
))

@Composable
fun TaxHub(nav: NavController, start: String) = Hub("Tax", start, listOf(
    HubTab("tax_planner", "Save tax") { TaxPlannerScreen(nav) },
    HubTab("tax", "Capital gains") { TaxScreen(nav) },
))

@Composable
fun PlanHub(nav: NavController, start: String) = Hub("Plan", start, listOf(
    HubTab("goals", "Goals") { GoalsScreen(nav) },
    HubTab("fire", "Retirement") { FireScreen(nav) },
    HubTab("portfolio_checks", "Portfolio checks") { PortfolioChecksScreen(nav) },
))

@Composable
fun CheckInHub(nav: NavController, start: String) = Hub("Check-in", start, listOf(
    HubTab("mood", "Mood") { MoodScreen(nav) },
    HubTab("symptoms", "Symptoms") { SymptomsScreen(nav) },
    HubTab("screen_sleep", "Screen and sleep") { ScreenSleepScreen(nav) },
))

/** Every kind of reminder and to-do. [adding] opens the new-reminder form straight away. */
@Composable
fun ToDoHub(nav: NavController, start: String, adding: Boolean = false) = Hub("To do", start, listOf(
    HubTab("my_reminders", "Reminders") { RemindersListScreen(nav, startAdding = adding) },
    HubTab("places", "By place") { PlacesScreen(nav) },
    HubTab("reminders", "Medicines") { RemindersScreen(nav) },
    HubTab("inbox", "From email") { InboxScreen(nav, "todo") },
))
