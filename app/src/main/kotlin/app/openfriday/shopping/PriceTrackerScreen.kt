package app.openfriday.shopping

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.ScreenAsk
import app.openfriday.finance.ItemPrices
import app.openfriday.finance.ItemPrices.Advice
import app.openfriday.finance.PriceMove
import app.openfriday.finance.ShopPages
import app.openfriday.portfolio.ui.DateField
import app.openfriday.portfolio.ui.NumberField
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.portfolio.ui.paiseToRupeesText
import app.openfriday.portfolio.ui.rupeesToPaise
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.GlassButton
import app.openfriday.ui.common.GlossyButton
import app.openfriday.ui.common.GlossyFilterChip
import app.openfriday.ui.common.GlossySwitch
import app.openfriday.ui.common.KeyValue
import app.openfriday.ui.common.LocalHideAmounts
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.PillTextButton
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class PriceTrackerViewModel @Inject constructor(val tracker: PriceTracker, private val screen: ScreenAsk) : ViewModel() {
    val checking = MutableStateFlow(false)

    fun check(id: Long? = null) = viewModelScope.launch {
        if (checking.value) return@launch
        checking.value = true
        try { tracker.check(id, force = true) } finally { checking.value = false }
    }

    /** Tracks [name] and, with a link, adds the shop and reads it if that is allowed. Returns the item. */
    fun add(name: String, link: String, target: Long?): Long {
        val i = tracker.add(name, target)
        if (link.isNotBlank()) { tracker.addShop(i.id, "", link); check(i.id) }
        return i.id
    }

    suspend fun readScreenshot(uri: Uri): ShopPages.ScreenPrice? = runCatching { ShopPages.readScreen(screen.textOf(uri)) }.getOrNull()
}

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun validLink(s: String) = ShopPages.host(s) != null && s.trim().startsWith("https://", true)

private fun look(a: Advice): Pair<Color, ImageVector> = when (a) {
    Advice.BUY -> TileColors.Green to Icons.Outlined.CheckCircle
    Advice.WAIT -> TileColors.Orange to Icons.Outlined.HourglassEmpty
    Advice.FAIR -> TileColors.Blue to Icons.Outlined.LocalOffer
    else -> TileColors.Indigo to Icons.Outlined.ShowChart
}

/** Everything being tracked, each with its price now and whether to buy or wait. */
@Composable
fun PriceTrackerScreen(nav: NavController, vm: PriceTrackerViewModel = hiltViewModel()) {
    val items by vm.tracker.items.collectAsState()
    val checking by vm.checking.collectAsState()
    val shared by PriceTracker.shared.collectAsState()
    var adding by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var weekly by remember { mutableStateOf(vm.tracker.weeklyReminder) }
    val today = LocalDate.now()

    LaunchedEffect(shared) {
        shared?.let { s ->
            val (u, n) = ShopPages.shared(s)
            name = n.orEmpty(); link = u.orEmpty(); target = ""; adding = true
            PriceTracker.shared.value = null
        }
    }

    Page("Price tracker", nav, actions = {
        IconButton(onClick = { vm.check() }, enabled = !checking && items.any { i -> i.shops.any { it.auto } }) { Icon(Icons.Outlined.Refresh, "Check prices now") }
        IconButton(onClick = { name = ""; link = ""; target = ""; adding = true }) { Icon(Icons.Outlined.Add, "Track an item") }
    }) {
        if (checking) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (items.isEmpty()) item {
            EmptyState("Track any product by its exact model. Tap +, or open it in a shopping app and choose Share, then Track price.")
        }
        items(items, key = { it.id }) { i ->
            val v = ItemPrices.verdict(i.points(), i.targetPaise, today) { "" }
            val s = ItemPrices.stats(i.points(), today)
            val (color, icon) = look(v.advice)
            SectionCard(i.name, onClick = { nav.navigate("price_item/${i.id}") }) {
                s?.now?.let {
                    Text(money(it.paise), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Note("at ${it.shop}, ${LocalDate.parse(it.date.toString()).format(shortDay)}")
                }
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, Modifier.size(18.dp), tint = color)
                    Text(v.title, Modifier.padding(start = 6.dp).weight(1f), fontWeight = FontWeight.Medium)
                    s?.moves?.firstOrNull()?.let { MoveText(it) }
                }
            }
        }
        if (items.isNotEmpty()) item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Weekly reminder")
                        Note("For prices only you can check, such as Amazon and Flipkart.")
                    }
                    GlossySwitch(weekly, { weekly = it; vm.tracker.weeklyReminder = it })
                }
            }
        }
        item {
            Note("Friday checks once a day at shops that allow it. Amazon, Flipkart and Samsung don't allow automatic checks, so add those prices yourself or from a screenshot.")
        }
    }

    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Track an item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextFieldRow("Exact model", name) { name = it }
                TextFieldRow("Shop link (optional)", link) { link = it.trim() }
                NumberField("Target price ₹ (optional)", target, { target = it })
                if (link.isNotBlank()) Note(when {
                    !validLink(link) -> "Paste the full link, starting with https://"
                    ShopPages.mustCheckByHand(link) -> "${ShopPages.shopName(link)} doesn't allow automatic checks. You'll add its prices yourself."
                    else -> "Friday will try to read this page once a day."
                })
            }
        },
        confirmButton = {
            PillTextButton(enabled = name.isNotBlank() && (link.isBlank() || validLink(link)), onClick = {
                val id = vm.add(name, link, target.rupeesToPaise()?.takeIf { it > 0 })
                adding = false
                nav.navigate("price_item/$id")
            }) { Text("Track") }
        },
        dismissButton = { PillTextButton(onClick = { adding = false }) { Text("Cancel") } },
    )
}

