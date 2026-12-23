package app.openfriday.portfolio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.PRICE_SCALE
import app.openfriday.finance.Valuation
import app.openfriday.finance.defaultValuation
import app.openfriday.portfolio.data.priceKey
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.money
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HoldingScreen(nav: NavController, vm: HoldingViewModel = hiltViewModel()) {
    val v by vm.valued.collectAsState()
    val txns by vm.txns.collectAsState()
    val goals by vm.goals.collectAsState()
    val xirr by vm.xirr.collectAsState()
    var trade by remember { mutableStateOf<String?>(null) }
    var priceDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(v?.holding?.name ?: "", maxLines = 1) },
            navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                IconButton(onClick = { nav.navigate("addAsset?id=${vm.id}") }) { Icon(Icons.Outlined.Edit, "Edit") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
            },
        )
    }) { padding ->
        val h = v ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard(h.assetClass.label) {
                Text(money(h.value.valuePaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Invested ${money(h.value.investedPaise)}")
                    Text(signedMoney(h.value.gainPaise) + " (${pct(h.value.gainPct)})", color = gainColour(h.value.gainPaise))
                }
                h.value.dayChangePaise?.let { Text("Today ${signedMoney(it)}", color = gainColour(it)) }
                xirr?.let { Text("XIRR ${"%.1f".format(it * 100)}%") }
                if (h.price != null) Text("Price ₹${"%,.4f".format(h.price).trimEnd('0').trimEnd('.')}" + (h.priceDate?.let { " on $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val src = h.source
                Text("Source: ${src.short()}" + if (src.stale) " · may be out of date" else "",
                    style = MaterialTheme.typography.bodySmall, color = if (src.stale) androidx.compose.ui.graphics.Color(0xFFFFB347) else MaterialTheme.colorScheme.onSurfaceVariant)
                listOfNotNull(h.holding.isin?.let { "ISIN $it" }, h.holding.symbol?.takeIf { it != h.holding.isin }, h.holding.folioOrDemat?.let { "Folio $it" })
                    .takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                h.holding.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            if (h.assetClass.defaultValuation() == Valuation.MARKET) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { trade = "BUY" }) { Text("Buy") }
                    OutlinedButton(onClick = { trade = "SELL" }, enabled = h.holding.units > 0) { Text("Sell") }
                    OutlinedButton(onClick = { priceDialog = true }) { Text("Set price") }
                }
            }
            if (goals.isNotEmpty()) {
                Text("Goal", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    goals.forEach { g ->
                        FilterChip(h.holding.goalId == g.id, { vm.save(h.holding.copy(goalId = if (h.holding.goalId == g.id) null else g.id)) }, label = { Text(g.name) })
                    }
                }
            }
            if (txns.isNotEmpty()) {
                Text("Transactions", style = MaterialTheme.typography.titleMedium)
                txns.forEach { t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(t.date, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(t.type.lowercase().replace('_', ' '), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text("%.3f".format(t.units), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(money(t.amountPaise), style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    trade?.let { type ->
        var units by remember { mutableStateOf("") }
        var price by remember { mutableStateOf(v?.price?.let { "%.2f".format(it) } ?: "") }
        var date by remember { mutableStateOf(LocalDate.now()) }
        AlertDialog(
            onDismissRequest = { trade = null },
            title = { Text(if (type == "BUY") "Record a buy" else "Record a sale") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Units", units, { units = it })
                    NumberField("Price per unit (₹)", price, { price = it })
                    DateField("Date", date, { date = it })
                }
            },
            confirmButton = {
                TextButton(enabled = units.toDoubleOrZero() > 0 && price.toDoubleOrZero() > 0, onClick = {
                    vm.trade(type, units.toDoubleOrZero(), price.toDoubleOrZero(), date); trade = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { trade = null }) { Text("Cancel") } },
        )
    }
    if (priceDialog) {
        var price by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { priceDialog = false },
            title = { Text("Set today's price") },
            text = { NumberField("Price per unit (₹)", price, { price = it }) },
            confirmButton = {
                TextButton(enabled = price.toDoubleOrZero() > 0, onClick = {
                    val h = v!!.holding
                    val key = h.priceKey()
                    if (key != null) vm.setManualPrice(key, price.toDoubleOrZero())
                    else vm.save(h.copy(manualPrice1e4 = Math.round(price.toDoubleOrZero() * PRICE_SCALE)))
                    priceDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { priceDialog = false }) { Text("Cancel") } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this holding and its transactions?") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete { nav.popBackStack() } }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
