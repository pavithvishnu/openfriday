package app.openfriday.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.settings.SettingsViewModel
import app.openfriday.ui.settings.briefTimeLabel
import android.content.pm.PackageManager

/** First run. Every step after the app lock can be skipped and done later from Settings. */
@SuppressLint("BatteryLife")
@androidx.compose.material3.ExperimentalMaterial3Api
@Composable
fun OnboardingScreen(onDone: (route: String?) -> Unit, onOpenBackup: () -> Unit, onOpenGmail: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val s by vm.settings.collectAsState()
    val status by vm.status.collectAsState()
    val scanning by vm.scanning.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val smsGranted = remember(refresh) { granted(Manifest.permission.READ_SMS) && granted(Manifest.permission.RECEIVE_SMS) }
    val notifGranted = remember(refresh) { granted(Manifest.permission.POST_NOTIFICATIONS) }
    val listenerOn = remember(refresh) { vm.notificationAccessGranted() }
    val batteryOk = remember(refresh) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        if (it.values.all { ok -> ok }) vm.scanSms()
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    var pickTime by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Welcome to Openfriday", style = MaterialTheme.typography.headlineMedium)
        Text("A few steps to set things up. Everything stays on this phone; only the encrypted backup goes to your Google Drive.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        var name by remember(s.userName) { mutableStateOf(s.userName) }
        app.openfriday.ui.common.GlassField(
            value = name,
            onValueChange = { name = it.take(30); vm.setUserName(name) },
            label = { Text("Your name") },
            placeholder = { Text("What should Friday call you?") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Step("App lock", "Ask for fingerprint, face or PIN when opening Openfriday.", done = s.appLockEnabled) {
            Switch(s.appLockEnabled, vm::setAppLock)
        }
        if (app.openfriday.core.Edition.FULL) Step(
            "Bank SMS",
            "Openfriday reads debit and credit SMS from HDFC, ICICI, Canara and other banks to log spending for you. " +
                "Messages are read on the phone only. OTPs and personal messages are ignored.",
            done = smsGranted && s.smsScanDone,
        ) {
            if (!smsGranted) Button(onClick = { smsLauncher.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)) }) { Text("Allow") }
            else if (!s.smsScanDone) Button(onClick = { vm.scanSms() }, enabled = !scanning) { Text("Scan 6 months") }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (app.openfriday.core.Edition.FULL) Step(
            "UPI app notifications",
            "Catches Google Pay, Amazon Pay, PhonePe and Samsung Wallet payments, including ones with no bank SMS. Find Openfriday in the list and turn it on.",
            done = listenerOn,
        ) {
            if (!listenerOn) Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open") }
        }
        Step("Bank emails", if (app.openfriday.core.Edition.FULL) "Banks have stopped sending SMS for many small payments. Reading their emails in Gmail, on this phone, catches those."
            else "Openfriday can read your bank's alert emails in Gmail, on this phone, and log spending for you. You can also add expenses by hand or by voice.", done = false) {
            OutlinedButton(onClick = onOpenGmail) { Text("Set up") }
        }
        Step("Alerts", "Budget alerts, bill reminders and the morning brief.", done = notifGranted) {
            if (!notifGranted) Button(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow") }
        }
        Step("Keep running in the background", "One UI can stop background work; this keeps reminders and backups on time.", done = batteryOk) {
            if (!batteryOk) Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }) { Text("Allow") }
        }
        Step("Morning brief", "Every day at ${briefTimeLabel(s.briefHour, s.briefMinute)}.", done = s.briefEnabled) {
            OutlinedButton(onClick = { pickTime = true }) { Text("Change") }
        }
        Step("Google Drive backup", "Encrypted with a passphrase only you know.", done = s.backupEnabled) {
            OutlinedButton(onClick = onOpenBackup) { Text(if (s.backupEnabled) "Manage" else "Set up") }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.finishOnboarding(); onDone(null) }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        SectionCard("Three things to try first") {
            listOf(
                Triple("Ask what you spent this week", "Type it to Friday, or say it", "assistant"),
                Triple("Point the camera at a bill", "Friday fills in the expense for you to check", "vision?mode=ADD"),
                Triple("Set a reminder", "\"Remind me to pay rent on the 1st at 9\"", "add_reminder"),
            ).forEach { (title, hint, route) ->
                app.openfriday.ui.common.GlassListItem(
                    modifier = Modifier.clickable { vm.finishOnboarding(); onDone(route) },
                    headlineContent = { Text(title) }, supportingContent = { Text(hint) },
                )
            }
        }
        Text("You can change all of this later in Settings.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
}

@Composable
private fun Step(title: String, text: String, done: Boolean, action: @Composable () -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (done) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 6.dp))
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(0.dp).padding(start = 8.dp))
            action()
        }
    }
}
