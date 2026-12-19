package app.openfriday.life

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mic
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlassButton as FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.navigation.NavController
import app.openfriday.R
import app.openfriday.assistant.Journal
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.SecureStore
import app.openfriday.ui.MainActivity
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/** Voice journal: short spoken notes, encrypted on the phone, summed up each week without any AI. */
@Singleton
class JournalStore @Inject constructor(private val store: SecureStore) {
    @Serializable data class Entry(val id: Long, val at: Long, val text: String)

    private val _entries = MutableStateFlow(store.list(KEY, Entry.serializer()).sortedByDescending { it.at })
    val entries: StateFlow<List<Entry>> = _entries

    fun add(text: String): Entry {
        val e = Entry(System.currentTimeMillis(), System.currentTimeMillis(), text.trim().replaceFirstChar(Char::uppercase))
        _entries.value = store.update(KEY, Entry.serializer()) { it + e }.sortedByDescending { it.at }
        return e
    }

    fun delete(e: Entry) { _entries.value = store.update(KEY, Entry.serializer()) { l -> l.filter { it.id != e.id } }.sortedByDescending { it.at } }

    /** Monday to today. */
    fun thisWeek(today: LocalDate = LocalDate.now()): Journal.Week? {
        val start = today.with(DayOfWeek.MONDAY)
        val zone = ZoneId.systemDefault()
        return Journal.week(_entries.value.map { Journal.Note(Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate(), it.text) }.filter { it.date >= start }.reversed())
    }

    fun wroteToday(): Boolean {
        val zone = ZoneId.systemDefault()
        return _entries.value.any { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == LocalDate.now(zone) }
    }

    private companion object { const val KEY = "voice_journal" }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface JournalEntryPoint { fun journal(): JournalStore }

/** Nightly nudge to say a few words; on Sundays it carries the week's summary instead. */
object JournalPrompt {
    private fun prefs(c: Context) = c.getSharedPreferences("journal", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("prompt", false)
    fun set(c: Context, on: Boolean) { prefs(c).edit().putBoolean("prompt", on).apply(); schedule(c) }

    private fun pending(c: Context) = PendingIntent.getBroadcast(c, 65_000, Intent(c, JournalPromptReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        am.cancel(pending(c))
        if (!enabled(c)) return
        val now = LocalDateTime.now()
        var at = now.toLocalDate().atTime(21, 30)
        if (!at.isAfter(now)) at = at.plusDays(1)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pending(c))
    }
}

class JournalPromptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        JournalPrompt.schedule(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val journal = EntryPointAccessors.fromApplication(context, JournalEntryPoint::class.java).journal()
        val sunday = LocalDate.now().dayOfWeek == DayOfWeek.SUNDAY
        val week = journal.thisWeek()
        if (journal.wroteToday() && !(sunday && week != null)) return
        val (title, text) = if (sunday && week != null) "Your week in the journal" to Journal.spoken(week)
            else "How was today?" to "Say a few words for your journal. Tap and speak, or say \"Friday, journal …\"."
        val open = PendingIntent.getActivity(context, 65_001,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "journal").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, Notifier.channelId(context, Notifier.Channel.REMINDERS))
            .setSmallIcon(R.drawable.ic_stat_friday).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).build()
        NotificationManagerCompat.from(context).notify(65_002, n)
    }
}

@HiltViewModel
class JournalViewModel @Inject constructor(val store: JournalStore) : ViewModel()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalScreen(nav: NavController, vm: JournalViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val entries by vm.store.entries.collectAsState()
    val week = remember(entries) { vm.store.thisWeek() }
    var draft by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf(JournalPrompt.enabled(context)) }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { draft = (draft + " " + it).trim() }
    }
    val zone = ZoneId.systemDefault()
    val fmt = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")

    Scaffold(topBar = {
        TopAppBar(title = { Text("Journal") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "This week", color = TileColors.Purple, art = Icons.Outlined.AutoStories) {
                    Text(week?.let { Journal.spoken(it) } ?: "No notes yet this week. Tap the mic and say how your day went.")
                    week?.hard?.let { Text("A low point: \"$it\"", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
                }
            }
            item {
                OutlinedTextField(draft, { draft = it }, label = { Text("Today's note") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        runCatching {
                            speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                                .putExtra(RecognizerIntent.EXTRA_PROMPT, "How was your day?"))
                        }
                    }, modifier = Modifier.weight(1f)) { Icon(Icons.Outlined.Mic, null); Text("  Speak") }
                    Button(onClick = { if (draft.isNotBlank()) { vm.store.add(draft); draft = "" } }, enabled = draft.isNotBlank(), modifier = Modifier.weight(1f)) { Text("Save") }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Nightly nudge at 9:30 PM")
                        Text("Skipped if you already wrote. Sundays bring the week's summary.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(prompt, { prompt = it; JournalPrompt.set(context, it) })
                }
            }
            items(entries.take(60), key = { it.id }) { e ->
                Tile(Modifier.fillMaxWidth()) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text(Instant.ofEpochMilli(e.at).atZone(zone).format(fmt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(e.text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Normal)
                        }
                        IconButton(onClick = { vm.store.delete(e) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
            item { Text("Notes stay encrypted on this phone and are never sent to any AI.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
