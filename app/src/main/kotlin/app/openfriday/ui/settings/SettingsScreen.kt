package app.openfriday.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.TimePicker
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.BuildConfig
import app.openfriday.core.settings.BriefCard
import app.openfriday.ui.common.dateTimeFormat
import app.openfriday.ui.common.format
import app.openfriday.ui.switchTab
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

fun briefTimeLabel(h: Int, m: Int): String = LocalTime.of(h, m).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: NavController, section: String? = null, vm: SettingsViewModel = hiltViewModel()) {
    fun show(k: String) = section == k
    val s by vm.settings.collectAsState()
    val status by vm.status.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val context = LocalContext.current
    var pickTime by remember { mutableStateOf(false) }
    var pickTimeout by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(false) }
    var editBankNames by remember { mutableStateOf(false) }
    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) vm.scanSms()
    }
    var calendarGranted by remember { mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { calendarGranted = it }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> uri?.let(vm::exportCsv) }

    Scaffold(topBar = {
        TopAppBar(title = { Text(SettingsSection.entries.firstOrNull { it.key == section }?.title ?: "Settings") }, navigationIcon = {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            status?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary) }
            if (section == null) SettingsHome(nav)

            if (show("look")) app.openfriday.ui.common.Group("You") {
                ListItem(
                    modifier = Modifier.clickable { editName = true },
                    headlineContent = { Text("Your name") },
                    supportingContent = { Text(s.userName.ifBlank { "Not set. Friday will greet you by this name." }) },
                )
                ListItem(
                    modifier = Modifier.clickable { editBankNames = true },
                    headlineContent = { Text("Name on your bank accounts") },
                    supportingContent = {
                        Text(s.bankNames.joinToString(", ").ifBlank { "Not set. Add it so money you send to yourself isn't counted as spending." })
                    },
                )
                ListItem(
                    headlineContent = { Text("Theme") },
                    supportingContent = {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            app.openfriday.core.settings.ThemeMode.entries.forEach { m -> FilterChip(s.themeMode == m, { vm.setThemeMode(m) }, label = { Text(m.label) }) }
                        }
                    },
                )
                SwitchRow("Wallpaper colours", "Match the app's colours to your wallpaper", s.dynamicColour, vm::setDynamicColour)
            }
            if (show("privacy")) app.openfriday.ui.common.Group("Privacy and security") {
                SwitchRow("App lock", "Fingerprint, face or phone PIN", s.appLockEnabled, vm::setAppLock)
                ListItem(
                    modifier = Modifier.clickable { pickTimeout = true },
                    headlineContent = { Text("Lock again after") },
                    supportingContent = { Text(timeoutLabel(s.lockTimeoutSeconds)) },
                )
                if (s.appLockEnabled) SwitchRow("Lock the quick assistant too", "Friday asks for your fingerprint before answering from another app", s.lockAssistant, vm::setLockAssistant)
                SwitchRow("Hide amounts", "Show ₹••• everywhere, for use in public", s.hideAmounts, vm::setHideAmounts)
                SwitchRow("Block screenshots", "Also hides the app in the recent apps view", s.blockScreenshots, vm::setBlockScreenshots)
                ListItem(modifier = Modifier.clickable { nav.navigate("sent_log") }, headlineContent = { Text("What was sent") },
                    supportingContent = { Text("Every question that went to a cloud AI, word for word") })
            }
            if (show("briefs")) app.openfriday.ui.common.Group("Morning brief") {
                SwitchRow("Morning brief", "A daily summary notification", s.briefEnabled, vm::setBriefEnabled)
                ListItem(
                    modifier = Modifier.clickable(enabled = s.briefEnabled) { pickTime = true },
                    headlineContent = { Text("Time") },
                    supportingContent = { Text(briefTimeLabel(s.briefHour, s.briefMinute)) },
                )
            }
            if (show("briefs")) app.openfriday.ui.common.Group("Evening") { EveningSettings() }
            if (show("briefs")) app.openfriday.ui.common.Group("What's in my brief") {
                BriefCard.entries.forEach { c ->
                    SwitchRow(c.label, c.description, c in s.briefCards) { vm.toggleBriefCard(c) }
                }
            }
            if (show("alerts")) app.openfriday.ui.common.Group("Alerts") {
                ListItem(
                    modifier = Modifier.clickable { nav.navigate("notification_sounds") },
                    headlineContent = { Text("Notification sounds") },
                    supportingContent = { Text("Pick a sound for transactions, bills, reminders, the brief and more") },
                )
                SwitchRow("New transaction notifications", "With a button to change the category", s.notifyNewTransactions, vm::setNotifyNew)
                SwitchRow("Unusual spending", "When a charge is 3× your usual at that merchant", s.unusualSpendAlerts, vm::setUnusual)
                ListItem(
                    headlineContent = { Text("Bill reminders") },
                    supportingContent = {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3, 5).forEach { d -> FilterChip(s.billReminderDays == d, { vm.setBillDays(d) }, label = { Text("$d day" + if (d > 1) "s before" else " before") }) }
                        }
                    },
                )
            }
            if (show("sources")) app.openfriday.ui.common.Group("Where money data comes from") {
                if (app.openfriday.core.Edition.FULL) {
                    ListItem(
                        modifier = Modifier.clickable(enabled = !scanning) {
                            smsPermission.launch(arrayOf(android.Manifest.permission.READ_SMS, android.Manifest.permission.RECEIVE_SMS))
                        },
                        headlineContent = { Text("Read past bank SMS") },
                        supportingContent = { Text(if (s.smsScanDone) "Done. Tap to scan the last 6 months again; duplicates are skipped." else "Scan the last 6 months") },
                    )
                    ListItem(
                        modifier = Modifier.clickable { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                        headlineContent = { Text("UPI app notifications") },
                        supportingContent = {
                            Text(if (vm.notificationAccessGranted()) "On: Google Pay, Amazon Pay, PhonePe, Samsung Wallet and bank apps"
                            else "Off. Tap to allow Openfriday to read payment notifications")
                        },
                    )
                } else ListItem(
                    modifier = Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(app.openfriday.core.Edition.INSTALL_GUIDE))) },
                    headlineContent = { Text("Bank SMS and UPI notifications") },
                    supportingContent = { Text("In the full edition, which is installed from a computer and keeps your data. Tap for the steps.") },
                )
                ListItem(
                    modifier = Modifier.clickable { if (!calendarGranted) calendarPermission.launch(android.Manifest.permission.READ_CALENDAR) },
                    headlineContent = { Text("Calendar") },
                    supportingContent = { Text(if (calendarGranted) "On: Friday and the morning brief can read your events" else "Off. Tap to let Friday read your calendar") },
                )
                ListItem(
                    modifier = Modifier.clickable { nav.navigate("gmail_alerts") },
                    headlineContent = { Text("Bank email alerts (Gmail)") },
                    supportingContent = { Text(if (app.openfriday.core.Edition.FULL) "Catches payments of ₹500 or less, which banks no longer send SMS for" else "Logs spending from your bank's alert emails") },
                )
                ListItem(modifier = Modifier.clickable { nav.navigate("inbox") }, headlineContent = { Text("Smart inbox (Gmail)") },
                    supportingContent = { Text("Parcels, trips, bills and to-dos from your email") })
                ListItem(modifier = Modifier.clickable { nav.navigate("categories") }, headlineContent = { Text("Categories and rules") })
            }
            if (show("assistant")) app.openfriday.assistant.AssistantSettingsSection(onOpenHome = { nav.switchTab("home") }, onOpenVoice = { nav.navigate("voice") }, onOpenConnections = { nav.navigate("connections") })
            if (show("data")) app.openfriday.ui.common.Group("Data") {
                ListItem(
                    modifier = Modifier.clickable { nav.navigate("backup") },
                    headlineContent = { Text("Backup and restore") },
                    supportingContent = { Text(s.lastBackupAt?.let { "Last backup ${it.format(dateTimeFormat)}" } ?: "Not set up") },
                )
                ListItem(modifier = Modifier.clickable { export.launch("openfriday-transactions.csv") }, headlineContent = { Text("Export transactions to CSV") })
            }
            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 12.dp))
            if (section == null) Text("Openfriday ${BuildConfig.VERSION_NAME}" + if (app.openfriday.core.Edition.FULL) " (full)" else "", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (pickTime) {
        val state = rememberTimePickerState(s.briefHour, s.briefMinute)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton(onClick = { vm.setBriefTime(state.hour, state.minute); pickTime = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
    if (editBankNames) {
        var names by remember { mutableStateOf(s.bankNames.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { editBankNames = false },
            title = { Text("Name on your bank accounts") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your full name as your banks print it. Use commas if they differ. It stays on this phone.")
                    app.openfriday.ui.common.GlassField(names, { names = it.take(200) }, placeholder = { Text("Full name") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.setBankNames(names); editBankNames = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editBankNames = false }) { Text("Cancel") } },
        )
    }
    if (editName) {
        var name by remember { mutableStateOf(s.userName) }
        AlertDialog(
            onDismissRequest = { editName = false },
            title = { Text("Your name") },
            text = { app.openfriday.ui.common.GlassField(name, { name = it.take(30) }, singleLine = true, placeholder = { Text("What should Friday call you?") }) },
            confirmButton = { TextButton(onClick = { vm.setUserName(name); editName = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editName = false }) { Text("Cancel") } },
        )
    }
    if (pickTimeout) {
        AlertDialog(
            onDismissRequest = { pickTimeout = false },
            title = { Text("Lock again after") },
            text = {
                Column {
                    listOf(0, 60, 300, 900).forEach { sec ->
                        ListItem(modifier = Modifier.clickable { vm.setLockTimeout(sec); pickTimeout = false }, headlineContent = { Text(timeoutLabel(sec)) })
                    }
                }
            },
            confirmButton = {},
        )
    }
}

private fun timeoutLabel(sec: Int) = when (sec) {
    0 -> "Immediately"
    60 -> "1 minute in the background"
    else -> "${sec / 60} minutes in the background"
}

@Composable
private fun Header(text: String) {
    Text(text, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier.clickable { onChange(!checked) },
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked, onChange) },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EveningSettings() {
    val context = LocalContext.current
    val sched = remember { dagger.hilt.android.EntryPointAccessors.fromApplication(context, NotifierEntryPoint::class.java).evening() }
    var c by remember { mutableStateOf(sched.config()) }
    fun save(n: app.openfriday.brief.EveningScheduler.Config) { c = n; sched.save(n) }
    SwitchRow("Evening message", "Today's spending and steps, and what's on tomorrow", c.wrapUp) { save(c.copy(wrapUp = it)) }
    SwitchRow("Health in Sunday's message", "Steps, sleep and heart rate against last week", c.weeklyHealth) { save(c.copy(weeklyHealth = it)) }
    FlowRow(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(19, 20, 21, 22).forEach { h -> FilterChip(c.hour == h, { save(c.copy(hour = h)) }, label = { Text("${h - 12} PM") }) }
    }
}


enum class SettingsSection(val key: String, val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: androidx.compose.ui.graphics.Color) {
    LOOK("look", "Profile and look", "Your name, theme, wallpaper colours", Icons.Outlined.Palette, app.openfriday.ui.common.TileColors.Purple),
    PRIVACY("privacy", "Privacy and security", "App lock, hide amounts, screenshots", Icons.Outlined.Lock, app.openfriday.ui.common.TileColors.Teal),
    BRIEFS("briefs", "Morning and evening briefs", "Time and what's in them", Icons.Outlined.WbSunny, app.openfriday.ui.common.TileColors.Gold),
    ALERTS("alerts", "Notifications", "Sounds, transaction and bill alerts", Icons.Outlined.Notifications, app.openfriday.ui.common.TileColors.Orange),
    SOURCES("sources", "Money sources", if (app.openfriday.core.Edition.FULL) "Bank SMS, UPI apps, Gmail, calendar, categories" else "Gmail, calendar, categories", Icons.Outlined.AccountBalance, app.openfriday.ui.common.TileColors.Blue),
    ASSISTANT("assistant", "Assistant", "Name, voice, wake word, AI, phone actions, connections", Icons.Outlined.AutoAwesome, app.openfriday.ui.common.TileColors.Indigo),
    DATA("data", "Backup and data", "Google Drive backup, export", Icons.Outlined.CloudUpload, app.openfriday.ui.common.TileColors.Green),
}

@Composable
private fun SettingsHome(nav: NavController) {
    listOf(
        listOf(SettingsSection.LOOK, SettingsSection.PRIVACY),
        listOf(SettingsSection.BRIEFS, SettingsSection.ALERTS),
        listOf(SettingsSection.SOURCES, SettingsSection.ASSISTANT),
        listOf(SettingsSection.DATA),
    ).also {
        // Connection health first: what's connected, stale or broken.
        app.openfriday.ui.common.Group {
            ListItem(
                modifier = Modifier.clickable { nav.navigate("connection_health") },
                leadingContent = {
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(app.openfriday.ui.common.TileColors.Red),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) { Icon(Icons.Outlined.MonitorHeart, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(22.dp)) }
                },
                headlineContent = { Text("Connection health") },
                supportingContent = { Text("SmartThings, Gmail, Health Connect, watch, AI models, backup") },
            )
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
    }.forEachIndexed { gi, group ->
        if (gi > 0) androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
        app.openfriday.ui.common.Group {
            group.forEach { sec ->
                ListItem(
                    modifier = Modifier.clickable { nav.navigate("settings?section=${sec.key}") },
                    leadingContent = {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(sec.color),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) { Icon(sec.icon, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(22.dp)) }
                    },
                    headlineContent = { Text(sec.title) },
                    supportingContent = { Text(sec.subtitle) },
                )
            }
        }
    }
}
