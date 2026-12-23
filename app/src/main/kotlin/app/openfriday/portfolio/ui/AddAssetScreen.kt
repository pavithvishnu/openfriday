package app.openfriday.portfolio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.db.LiabilityEntity
import app.openfriday.core.db.PRICE_SCALE
import app.openfriday.finance.AssetClass
import app.openfriday.finance.Deposits
import app.openfriday.finance.Loans
import app.openfriday.finance.PriceFeeds
import app.openfriday.ui.common.money
import java.time.LocalDate

private enum class Form { MARKET_FUND, MARKET_STOCK, DEPOSIT, BALANCE, GOLD, CRYPTO, MANUAL, LOAN }

private fun formOf(c: AssetClass?): Form = when (c) {
    null -> Form.LOAN
    AssetClass.MUTUAL_FUND, AssetClass.DEBT_FUND -> Form.MARKET_FUND
    AssetClass.STOCK, AssetClass.ETF, AssetClass.US_STOCK, AssetClass.SGB -> Form.MARKET_STOCK
    AssetClass.FD, AssetClass.RD -> Form.DEPOSIT
    AssetClass.EPF, AssetClass.PPF -> Form.BALANCE
    AssetClass.GOLD, AssetClass.DIGITAL_GOLD -> Form.GOLD
    AssetClass.CRYPTO -> Form.CRYPTO
    else -> Form.MANUAL
}

