package app.openfriday.ui.tools

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.openfriday.ui.common.TileColors

/** One thing the app can do, as listed on the "All tools" page. [words] are extra names it can be searched by. */
class Tool(val route: String, val label: String, val hint: String, val icon: ImageVector, val color: Color, val words: String = "")

object Tools {
    val groups: List<Pair<String, List<Tool>>> = listOf(
        "Add something" to listOf(
            Tool("add", "Expense", "Type one in", Icons.Outlined.Add, TileColors.Blue, "spend payment transaction cash"),
            Tool("add_reminder", "Reminder", "Say what and when", Icons.Outlined.Alarm, TileColors.Green, "remind task"),
            Tool("vision?mode=ADD", "Point and add", "Bill, warranty or medicine", Icons.Outlined.CenterFocusWeak, TileColors.Teal, "camera scan receipt tablet strip vision"),
            Tool("scan_receipt", "Scan a bill", "From a photo or PDF", Icons.Outlined.CameraAlt, TileColors.Sky, "receipt photo"),
        ),
        "Money" to listOf(
            Tool("due_month", "Due", "Bills, SIPs, renewals", Icons.Outlined.CalendarMonth, TileColors.Orange, "bills subscriptions emi sip insurance puc warranty overdue"),
            Tool("budgets", "Budgets", "Monthly limits", Icons.Outlined.PieChart, TileColors.Gold, "limit category"),
            Tool("owed", "Owed", "Refunds and splits", Icons.Outlined.Group, TileColors.Green, "lent deposit friends share"),
            Tool("cards", "Credit cards", "Dues and rewards", Icons.Outlined.CreditCard, TileColors.Indigo, "statement"),
            Tool("month_report", "Monthly report", "Where it went", Icons.Outlined.Insights, TileColors.Pink, "summary pdf"),
            Tool("electricity", "Electricity", "Bill trend", Icons.Outlined.Bolt, TileColors.Gold, "power current eb units"),
            Tool("accounts", "Accounts", "Banks and wallets", Icons.Outlined.AccountBalance, TileColors.Blue, "balance bank"),
            Tool("search", "Search payments", "By shop or amount", Icons.Outlined.CurrencyRupee, TileColors.Teal, "find transaction merchant"),
            Tool("categories", "Categories", "And their rules", Icons.Outlined.Rule, TileColors.Purple, "rules merchant"),
            Tool("review_queue", "To check", "Unclear bank messages", Icons.Outlined.FactCheck, TileColors.Red, "not parsed unclear sms"),
        ),
        "Investments" to listOf(
            Tool("goals", "Plan", "Goals, retirement, checks", Icons.Outlined.Flag, TileColors.Purple, "fire saving portfolio rebalance overlap ladder"),
            Tool("tax_planner", "Tax", "80C, 80D, capital gains", Icons.Outlined.Savings, TileColors.Teal, "saving regime"),
            Tool("networth_history", "Net worth", "Over time", Icons.Outlined.ShowChart, TileColors.Blue, "history assets"),
            Tool("alerts", "Price alerts", "Stocks, gold, crypto", Icons.Outlined.NotificationsActive, TileColors.Orange, ""),
            Tool("loans", "Loans", "EMIs and what's left", Icons.Outlined.Timelapse, TileColors.Red, "emi liability"),
        ),
        "Life" to listOf(
            Tool("my_reminders", "To do", "Reminders, places, email", Icons.Outlined.EventNote, TileColors.Green, "task medicine location inbox"),
            Tool("shopping", "Shopping", "The list", Icons.Outlined.ShoppingCart, TileColors.Orange, "groceries buy"),
            Tool("prices", "Price tracker", "Best time to buy", Icons.Outlined.LocalOffer, TileColors.Pink, "price history deal offer laptop phone amazon flipkart croma sale buy drop"),
            Tool("inbox?tab=parcels", "Parcels and trips", "From your email", Icons.Outlined.Inbox, TileColors.Blue, "delivery amazon flipkart flight train hotel travel"),
            Tool("documents", "Documents", "IDs, policies, bills", Icons.Outlined.Description, TileColors.Indigo, "aadhaar pan licence passport vault"),
            Tool("journal", "Journal", "A few words a day", Icons.Outlined.AutoStories, TileColors.Pink, "diary notes"),
            Tool("habits", "Habits", "Streaks, also on the watch", Icons.Outlined.LocalFireDepartment, TileColors.Red, "streak"),
            Tool("vehicles", "Vehicles", "Fuel and service", Icons.Outlined.DirectionsCar, TileColors.Teal, "car bike fastag mileage petrol"),
            Tool("recall", "Look back", "A trip, a day or a person", Icons.Outlined.History, TileColors.Sky, "memory graph trip past what happened"),
            Tool("life_review", "Week in review", "This week and last", Icons.Outlined.Insights, TileColors.Purple, "summary"),
        ),
        "Health" to listOf(
            Tool("mood", "Check-in", "Mood, symptoms, screen time", Icons.Outlined.Mood, TileColors.Purple, "energy cycle period sleep"),
            Tool("fitness", "Workouts", "Log and streaks", Icons.Outlined.FitnessCenter, TileColors.Orange, "exercise gym"),
            Tool("vision?mode=REPS", "Rep counter", "Squats and push-ups", Icons.Outlined.CenterFocusWeak, TileColors.Teal, "camera exercise count"),
            Tool("health_detail/steps", "Steps", "By hour and day", Icons.AutoMirrored.Outlined.DirectionsWalk, TileColors.Green, "walk"),
            Tool("health_detail/sleep", "Sleep", "Stages and trend", Icons.Outlined.Bedtime, TileColors.Indigo, "night"),
            Tool("health_detail/heart", "Heart", "Rate through the day", Icons.Outlined.MonitorHeart, TileColors.Red, "pulse"),
            Tool("lab_reports", "Lab reports", "Values and trends", Icons.Outlined.Science, TileColors.Pink, "blood test cholesterol sugar"),
        ),
        "Home and app" to listOf(
            Tool("routines", "Routines", "Arrive home, bedtime", Icons.Outlined.WbSunny, TileColors.Gold, "automation scene smart home"),
            Tool("agents", "Friday's agents", "What each one reads", Icons.Outlined.Hub, TileColors.Indigo, "finance health home life specialist context privacy share"),
            Tool("connection_health", "Connections", "What's working", Icons.Outlined.MonitorHeart, TileColors.Red, "smartthings gmail health"),
            Tool("backup", "Backup", "Google Drive", Icons.Outlined.CloudUpload, TileColors.Green, "restore drive"),
            Tool("settings", "Settings", "Everything else", Icons.Outlined.Settings, TileColors.Blue, "options"),
        ),
    )

