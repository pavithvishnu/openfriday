package app.openfriday.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.openfriday.core.notify.Notifier
import app.openfriday.ui.common.Group
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface NotifierEntryPoint { fun notifier(): Notifier; fun evening(): app.openfriday.brief.EveningScheduler }

/** Pick a sound for each kind of notification; vibration and pop-up style live in the system screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationSoundsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val notifier = remember { EntryPointAccessors.fromApplication(context, NotifierEntryPoint::class.java).notifier() }
    var version by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<Notifier.Channel?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val c = picking ?: return@rememberLauncherForActivityResult
        if (r.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            val isDefault = uri == Settings.System.DEFAULT_NOTIFICATION_URI
            notifier.setSound(c, if (isDefault) null else uri, useDefault = isDefault)
            version++
        }
        picking = null
    }

    fun soundName(c: Notifier.Channel): String {
        val s = notifier.soundOf(c) ?: return "Phone default"
        if (s.isEmpty()) return "Silent"
        return runCatching { RingtoneManager.getRingtone(context, Uri.parse(s))?.getTitle(context) }.getOrNull() ?: "Custom sound"
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Notification sounds") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Text("Tap a kind of notification to pick its sound. Use the sliders for vibration and pop-up style.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Group {
                Notifier.Channel.entries.forEach { c ->
                    val name = remember(version) { soundName(c) }
                    ListItem(
                        modifier = Modifier.clickable {
                            picking = c
                            val current = notifier.soundOf(c)
                            picker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, c.title)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_NOTIFICATION_URI)
                                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                    when { current == null -> Settings.System.DEFAULT_NOTIFICATION_URI; current.isEmpty() -> null; else -> Uri.parse(current) }))
                        },
                        headlineContent = { Text(c.title) },
                        supportingContent = { Text(name) },
                        trailingContent = {
                            Row {
                                IconButton(onClick = { notifier.test(c) }) { Icon(Icons.Outlined.PlayArrow, "Test ${c.title}") }
                                IconButton(onClick = {
                                    context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        .putExtra(Settings.EXTRA_CHANNEL_ID, Notifier.channelId(context, c)))
                                }) { Icon(Icons.Outlined.Tune, "Vibration and style for ${c.title}") }
                            }
                        },
                    )
                }
            }
        }
    }
}
