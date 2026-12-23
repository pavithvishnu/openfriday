package app.openfriday.ui.settings

import android.app.PendingIntent
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.expenses.capture.GmailAlertReader
import app.openfriday.expenses.capture.GmailAuth
import app.openfriday.ui.common.dateTimeFormat
import app.openfriday.ui.common.format
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GmailAlertsViewModel @Inject constructor(
    private val auth: GmailAuth,
    private val reader: GmailAlertReader,
    private val jobs: app.openfriday.core.BackgroundJobs,
) : ViewModel() {
    val state = reader.state
    val consent = MutableStateFlow<PendingIntent?>(null)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    /** Connects (showing Google's consent screen the first time), turns reading on and checks right away. */
    fun connectAndCheck() = viewModelScope.launch {
        when (val r = runCatching { auth.authorize() }.getOrElse { message.value = "Google sign-in failed: ${it.message}"; return@launch }) {
            is GmailAuth.Result.Token -> check(r.accessToken)
            is GmailAuth.Result.NeedsConsent -> consent.value = r.pendingIntent
        }
    }

    fun onConsentResult(data: Intent?) {
        consent.value = null
        val t = auth.resultFromIntent(data)
        if (t == null) message.value = "Gmail access was not granted." else viewModelScope.launch { check(t) }
    }

    /** The check runs as background work, so it carries on after you leave this screen. */
    private fun check(@Suppress("UNUSED_PARAMETER") token: String) {
        reader.setEnabled(true)
        reader.markNeedsReconnect(false)
        jobs.checkGmailNow()
        message.value = "Checking your bank emails in the background. You can leave this screen; new payments appear in Money."
    }

    fun turnOff() {
        reader.setEnabled(false)
        message.value = "Turned off. Openfriday no longer reads your bank emails."
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GmailAlertsScreen(onBack: () -> Unit, vm: GmailAlertsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val consent by vm.consent.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { vm.onConsentResult(it.data) }
    LaunchedEffect(consent) { consent?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Bank email alerts") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                (if (app.openfriday.core.Edition.FULL) "From January 2027 banks stop sending SMS for payments of ₹500 or less, but they still email them. " else "") +
                    "Openfriday can check Gmail every hour for alert emails from HDFC, ICICI and Canara Bank and add those payments.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Read-only. Only emails from the banks' alert addresses are opened, on this phone. Their text isn't stored or sent anywhere.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            // Hide an old "cancelled" note: stopped runs now resume where they left off.
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            Card(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            !s.enabled -> "Off"
                            s.needsReconnect -> "Paused: Gmail needs reconnecting"
                            else -> "On, checks every hour"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    s.lastSyncAt?.let { Text("Last checked ${it.format(dateTimeFormat)}, ${s.lastAdded} new", style = MaterialTheme.typography.bodySmall) }
                    s.lastError?.takeUnless { it.contains("cancel", true) }?.let { Text("Last error: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::connectAndCheck, enabled = !busy) {
                    Text(if (!s.enabled) "Connect Gmail" else if (s.needsReconnect) "Reconnect Gmail" else "Check now")
                }
                if (s.enabled) OutlinedButton(onClick = vm::turnOff, enabled = !busy) { Text("Turn off") }
            }

            Text("If you see \"Gmail API is not enabled\"", style = MaterialTheme.typography.titleSmall)
            Text(
                "In Google Cloud console, open the same project you made for Drive backup, go to APIs & Services → Library, " +
                    "search \"Gmail API\" and press Enable. Then try again. Google may warn that the app isn't verified: " +
                    "tap Continue, since it's your own app.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