/** Add or edit any asset, or add a loan (class = null). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddAssetScreen(nav: NavController, vm: AddAssetViewModel = hiltViewModel()) {
    val existing by vm.existing.collectAsState()
    val goals by vm.goals.collectAsState()
    val editing = vm.editId != 0L

    var clsName by rememberSaveable { mutableStateOf<String?>(if (vm.startAsLoan) null else AssetClass.FD.name) }
    var name by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") } // ISIN, NSE symbol or coin
    var units by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") } // invested / principal / balance / value
    var current by rememberSaveable { mutableStateOf("") } // current value for manual assets
    var rate by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf<LocalDate?>(LocalDate.now()) }
    var end by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var tenure by rememberSaveable { mutableStateOf("") }
    var emi by rememberSaveable { mutableStateOf("") }
    var c80 by rememberSaveable { mutableStateOf(false) }
    var goalId by rememberSaveable { mutableStateOf<Long?>(null) }
    var fmv by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(existing) {
        val h = existing ?: return@LaunchedEffect
        if (loaded) return@LaunchedEffect
        clsName = h.assetClass; name = h.name
        code = when (formOf(AssetClass.valueOf(h.assetClass))) {
            Form.MARKET_FUND -> h.isin.orEmpty()
            Form.MARKET_STOCK, Form.CRYPTO -> h.symbol.orEmpty()
            else -> ""
        }
        units = if (h.units > 0) h.units.toString() else ""
        amount = (h.principalPaise ?: h.manualValuePaise?.takeIf { formOf(AssetClass.valueOf(h.assetClass)) == Form.BALANCE } ?: h.investedPaise).paiseToRupeesText()
        current = h.manualValuePaise?.paiseToRupeesText().orEmpty()
        rate = h.ratePct?.toString().orEmpty()
        start = (h.startDate ?: h.manualValueDate)?.let(LocalDate::parse)
        end = h.maturityDate?.let(LocalDate::parse)
        c80 = h.counts80c; goalId = h.goalId
        fmv = h.fmv2018_1e4?.let { "%.2f".format(it / PRICE_SCALE) }.orEmpty()
        loaded = true
    }

    val cls = clsName?.let { AssetClass.valueOf(it) }
    val form = formOf(cls)

    LaunchedEffect(clsName) {
        if (!editing && rate.isEmpty()) rate = when (cls) { AssetClass.EPF -> "8.25"; AssetClass.PPF -> "7.1"; else -> "" }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(if (editing) "Edit" else "Add") },
            navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!editing) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssetClass.entries.forEach { c -> FilterChip(clsName == c.name, { clsName = c.name }, label = { Text(c.label) }) }
                    FilterChip(clsName == null, { clsName = null }, label = { Text("Loan") })
                }
            }
            when (form) {
                Form.MARKET_FUND -> {
                    TextFieldRow("Fund name", name) { name = it }
                    TextFieldRow("ISIN (for daily NAV), e.g. INF209K01YY7", code) { code = it.uppercase().trim() }
                    NumberField("Units", units, { units = it })
                    NumberField("Amount invested (₹)", amount, { amount = it })
                    DateField("Bought on", start, { start = it })
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("ELSS (counts for 80C)", Modifier.weight(1f)); Switch(c80, { c80 = it }) }
                }
                Form.MARKET_STOCK -> {
                    TextFieldRow("Company or ETF name", name) { name = it }
                    if (cls == AssetClass.US_STOCK) {
                        TextFieldRow("US ticker, e.g. AAPL or VOO", code) { code = it.uppercase().trim() }
                        NumberField("Quantity (fractional is fine)", units, { units = it })
                        NumberField("Amount invested in rupees (₹)", amount, { amount = it })
                        Text("Prices come in dollars and are converted at today's rate.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        TextFieldRow("NSE symbol, e.g. RELIANCE (or ISIN)", code) { code = it.uppercase().trim() }
                        NumberField("Quantity", units, { units = it })
                        NumberField("Amount invested (₹)", amount, { amount = it })
                    }
                    DateField("Bought on", start, { start = it })
                    NumberField("Price on 31 Jan 2018, if bought before (₹, optional)", fmv, { fmv = it })
                }
                Form.DEPOSIT -> {
                    TextFieldRow("Bank, e.g. HDFC Bank FD", name) { name = it }
                    NumberField("Principal (₹)", amount, { amount = it })
                    NumberField("Interest rate (% a year)", rate, { rate = it })
                    DateField("Start", start, { start = it })
                    DateField("Maturity", end, { end = it })
                    val p = amount.rupeesToPaise(); val r = rate.toDoubleOrNull(); val s = start; val e = end
                    if (p != null && r != null && s != null && e != null && e.isAfter(s)) {
                        Text("Matures at about ${money(Deposits.maturityValue(p, r, s, e))} (quarterly compounding)",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Form.BALANCE -> {
                    TextFieldRow("Name", name.ifEmpty { cls?.label.orEmpty() }) { name = it }
                    NumberField("Balance (₹)", amount, { amount = it })
                    DateField("Balance as of", start, { start = it })
                    NumberField("Interest rate (% a year)", rate, { rate = it })
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Counts for 80C", Modifier.weight(1f)); Switch(c80, { c80 = it }) }
                    Text("Openfriday grows this balance at the rate until you update it from your passbook.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Form.GOLD -> {
                    TextFieldRow("Name, e.g. Jewellery or coins", name) { name = it }
                    NumberField("Grams (24K equivalent)", units, { units = it })
                    NumberField("Amount paid (₹)", amount, { amount = it })
                    DateField("Bought on", start, { start = it })
                    Text("Valued daily at the gold price per gram (international price, converted to rupees, plus import duty).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Form.CRYPTO -> {
                    TextFieldRow("Coin, e.g. BTC, ETH or a CoinGecko id", code) { code = it.trim() }
                    NumberField("Quantity", units, { units = it })
                    NumberField("Amount invested (₹)", amount, { amount = it })
                    DateField("Bought on", start, { start = it })
                }
                Form.MANUAL -> {
                    TextFieldRow("Name", name) { name = it }
                    NumberField("Current value (₹)", current, { current = it })
                    NumberField("Amount invested (₹)", amount, { amount = it })
                }
                Form.LOAN -> {
                    TextFieldRow("Loan name, e.g. Home loan", name) { name = it }
                    NumberField("Loan amount (₹)", amount, { amount = it })
                    NumberField("Interest rate (% a year)", rate, { rate = it })
                    NumberField("Tenure (months)", tenure, { tenure = it.filter(Char::isDigit) })
                    DateField("First EMI month", start, { start = it })
                    val p = amount.rupeesToPaise(); val r = rate.toDoubleOrNull(); val n = tenure.toIntOrNull()
                    if (p != null && r != null && n != null && emi.isEmpty()) Text("EMI about ${money(Loans.emi(p, r, n))}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    NumberField("EMI (₹, leave empty to calculate)", emi, { emi = it })
                }
            }
            if (form != Form.LOAN && goals.isNotEmpty()) {
                Text("Goal", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    goals.forEach { g -> FilterChip(goalId == g.id, { goalId = if (goalId == g.id) null else g.id }, label = { Text(g.name) }) }
                }
            }

            val valid = when (form) {
                Form.MARKET_FUND, Form.MARKET_STOCK -> name.isNotBlank() && units.toDoubleOrZero() > 0
                Form.DEPOSIT -> name.isNotBlank() && amount.rupeesToPaise() != null && rate.toDoubleOrNull() != null && start != null
                Form.BALANCE -> amount.rupeesToPaise() != null && rate.toDoubleOrNull() != null && start != null
                Form.GOLD -> units.toDoubleOrZero() > 0
                Form.CRYPTO -> code.isNotBlank() && units.toDoubleOrZero() > 0
                Form.MANUAL -> name.isNotBlank() && current.rupeesToPaise() != null
                Form.LOAN -> name.isNotBlank() && amount.rupeesToPaise() != null && rate.toDoubleOrNull() != null && tenure.toIntOrNull() != null && start != null
            }
            Button(enabled = valid, modifier = Modifier.fillMaxWidth(), onClick = {
                if (form == Form.LOAN) {
                    val p = amount.rupeesToPaise()!!; val r = rate.toDouble(); val n = tenure.toInt()
                    vm.saveLiability(LiabilityEntity(name = name.trim(), principalPaise = p, ratePct = r,
                        emiPaise = emi.rupeesToPaise() ?: Loans.emi(p, r, n), start = start.toString(), tenureMonths = n)) { nav.popBackStack() }
                    return@Button
                }
                val c = cls!!
                val u = units.toDoubleOrZero()
                val invested = amount.rupeesToPaise() ?: 0L
                val base = existing ?: HoldingEntity(assetClass = c.name, name = "")
                val h = when (form) {
                    Form.MARKET_FUND -> base.copy(name = name.trim(), isin = code.ifBlank { null }, symbol = code.ifBlank { null }, units = u,
                        investedPaise = invested, counts80c = c80)
                    Form.MARKET_STOCK -> {
                        val isIsin = code.matches(Regex("^IN[A-Z0-9]{10}$"))
                        val sym = code.ifBlank { null }?.let { if (c == AssetClass.US_STOCK) PriceFeeds.usSymbol(it) else PriceFeeds.nseSymbol(it) }
                        base.copy(name = name.trim(), isin = if (isIsin) code else base.isin, symbol = if (isIsin) base.symbol else sym,
                            units = u, investedPaise = invested, fmv2018_1e4 = fmv.toDoubleOrNull()?.let { Math.round(it * PRICE_SCALE) })
                    }
                    Form.DEPOSIT -> base.copy(name = name.trim(), principalPaise = invested, investedPaise = invested, ratePct = rate.toDouble(),
                        startDate = start.toString(), maturityDate = end?.toString(), units = 0.0)
                    Form.BALANCE -> base.copy(name = name.ifBlank { c.label }.trim(), manualValuePaise = invested, manualValueDate = start.toString(),
                        investedPaise = if (base.investedPaise > 0) base.investedPaise else invested, ratePct = rate.toDouble(), counts80c = c80)
                    Form.GOLD -> base.copy(name = name.ifBlank { c.label }.trim(), symbol = PriceFeeds.GOLD_SYMBOL, units = u, investedPaise = invested)
                    Form.CRYPTO -> base.copy(name = name.ifBlank { code.uppercase() }, symbol = PriceFeeds.coinGeckoId(code), units = u, investedPaise = invested)
                    Form.MANUAL -> base.copy(name = name.trim(), manualValuePaise = current.rupeesToPaise(), manualValueDate = LocalDate.now().toString(),
                        investedPaise = invested)
                    Form.LOAN -> error("handled above")
                }.copy(goalId = goalId, avgCost1e4 = if (u > 0 && invested > 0) Math.round(invested / 100.0 / u * PRICE_SCALE) else base.avgCost1e4)
                vm.save(h, if (form in setOf(Form.MARKET_FUND, Form.MARKET_STOCK, Form.GOLD, Form.CRYPTO)) start else null) { nav.popBackStack() }
            }) { Text("Save") }
        }
    }
}
