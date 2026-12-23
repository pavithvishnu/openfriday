package app.openfriday.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.CloudBrain
import app.openfriday.assistant.GeminiNano
import app.openfriday.assistant.LocalModels
import app.openfriday.assistant.PhoneAgent
import app.openfriday.assistant.WakeControl
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.expenses.capture.GmailAlertReader
import app.openfriday.expenses.capture.ReviewQueue
import app.openfriday.health.data.HealthConnectSource
import app.openfriday.health.data.HealthPrefs
import app.openfriday.home.data.HomeRepository
import app.openfriday.parsing.CaptureCheck
import app.openfriday.ui.common.Group
import app.openfriday.ui.common.GroupDivider
import app.openfriday.ui.common.Page
import com.google.android.gms.wearable.Wearable
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Connection health: one page that says what is connected, what is stale and what needs fixing, so a quiet
 * failure (an expired SmartThings token, Gmail access revoked, a watch that dropped off) shows up here.
 */
@HiltViewModel
class ConnectionHealthViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val home: HomeRepository,
    private val gmail: GmailAlertReader,
    private val hc: HealthConnectSource,
    private val healthPrefs: HealthPrefs,
    private val settings: SettingsRepository,
    private val brain: CloudBrain,
    private val nano: GeminiNano,
    private val local: LocalModels,
    private val agent: PhoneAgent,
    private val db: AppDatabase,
    private val review: ReviewQueue,
    private val bus: app.openfriday.events.EventBus,
    private val chats: app.openfriday.assistant.ChatHistory,
    private val smallPayments: app.openfriday.expenses.capture.SmallPayments,
) : ViewModel() {
    enum class Level { OK, WARN, BAD, OFF }
    data class Row(val name: String, val level: Level, val detail: String, val route: String? = null)
    data class Section(val title: String, val rows: List<Row>)

    val sections = MutableStateFlow<List<Section>>(emptyList())

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        val now = System.currentTimeMillis()
        fun ago(t: Long?): String = t?.let { ConnectionTimes.ago(now - it) } ?: "never"

        // Data sources.
        val st = if (!home.hasToken()) Row("SmartThings", Level.OFF, "Not connected", "home") else {
            val setAt = home.tokenSetAt.first()
            val err = home.lastError.first()
            // Free personal tokens last 24 hours.
            val left = setAt?.let { 24 * 3_600_000L - (now - it) }
            when {
                err != null -> Row("SmartThings", Level.BAD, err, "home")
                left != null && left <= 0 -> Row("SmartThings", Level.BAD, "Token probably expired ${ConnectionTimes.ago(-left)} (free tokens last 24 hours). Paste a new one.", "home")
                left != null && left < 3 * 3_600_000L -> Row("SmartThings", Level.WARN, "Token expires in ${ConnectionTimes.span(left)}. Last sync ${ago(home.lastSync())}.", "home")
                else -> Row("SmartThings", Level.OK, "Last sync ${ago(home.lastSync())}" + (left?.let { " · token good for ${ConnectionTimes.span(it)}" } ?: ""), "home")
            }
        }
        val g = gmail.state.value
        val gm = when {
            !g.enabled -> Row("Gmail bank alerts", Level.OFF, "Off", "gmail_alerts")
            g.needsReconnect -> Row("Gmail bank alerts", Level.BAD, "Gmail access expired. Reconnect it.", "gmail_alerts")
            g.lastError != null -> Row("Gmail bank alerts", Level.WARN, "Last check failed: ${g.lastError}", "gmail_alerts")
            g.lastSyncAt == null || now - g.lastSyncAt > 6 * 3_600_000L -> Row("Gmail bank alerts", Level.WARN, "Last checked ${ago(g.lastSyncAt)}", "gmail_alerts")
            else -> Row("Gmail bank alerts", Level.OK, "Checked ${ago(g.lastSyncAt)} · ${g.lastAdded} added last time", "gmail_alerts")
        }
        val sms = context.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val smsRow = Row("Bank SMS", if (sms) Level.OK else Level.BAD, if (sms) "Reading new bank SMS" else "SMS permission is off, so bank SMS aren't read", "settings?section=sources")
        val small = smallPayments.check(now)
        val from = small.bySource.entries.sortedByDescending { it.value }.joinToString { (k, n) -> "$n by " + when (k) { "SMS" -> "SMS"; "EMAIL" -> "bank email"; else -> "UPI app" } }
        val smallRow = when (small.state) {
            CaptureCheck.State.QUIET -> Row("Payments up to ₹500", Level.BAD, "None seen for two weeks, though you usually make some", "gmail_alerts")
            CaptureCheck.State.SMS_ONLY -> Row("Payments up to ₹500", Level.WARN, "$from in two weeks. Many banks are ending SMS for these, so turn on Gmail or UPI app notifications.", "gmail_alerts")
            CaptureCheck.State.TOO_EARLY -> Row("Payments up to ₹500", Level.OK, "None in the last two weeks")
            CaptureCheck.State.OK -> Row("Payments up to ₹500", Level.OK, "$from in the last two weeks")
        }
        val hcRow = when (hc.availability()) {
            HealthConnectSource.Availability.UNAVAILABLE -> Row("Health Connect", Level.OFF, "Not on this phone", "health")
            HealthConnectSource.Availability.NEEDS_UPDATE -> Row("Health Connect", Level.WARN, "Needs an update from the Play Store", "health")
            else -> {
                val granted = runCatching { hc.hasAnyRead() }.getOrDefault(false)
                val last = healthPrefs.lastSync.first()
                when {
                    !granted -> Row("Health Connect", Level.BAD, "No permission to read health data", "health")
                    last == null || now - last > 12 * 3_600_000L -> Row("Health Connect", Level.WARN, "Last synced ${ago(last)}", "health")
                    else -> Row("Health Connect", Level.OK, "Synced ${ago(last)}", "health")
                }
            }
        }
        val prices = context.getSharedPreferences("prices", Context.MODE_PRIVATE)
        val pAt = prices.getLong("last_at", 0L).takeIf { it > 0 }
        val pFailed = prices.getInt("last_failed", 0)
        val priceRow = when {
            pAt == null -> Row("Market prices", Level.WARN, "Not refreshed yet. Pull down on Invest.", "invest")
            pFailed > 0 -> Row("Market prices", Level.WARN, "Updated ${ago(pAt)}, $pFailed couldn't be priced", "invest")
            now - pAt > 26 * 3_600_000L -> Row("Market prices", Level.WARN, "Last updated ${ago(pAt)}", "invest")
            else -> Row("Market prices", Level.OK, "Updated ${ago(pAt)} (AMFI, Yahoo Finance, CoinGecko)", "invest")
        }

        // Watch.
        val nodes = withTimeoutOrNull(4000) { runCatching { Wearable.getNodeClient(context).connectedNodes.await() }.getOrNull() }
        val watch = when {
            nodes == null -> Row("Galaxy Watch", Level.WARN, "Couldn't check the watch")
            nodes.isEmpty() -> Row("Galaxy Watch", Level.WARN, "Not connected right now")
            else -> Row("Galaxy Watch", Level.OK, "Connected: ${nodes.joinToString { it.displayName }}")
        }

        // AI.
        val nanoRow = when (nano.state.value) {
            GeminiNano.State.READY -> Row("Gemini Nano", Level.OK, "Ready on this phone")
            GeminiNano.State.DOWNLOADING -> Row("Gemini Nano", Level.WARN, "Downloading")
            GeminiNano.State.UNAVAILABLE -> Row("Gemini Nano", Level.OFF, "Not supported here")
            else -> Row("Gemini Nano", Level.WARN, "Not ready yet")
        }
        val cloud = CloudBrain.Provider.entries.filter { brain.hasKey(it) }.map { p ->
            when {
                brain.resting(p) -> Row(p.label, Level.WARN, "Resting after a recent failure (free limit or timeout); others are used meanwhile", "connections")
                brain.lastGood == p -> Row(p.label, Level.OK, "Answered last", "connections")
                else -> Row(p.label, Level.OK, "Key saved", "connections")
            }
        }.ifEmpty { listOf(Row("Cloud AI", Level.OFF, "No keys. Add a free Gemini, NVIDIA or OpenRouter key.", "connections")) }
        val offline = local.installed().map { local.label(it) }
        val offlineRow = Row("Offline models", if (offline.isEmpty()) Level.OFF else Level.OK, offline.joinToString().ifBlank { "None downloaded" }, "connections")
        val agentRow = when {
            agent.serviceOn() -> Row("Phone control", Level.OK, "On" + if (agent.mode.value) " · listening for tasks" else "", "settings?section=assistant")
            agent.restricted() -> Row("Phone control", Level.BAD, "Blocked by Android: App info → ⋮ → Allow restricted settings", "settings?section=assistant")
            else -> Row("Phone control", Level.OFF, "Off", "settings?section=assistant")
        }
        val wake = Row("Wake word", if (WakeControl.running.value) Level.OK else Level.OFF, if (WakeControl.running.value) "Listening for the wake word" else "Off", "settings?section=assistant")

        // Your data.
        val s = settings.current()
        val backup = when {
            !s.backupEnabled -> Row("Google Drive backup", Level.OFF, "Off", "backup")
            s.lastBackupAt == null -> Row("Google Drive backup", Level.WARN, "On, but no backup yet", "backup")
            now - s.lastBackupAt > 3 * 86_400_000L -> Row("Google Drive backup", Level.WARN, "Last backup ${ago(s.lastBackupAt)}", "backup")
            else -> Row("Google Drive backup", Level.OK, "Last backup ${ago(s.lastBackupAt)}", "backup")
        }
        val unparsed = db.unparsed().observeCount().first()
        val toCheck = review.items.value.size
        val queue = when {
            toCheck > 0 -> Row("Payments to check", Level.WARN, "$toCheck ${if (toCheck == 1) "message" else "messages"} looked like payments but weren't clear enough to add", "review_queue")
            else -> Row("Payments to check", Level.OK, "Nothing waiting", "review_queue")
        }
        val unparsedRow = Row("Not parsed", if (unparsed > 0) Level.WARN else Level.OK, if (unparsed > 0) "$unparsed bank messages Friday couldn't read" else "None", "unparsed")

        val (evDay, evWaiting) = runCatching { bus.stats() }.getOrDefault(0 to 0)
        val eventsRow = Row("Events", if (evWaiting > 0) Level.WARN else Level.OK,
            if (evDay == 0) "Nothing happened in the last day" else "$evDay in the last day (payments, bills, sleep, devices)" + if (evWaiting > 0) " · $evWaiting waiting to be handled" else " · all handled")
        val chatsRow = if (!chats.enabled) Row("Chat memory", Level.OFF, "Off", "settings?section=assistant")
            else Row("Chat memory", Level.OK, "${chats.count()} messages kept on this phone", "settings?section=assistant")
        sections.value = listOf(
            Section("Money and data", listOfNotNull(smsRow.takeIf { app.openfriday.core.Edition.FULL }, gm, smallRow, queue, unparsedRow, priceRow)),
            Section("Home, health and watch", listOf(st, hcRow, watch)),
            Section("Assistant", listOf(nanoRow) + cloud + listOfNotNull(offlineRow, agentRow.takeIf { app.openfriday.core.Edition.FULL }, wake)),
            Section("Your data", listOf(backup, eventsRow, chatsRow)),
        )
    }
}

