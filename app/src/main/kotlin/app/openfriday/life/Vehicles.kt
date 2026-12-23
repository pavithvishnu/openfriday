package app.openfriday.life

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.RenewalEntity
import app.openfriday.core.security.SecureStore
import app.openfriday.portfolio.ui.DateField
import app.openfriday.portfolio.ui.NumberField
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.portfolio.ui.rupeesToPaise
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.KeyValue
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileRow
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.money
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossySwitch as Switch
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/** Vehicle log: fuel fills, services, insurance and PUC. Kept encrypted on the phone. */
@HiltViewModel
class VehiclesViewModel @Inject constructor(
    private val store: SecureStore,
    private val db: AppDatabase,
    private val renewals: Renewals,
) : ViewModel() {
    @Serializable data class Vehicle(val id: Long, val name: String, val number: String? = null)

    /** [kind] FUEL, SERVICE, INSURANCE, PUC, TOLL or OTHER. */
    @Serializable data class Entry(
        val id: Long, val vehicleId: Long, val kind: String, val date: String, val amountPaise: Long,
        val odometerKm: Int? = null, val litres: Double? = null, val fullTank: Boolean = true, val note: String? = null,
        val nextDue: String? = null, val txId: Long? = null,
    )

    data class Spend(val fuelThisMonth: Long, val fuelLastMonth: Long, val tollThisMonth: Long, val tollLastMonth: Long,
                     val unlogged: List<Unlogged>)
    data class Unlogged(val txId: Long, val name: String, val date: LocalDate, val amountPaise: Long, val toll: Boolean)

    val vehicles = MutableStateFlow(store.list(V, Vehicle.serializer()))
    val entries = MutableStateFlow(store.list(E, Entry.serializer()).sortedByDescending { it.date })
    val spend = MutableStateFlow<Spend?>(null)

    init { loadSpend() }

    private fun loadSpend() = viewModelScope.launch {
        val zone = ZoneId.systemDefault()
        val thisMonth = YearMonth.now()
        val from = thisMonth.minusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rows = db.transactions().rows(from, System.currentTimeMillis()).filter { it.direction == "DEBIT" }
        fun isToll(t: app.openfriday.core.db.TransactionRow) = listOfNotNull(t.merchantName, t.note, t.upiId).joinToString(" ").lowercase().let { "fastag" in it || "toll" in it || "netc" in it }
        fun isFuel(t: app.openfriday.core.db.TransactionRow) = t.categoryName == "Fuel"
        fun month(t: app.openfriday.core.db.TransactionRow) = YearMonth.from(Instant.ofEpochMilli(t.occurredAt).atZone(zone))
        val logged = entries.value.mapNotNull { it.txId }.toSet()
        spend.value = Spend(
            rows.filter { isFuel(it) && month(it) == thisMonth }.sumOf { it.amountPaise },
            rows.filter { isFuel(it) && month(it) != thisMonth }.sumOf { it.amountPaise },
            rows.filter { isToll(it) && month(it) == thisMonth }.sumOf { it.amountPaise },
            rows.filter { isToll(it) && month(it) != thisMonth }.sumOf { it.amountPaise },
            rows.filter { (isFuel(it) || isToll(it)) && it.id !in logged }.take(10).map {
                Unlogged(it.id, it.merchantName ?: it.note ?: "Payment", Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate(), it.amountPaise, isToll(it))
            },
        )
    }

    fun addVehicle(name: String, number: String?) {
        vehicles.value = store.update(V, Vehicle.serializer()) { it + Vehicle(System.currentTimeMillis(), name.trim(), number?.trim()?.uppercase()?.ifBlank { null }) }
    }

    fun deleteVehicle(id: Long) {
        val old = vehicles.value.firstOrNull { it.id == id }
        val log = entries.value.filter { it.vehicleId == id }
        vehicles.value = store.update(V, Vehicle.serializer()) { l -> l.filter { it.id != id } }
        entries.value = store.update(E, Entry.serializer()) { l -> l.filter { it.vehicleId != id } }.sortedByDescending { it.date }
        if (old != null) app.openfriday.ui.common.Undo.offer("Removed ${old.name}") {
            vehicles.value = store.update(V, Vehicle.serializer()) { it + old }
            entries.value = store.update(E, Entry.serializer()) { it + log }.sortedByDescending { it.date }
        }
    }

    fun add(e: Entry) = viewModelScope.launch {
        entries.value = store.update(E, Entry.serializer()) { it + e }.sortedByDescending { it.date }
        // Insurance, PUC and service dates go to Renewals, which already reminds 7, 3, 1 and 0 days before.
        val v = vehicles.value.firstOrNull { it.id == e.vehicleId }
        val kind = when (e.kind) { "INSURANCE" -> "INSURANCE"; "PUC" -> "PUC"; "SERVICE" -> "VEHICLE_SERVICE"; else -> null }
        if (kind != null && e.nextDue != null && v != null) {
            val title = "${v.name} " + when (e.kind) { "INSURANCE" -> "insurance"; "PUC" -> "PUC"; else -> "service" }
            renewals.save(RenewalEntity(title = title, kind = kind, dueDate = e.nextDue, amountPaise = if (e.kind == "INSURANCE") e.amountPaise else null, source = "VEHICLE"))
        }
        loadSpend()
    }

    fun delete(e: Entry) {
        entries.value = store.update(E, Entry.serializer()) { l -> l.filter { it.id != e.id } }.sortedByDescending { it.date }; loadSpend()
        app.openfriday.ui.common.Undo.offer("Entry deleted") { entries.value = store.update(E, Entry.serializer()) { it + e }.sortedByDescending { it.date }; loadSpend() }
    }

    /** km per litre between full-tank fills. */
    fun mileage(vehicleId: Long): Double? {
        val fills = entries.value.filter { it.vehicleId == vehicleId && it.kind == "FUEL" && it.odometerKm != null && it.litres != null }.sortedBy { it.odometerKm }
        val full = fills.withIndex().filter { it.value.fullTank }
        if (full.size < 2) return null
        val a = full[full.size - 2]; val b = full.last()
        val litres = fills.subList(a.index + 1, b.index + 1).sumOf { it.litres ?: 0.0 }
        val km = b.value.odometerKm!! - a.value.odometerKm!!
        return if (litres > 0 && km > 0) km / litres else null
    }

    private companion object { const val V = "vehicles"; const val E = "vehicle_log" }
}