    val all = groups.flatMap { it.second }
    fun of(route: String) = all.firstOrNull { it.route == route }

    /** Settings that people look for by name: label, what it covers, route. */
    val settings = listOfNotNull(
        Triple("App lock", "fingerprint pin security", "settings?section=privacy"),
        Triple("Hide amounts", "privacy public", "settings?section=privacy"),
        Triple("What was sent to cloud AI", "privacy log cloud", "sent_log"),
        Triple("Theme and your name", "dark light wallpaper look", "settings?section=look"),
        Triple("Morning and evening messages", "brief wrap-up time", "settings?section=briefs"),
        Triple("Notification sounds", "tone alert", "notification_sounds"),
        if (app.openfriday.core.Edition.FULL) Triple("Bank SMS and UPI notifications", "scan money sources", "settings?section=sources")
        else Triple("Money sources", "bank gmail calendar categories", "settings?section=sources"),
        Triple("Bank email alerts (Gmail)", "small payments", "gmail_alerts"),
        Triple("Friday's name, voice and wake word", "assistant hey speak", "settings?section=assistant"),
        Triple("AI models and keys", "gemini claude nano offline", "connections"),
        Triple("Phone control log", "agent history", "agent_log").takeIf { app.openfriday.core.Edition.FULL },
        Triple("Export to CSV", "data download excel", "settings?section=data"),
    )

    fun matches(q: String, vararg text: String): Boolean {
        val hay = text.joinToString(" ").lowercase()
        return q.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }.all { it in hay }
    }
}

/** The five shortcuts on Today, chosen by the person. */
object Rail {
    const val SIZE = 5
    private val default = listOf("add", "vision?mode=ADD", "due_month", "my_reminders", "shopping")
    private fun prefs(c: Context) = c.getSharedPreferences("today_rail", Context.MODE_PRIVATE)
    fun get(c: Context): List<Tool> = (prefs(c).getString("routes", null)?.split("|") ?: default).mapNotNull(Tools::of).take(SIZE)
    fun set(c: Context, routes: List<String>) = prefs(c).edit().putString("routes", routes.take(SIZE).joinToString("|")).apply()
}

/** How often each page is opened. Kept only on this phone, to sort "used most" and to see what nobody uses. */
object UsageCounts {
    private fun prefs(c: Context) = c.getSharedPreferences("usage_counts", Context.MODE_PRIVATE)
    fun opened(c: Context, route: String) = prefs(c).edit().putInt(route, count(c, route) + 1).apply()
    fun count(c: Context, route: String) = prefs(c).getInt(route, 0)
    fun clear(c: Context) = prefs(c).edit().clear().apply()

    /** Pages opened at least three times, most used first. */
    fun top(c: Context, n: Int): List<Tool> = Tools.all.map { it to count(c, it.route.substringBefore('?')) }
        .filter { it.second >= 3 && '?' !in it.first.route }.sortedByDescending { it.second }.take(n).map { it.first }
}