/** Short spoken-style durations for the health page. */
object ConnectionTimes {
    fun span(ms: Long): String {
        val m = ms / 60_000
        return when { m < 1 -> "under a minute"; m < 60 -> "$m min"; m < 48 * 60 -> "${m / 60} h"; else -> "${m / 1440} days" }
    }
    fun ago(ms: Long): String = if (ms < 60_000) "just now" else "${span(ms)} ago"
}

@Composable
fun ConnectionHealthScreen(nav: NavController, vm: ConnectionHealthViewModel = hiltViewModel()) {
    val sections by vm.sections.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    Page("Connection health", nav, actions = { IconButton(onClick = { vm.refresh() }) { Icon(Icons.Outlined.Refresh, "Check again") } }) {
        val bad = sections.flatMap { it.rows }.count { it.level == ConnectionHealthViewModel.Level.BAD }
        val warn = sections.flatMap { it.rows }.count { it.level == ConnectionHealthViewModel.Level.WARN }
        item {
            Text(
                when { sections.isEmpty() -> "Checking…"; bad > 0 -> "$bad ${if (bad == 1) "thing needs" else "things need"} fixing"; warn > 0 -> "Working, with $warn to keep an eye on"; else -> "Everything is working" },
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        sections.forEach { sec ->
            item {
                Group(sec.title) {
                    sec.rows.forEachIndexed { i, r ->
                        if (i > 0) GroupDivider()
                        Row(
                            Modifier.fillMaxWidth().then(if (r.route != null) Modifier.clickable { nav.navigate(r.route) } else Modifier).padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(10.dp).background(dot(r.level), CircleShape))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.name, style = MaterialTheme.typography.bodyLarge)
                                Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun dot(l: ConnectionHealthViewModel.Level) = when (l) {
    ConnectionHealthViewModel.Level.OK -> Color(0xFF34C759)
    ConnectionHealthViewModel.Level.WARN -> Color(0xFFFFB347)
    ConnectionHealthViewModel.Level.BAD -> Color(0xFFFF453A)
    ConnectionHealthViewModel.Level.OFF -> Color(0xFF8E8E93)
}