private val kinds = listOf("FUEL" to "Fuel", "SERVICE" to "Service", "INSURANCE" to "Insurance", "PUC" to "PUC", "TOLL" to "FASTag", "OTHER" to "Other")

@Composable
fun VehiclesScreen(nav: NavController, vm: VehiclesViewModel = hiltViewModel()) {
    val vehicles by vm.vehicles.collectAsState()
    val entries by vm.entries.collectAsState()
    val spend by vm.spend.collectAsState()
    var addVehicle by rememberSaveable { mutableStateOf(false) }
    var addEntry by remember { mutableStateOf<VehiclesViewModel.Entry?>(null) }

    Page("Vehicles", nav, actions = { IconButton(onClick = { addVehicle = true }) { Icon(Icons.Outlined.Add, "Add vehicle") } }) {
        spend?.let { s ->
            item {
                TileRow {
                    Tile(Modifier.weight(1f), title = "Fuel", color = TileColors.Orange, art = Icons.Outlined.LocalGasStation) {
                        TileValue(money(s.fuelThisMonth), "this month · ${money(s.fuelLastMonth)} last", big = false)
                    }
                    Tile(Modifier.weight(1f), title = "FASTag and tolls", color = TileColors.Teal, art = Icons.Outlined.DirectionsCar) {
                        TileValue(money(s.tollThisMonth), "this month · ${money(s.tollLastMonth)} last", big = false)
                    }
                }
            }
            item { Note("From your bank alerts. A low FASTag balance still warns you from Renewals.") }
        }
        if (vehicles.isEmpty()) item { EmptyState("Add your car or bike with + to log fuel, services, insurance and PUC.") }
        items(vehicles, key = { it.id }) { v ->
            val mine = entries.filter { it.vehicleId == v.id }
            SectionCard(v.name + (v.number?.let { " · $it" } ?: "")) {
                vm.mileage(v.id)?.let { KeyValue("Mileage (last full tank)", "%.1f km/l".format(it), bold = true) }
                mine.filter { it.kind == "FUEL" }.takeIf { it.isNotEmpty() }?.let { f -> KeyValue("Fuel logged", money(f.sumOf { it.amountPaise }) + " · %.0f L".format(f.sumOf { it.litres ?: 0.0 })) }
                mine.lastOrNull { it.kind == "SERVICE" }?.let { KeyValue("Last service", it.date + (it.odometerKm?.let { k -> " · %,d km".format(k) } ?: "")) }
                mine.firstOrNull { it.kind == "INSURANCE" && it.nextDue != null }?.let { KeyValue("Insurance renews", it.nextDue!!) }
                mine.firstOrNull { it.kind == "PUC" && it.nextDue != null }?.let { KeyValue("PUC valid till", it.nextDue!!) }
                Spacer(Modifier.height(4.dp))
                mine.take(8).forEach { e ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${kinds.first { it.first == e.kind }.second} · ${money(e.amountPaise)}", fontWeight = FontWeight.Medium)
                            Note(listOfNotNull(e.date, e.odometerKm?.let { "%,d km".format(it) }, e.litres?.let { "%.1f L".format(it) }, e.note).joinToString(" · "))
                        }
                        IconButton(onClick = { vm.delete(e) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
                Row {
                    TextButton(onClick = { addEntry = VehiclesViewModel.Entry(0, v.id, "FUEL", LocalDate.now().toString(), 0) }) { Text("Log") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.deleteVehicle(v.id) }) { Text("Remove vehicle") }
                }
            }
        }
        val unlogged = spend?.unlogged.orEmpty()
        if (vehicles.isNotEmpty() && unlogged.isNotEmpty()) item {
            SectionCard("Fuel and toll payments to log") {
                unlogged.forEach { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(u.name, maxLines = 1); Note("${u.date} · ${money(u.amountPaise)}") }
                        TextButton(onClick = {
                            addEntry = VehiclesViewModel.Entry(0, vehicles.first().id, if (u.toll) "TOLL" else "FUEL", u.date.toString(), u.amountPaise, txId = u.txId)
                        }) { Text("Log") }
                    }
                }
            }
        }
    }

    if (addVehicle) {
        var name by rememberSaveable { mutableStateOf("") }
        var number by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addVehicle = false },
            title = { Text("Add a vehicle") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { TextFieldRow("Name (e.g. Creta)", name) { name = it }; TextFieldRow("Number (optional)", number) { number = it } } },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.addVehicle(name, number); addVehicle = false }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { addVehicle = false }) { Text("Cancel") } },
        )
    }

    addEntry?.let { start ->
        var e by remember(start) { mutableStateOf(start) }
        var amount by rememberSaveable(start) { mutableStateOf(if (start.amountPaise > 0) (start.amountPaise / 100).toString() else "") }
        var odo by rememberSaveable(start) { mutableStateOf("") }
        var litres by rememberSaveable(start) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addEntry = null },
            title = { Text("Log for ${vehicles.firstOrNull { it.id == e.vehicleId }?.name ?: "vehicle"}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    if (vehicles.size > 1) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        vehicles.forEach { v -> FilterChip(e.vehicleId == v.id, { e = e.copy(vehicleId = v.id) }, label = { Text(v.name) }) }
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        kinds.forEach { (k, l) -> FilterChip(e.kind == k, { e = e.copy(kind = k) }, label = { Text(l) }) }
                    }
                    DateField("Date", LocalDate.parse(e.date), { e = e.copy(date = it.toString()) }, Modifier.fillMaxWidth())
                    NumberField("Amount (₹)", amount, { amount = it })
                    if (e.kind in setOf("FUEL", "SERVICE")) NumberField("Odometer (km)", odo, { odo = it })
                    if (e.kind == "FUEL") {
                        NumberField("Litres", litres, { litres = it })
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("Filled the tank", Modifier.weight(1f)); Switch(e.fullTank, { e = e.copy(fullTank = it) }) }
                    }
                    if (e.kind in setOf("INSURANCE", "PUC", "SERVICE")) DateField(if (e.kind == "SERVICE") "Next service" else "Valid till",
                        e.nextDue?.let(LocalDate::parse), { e = e.copy(nextDue = it.toString()) }, Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = (amount.rupeesToPaise() ?: 0) > 0, onClick = {
                    vm.add(e.copy(id = System.currentTimeMillis(), amountPaise = amount.rupeesToPaise() ?: 0, odometerKm = odo.toDoubleOrNull()?.toInt(),
                        litres = litres.toDoubleOrNull()))
                    addEntry = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { addEntry = null }) { Text("Cancel") } },
        )
    }
}