/** An arrow, the percentage and the day a price moved. The arrow and sign say the direction, not only the colour. */
@Composable
private fun MoveText(m: PriceMove) {
    Icon(if (m.up) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, if (m.up) "Went up" else "Came down", Modifier.size(16.dp),
        tint = if (m.up) MaterialTheme.colorScheme.error else TileColors.Green)
    Text("%.1f%% on %s".format(kotlin.math.abs(m.percent), m.date.format(shortDay)), Modifier.padding(start = 2.dp), style = MaterialTheme.typography.bodySmall)
}

/** One item: buy or wait, the chart, when the price changed, and each shop with its offers. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PriceItemScreen(nav: NavController, id: Long, vm: PriceTrackerViewModel = hiltViewModel()) {
    val all by vm.tracker.items.collectAsState()
    val checking by vm.checking.collectAsState()
    val item = all.firstOrNull { it.id == id }
    val context = LocalContext.current
    val today = LocalDate.now()
    /** Shop to add a price for; 0 = a new shop. */
    var pricing by rememberSaveable { mutableStateOf<Long?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var addingShop by rememberSaveable { mutableStateOf(false) }
    var allMoves by rememberSaveable { mutableStateOf(false) }
    val hide = LocalHideAmounts.current

    if (item == null) { Page("Price tracker", nav) { item { EmptyState("This item is no longer tracked.") } }; return }

    val points = item.points()
    val stats = ItemPrices.stats(points, today)
    val verdict = ItemPrices.verdict(points, item.targetPaise, today) { if (hide) "₹•••" else vm.tracker.money(it) }

    Page("Price tracker", nav, actions = {
        IconButton(onClick = { vm.check(id) }, enabled = !checking && item.shops.any { it.auto }) { Icon(Icons.Outlined.Refresh, "Check prices now") }
        IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, "Edit item") }
        IconButton(onClick = { vm.tracker.delete(id); nav.popBackStack() }) { Icon(Icons.Outlined.Delete, "Stop tracking") }
    }) {
        if (checking) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { Text(item.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
        item {
            val (color, icon) = look(verdict.advice)
            Tile(Modifier.fillMaxWidth(), title = verdict.title, color = color, art = icon) {
                stats?.now?.let {
                    Text(money(it.paise), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                    Text("at ${it.shop}, checked ${if (it.date == today) "today" else it.date.format(shortDay)}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                }
                Text(verdict.why)
                item.targetPaise?.let { Text("Your target: ${money(it)}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item.bestWithOffer(today)?.let { (shop, offer, after) ->
            item {
                SectionCard("Best offer") {
                    Text("${money(after)} at ${shop.shop}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Note("After \"${offer.text}\". Check the card and conditions in the shop.")
                }
            }
        }
        if (stats != null) {
            item {
                SectionCard("Price history") {
                    PriceChart(ItemPrices.daily(points, today), item.targetPaise)
                    Spacer(Modifier.height(8.dp))
                    KeyValue("Lowest", "${money(stats.lowest.paise)} · ${stats.lowest.date.format(day)}")
                    KeyValue("Usual", money(stats.usual))
                    KeyValue("Highest", "${money(stats.highest.paise)} · ${stats.highest.date.format(day)}")
                }
            }
            item {
                SectionCard("When it changed") {
                    if (stats.moves.isEmpty()) Note("No change yet. Rises and falls show here with their dates.")
                    (if (allMoves) stats.moves else stats.moves.take(6)).forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${money(m.from)} to ${money(m.to)}", fontWeight = FontWeight.Medium)
                                Note("${m.shop}, ${m.date.format(day)}")
                            }
                            Icon(if (m.up) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, if (m.up) "Went up" else "Came down", Modifier.size(18.dp),
                                tint = if (m.up) MaterialTheme.colorScheme.error else TileColors.Green)
                            Text("%.1f%%".format(kotlin.math.abs(m.percent)), Modifier.padding(start = 2.dp))
                            IconButton(onClick = { vm.tracker.deletePrice(id, m.date, m.shop) }) { Icon(Icons.Outlined.Close, "Remove this price", Modifier.size(18.dp)) }
                        }
                    }
                    if (stats.moves.size > 6) PillTextButton(onClick = { allMoves = !allMoves }) { Text(if (allMoves) "Show fewer" else "Show all ${stats.moves.size}") }
                }
            }
        }
        item {
            SectionCard("Shops") {
                if (item.shops.isEmpty()) Note("Add a shop's link for this exact model, or just a price you saw.")
                item.shops.forEachIndexed { n, s ->
                    if (n > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    val last = item.last(s.id)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.shop, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        last?.let { Text(money(it.paise), fontWeight = FontWeight.SemiBold) }
                    }
                    Note(listOfNotNull(
                        last?.let { "Price from ${LocalDate.parse(it.date).format(day)}" } ?: "No price yet",
                        if (s.auto && s.problem == null) "checked daily" else if (!s.auto) "you add the price" else null,
                    ).joinToString(", "))
                    s.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    if (s.offers.isNotEmpty() && s.offersOn != null) {
                        s.offers.forEach { o -> Text("• ${o.text}", style = MaterialTheme.typography.bodyMedium) }
                        Note("Offers seen on ${LocalDate.parse(s.offersOn).format(shortDay)}")
                    }
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillTextButton(onClick = { pricing = s.id }) { Text("Add price") }
                        s.url?.let { u -> PillTextButton(onClick = { open(context, u) }) { Text("Open") } }
                        PillTextButton(onClick = { vm.tracker.deleteShop(id, s.id) }) { Text("Remove") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlossyButton(onClick = { addingShop = true }) { Text("Add shop link") }
                    GlassButton(onClick = { pricing = 0 }) { Text("Add a price") }
                }
            }
        }
        item {
            SectionCard("Look further") {
                Note("Friday's history starts the day you track an item. To fill in older prices, look them up and add the ones that matter with their dates.")
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(onClick = {
                        (item.shops.firstOrNull { it.url != null && ShopPages.mustCheckByHand(it.url) }?.url ?: item.name).let { copy ->
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Product", copy))
                        }
                        open(context, "https://pricehistory.app/")
                    }) { Text("Older prices") }
                    GlassButton(onClick = { open(context, "https://www.google.com/search?udm=28&q=" + Uri.encode(item.name)) }) { Text("Compare shops") }
                }
                Note("Older prices opens pricehistory.app (Amazon and Flipkart) with the product copied, ready to paste. Compare shops opens Google Shopping.", Modifier.padding(top = 8.dp))
            }
        }
    }

    pricing?.let { shopId -> AddPriceDialog(vm, item, shopId) { pricing = null } }

    if (addingShop) {
        var link by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addingShop = false },
            title = { Text("Add a shop") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("Link to this exact model", link) { t -> link = ShopPages.shared(t).first ?: t.trim() }
                    if (validLink(link)) Note(if (ShopPages.mustCheckByHand(link)) "${ShopPages.shopName(link)} doesn't allow automatic checks. You'll add its prices yourself."
                        else "${ShopPages.shopName(link)}: Friday will try to read this page once a day.")
                }
            },
            confirmButton = { PillTextButton(enabled = validLink(link), onClick = { vm.tracker.addShop(id, "", link); vm.check(id); addingShop = false }) { Text("Add") } },
            dismissButton = { PillTextButton(onClick = { addingShop = false }) { Text("Cancel") } },
        )
    }

    if (editing) {
        var name by rememberSaveable { mutableStateOf(item.name) }
        var target by rememberSaveable { mutableStateOf(item.targetPaise?.paiseToRupeesText().orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit item") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("Exact model", name) { name = it }
                    NumberField("Target price ₹ (optional)", target, { target = it })
                }
            },
            confirmButton = { PillTextButton(enabled = name.isNotBlank(), onClick = { vm.tracker.rename(id, name, target.rupeesToPaise()?.takeIf { it > 0 }); editing = false }) { Text("Save") } },
            dismissButton = { PillTextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

/** A price seen by the person: typed in or read from a screenshot on the phone, for today or a past day. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AddPriceDialog(vm: PriceTrackerViewModel, item: TrackedItem, startShop: Long, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var shopId by rememberSaveable { mutableStateOf(startShop) }
    var shop by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now()) }
    var offer by rememberSaveable { mutableStateOf("") }
    var off by rememberSaveable { mutableStateOf("") }
    var more by remember { mutableStateOf(emptyList<ShopOffer>()) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            message = "Reading the screenshot…"
            val r = vm.readScreenshot(uri)
            r?.paise?.let { price = it.paiseToRupeesText() }
            r?.offers?.firstOrNull()?.let { offer = it.text; off = it.offPaise?.paiseToRupeesText().orEmpty() }
            more = r?.offers.orEmpty().drop(1).map { ShopOffer(it.text, it.offPaise) }
            message = if (r?.paise != null) "Read from the screenshot. Check the price before you save it." else "Couldn't find the price in that picture. Type it in."
        }
    }
    val paise = price.rupeesToPaise()
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Add a price") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.shops.forEach { s -> GlossyFilterChip(shopId == s.id, { shopId = s.id }, label = { Text(s.shop) }) }
                    GlossyFilterChip(shopId == 0L, { shopId = 0 }, label = { Text("Other shop") })
                }
                if (shopId == 0L) TextFieldRow("Shop name", shop) { shop = it }
                GlassButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.fillMaxWidth()) { Text("Read from a screenshot") }
                message?.let { Note(it) }
                NumberField("Price ₹", price, { price = it })
                DateField("Date", date, { date = minOf(it, LocalDate.now()) }, Modifier.fillMaxWidth())
                if (date == LocalDate.now()) {
                    TextFieldRow("Offer (optional)", offer) { offer = it }
                    if (offer.isNotBlank()) NumberField("Offer takes off ₹ (if fixed)", off, { off = it })
                    if (more.isNotEmpty()) Note("Also saving: " + more.joinToString("; ") { it.text })
                }
            }
        },
        confirmButton = {
            PillTextButton(enabled = paise != null && paise > 0 && (shopId != 0L || shop.isNotBlank()), onClick = {
                val sid = if (shopId != 0L) shopId else vm.tracker.addShop(item.id, shop, null)
                val offers = if (date != LocalDate.now()) null else listOfNotNull(offer.trim().takeIf { it.isNotEmpty() }?.let { ShopOffer(it.take(100), off.rupeesToPaise()?.takeIf { p -> p > 0 }) }) + more
                vm.tracker.setPrice(item.id, sid, date, paise!!, offers)
                close()
            }) { Text("Save") }
        },
        dismissButton = { PillTextButton(onClick = close) { Text("Cancel") } },
    )
}

private fun open(context: Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { }
}

/** The best price per day as steps, because a price holds until it changes. Tap or drag to read a day. */
@Composable
private fun PriceChart(all: List<Pair<LocalDate, Long>>, target: Long?) {
    var months by rememberSaveable { mutableIntStateOf(3) }
    var picked by remember { mutableStateOf<LocalDate?>(null) }
    val from = if (months == 0) LocalDate.MIN else LocalDate.now().minusMonths(months.toLong())
    val data = all.filter { it.first >= from }.ifEmpty { all.takeLast(1) }
    if (data.isEmpty()) return
    val first = data.first().first; val span = java.time.temporal.ChronoUnit.DAYS.between(first, data.last().first).coerceAtLeast(1).toFloat()
    fun near(x: Float) = first.plusDays((x.coerceIn(0f, 1f) * span).toLong()).let { d -> data.lastOrNull { it.first <= d }?.first }
    val shown = picked?.let { p -> data.firstOrNull { it.first == p } }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1 to "1M", 3 to "3M", 12 to "1Y", 0 to "All").forEach { (m, l) -> GlossyFilterChip(months == m, { months = m; picked = null }, label = { Text(l) }) }
    }
    val min = data.minOf { it.second }; val max = data.maxOf { it.second }
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Text(shown?.let { "${money(it.second)} on ${it.first.format(day)}" } ?: if (data.size > 1) "Best price per day. Touch the chart to read a day." else "The line starts with the next price.",
        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = ink)
    Text(money(max), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = ink)
    val said = "Price chart from ${first.format(day)} to ${data.last().first.format(day)}, between ${money(min)} and ${money(max)}"
    Canvas(
        Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = said }
            .pointerInput(data) { detectTapGestures { picked = near(it.x / size.width) } }
            .pointerInput(data) { detectHorizontalDragGestures { c, _ -> picked = near(c.position.x / size.width) } },
    ) {
        val pad = 6.dp.toPx()
        fun x(d: LocalDate) = java.time.temporal.ChronoUnit.DAYS.between(first, d) / span * size.width
        fun y(p: Long) = if (max == min) size.height / 2 else pad + (max - p).toFloat() / (max - min) * (size.height - 2 * pad)
        listOf(pad, size.height - pad).forEach { drawLine(grid, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }
        if (target != null && target in min..max && max > min)
            drawLine(ink, Offset(0f, y(target)), Offset(size.width, y(target)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        val path = Path()
        data.forEachIndexed { i, (d, p) ->
            // Days without any known price leave a gap instead of a made-up line.
            if (i == 0 || data[i - 1].first.plusDays(1) != d) path.moveTo(x(d), y(p)) else { path.lineTo(x(d), y(data[i - 1].second)); path.lineTo(x(d), y(p)) }
        }
        drawPath(path, line, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        (shown ?: data.last()).let { (d, p) ->
            if (shown != null) drawLine(ink, Offset(x(d), 0f), Offset(x(d), size.height), 1.dp.toPx())
            drawCircle(line, 4.dp.toPx(), Offset(x(d).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx()), y(p)))
        }
    }
    Text(money(min), style = MaterialTheme.typography.labelSmall, color = ink)
    Row(Modifier.fillMaxWidth()) {
        Text(first.format(shortDay), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = ink)
        if (target != null && target in min..max && max > min) Text("- - your target", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = ink)
        Text(data.last().first.format(shortDay), style = MaterialTheme.typography.labelSmall, color = ink)
    }
}
