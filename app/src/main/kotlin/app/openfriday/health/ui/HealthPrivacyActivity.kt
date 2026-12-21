package app.openfriday.health.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openfriday.ui.theme.OpenfridayTheme

/** Shown by Health Connect when the user asks why Openfriday wants health access. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            OpenfridayTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("How Openfriday uses health data", style = MaterialTheme.typography.headlineSmall)
                        Text("Openfriday reads activity, sleep, heart, body and vitals from Health Connect to show daily summaries, trends, your morning brief and your watch tiles.")
                        Text("It keeps only daily summaries in its own encrypted database on this phone. Raw readings stay in Health Connect.")
                        Text("It writes only the water and weight you log in Openfriday.")
                        Text("Health data is never sent to any server. Encrypted backups to your own Google Drive include the daily summaries.")
                        Text("You can turn access off any time in Settings > Health Connect > App permissions.")
                        TextButton(onClick = { finish() }) { Text("Close") }
                    }
                }
            }
        }
    }
}
