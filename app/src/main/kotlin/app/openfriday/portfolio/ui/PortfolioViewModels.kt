package app.openfriday.portfolio.ui

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.core.db.GoalEntity
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.db.LiabilityEntity
import app.openfriday.core.db.PortfolioDao
import app.openfriday.core.db.PriceAlertEntity
import app.openfriday.finance.Allocation
import app.openfriday.finance.Bucket
import app.openfriday.finance.CapitalGains
import app.openfriday.finance.SipTracker
import app.openfriday.portfolio.data.PortfolioRepository
import app.openfriday.portfolio.data.PortfolioState
import app.openfriday.portfolio.importer.PortfolioImporter
import app.openfriday.portfolio.prices.PriceRefresher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

private fun <T> kotlinx.coroutines.flow.Flow<T>.st(vm: ViewModel, init: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), init)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class InvestViewModel @Inject constructor(
    private val repo: PortfolioRepository,
    private val refresher: PriceRefresher,
    private val dao: PortfolioDao,
    private val prefs: InvestPrefs,
    private val epf: app.openfriday.portfolio.data.EpfSync,
) : ViewModel() {
    val state = repo.observeState().st(this, PortfolioState(emptyList(), emptyList()))
    val history = dao.observeSnapshots().st(this, emptyList())
    val target = prefs.target.st(this, Allocation.defaultTarget)
    val allocation = combine(state, prefs.target) { s, t -> Allocation.compute(s.byBucket, t) }.st(this, emptyList())
    val xirr = state.mapLatest { s -> if (s.holdings.isEmpty()) null else repo.xirr(null, s.assetsPaise) }.st(this, null)
    val sips = dao.observeAllTxns().map { txns ->
        SipTracker.detect(txns.filter { it.type == "SIP" || it.type == "BUY" }.map { SipTracker.Purchase(it.holdingId, LocalDate.parse(it.date), it.amountPaise) }, LocalDate.now())
    }.st(this, emptyList())
    val refreshing = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { runCatching { epf.scanOnce() } }
        // Refresh on open when the newest price is older than today.
        viewModelScope.launch {
            val newest = dao.allPrices().maxOfOrNull { it.date }
            if (dao.allHoldings().isNotEmpty() && (newest == null || newest < LocalDate.now().minusDays(1).toString())) refresh()
        }
    }

    fun refresh() = viewModelScope.launch {
        refreshing.value = true
        val r = runCatching { refresher.refresh() }
        refreshing.value = false
        message.value = r.fold(
            { if (it.failed.isEmpty()) "Prices updated." else "Updated ${it.updated}; couldn't get ${it.failed.take(4).joinToString()}." },
            { "Couldn't refresh prices: ${it.message}" },
        )
    }

    fun setTarget(t: Map<Bucket, Double>) = viewModelScope.launch { prefs.setTarget(t) }
}

@HiltViewModel
class HoldingViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: PortfolioRepository,
    dao: PortfolioDao,
) : ViewModel() {
    val id: Long = savedState.get<Long>("id") ?: 0L
    val valued = repo.observeState().map { s -> s.holdings.firstOrNull { it.holding.id == id } }.st(this, null)
    val txns = dao.observeTxns(id).st(this, emptyList())
    val goals = dao.observeGoals().st(this, emptyList())
    val xirr = MutableStateFlow<Double?>(null)

    init {
        viewModelScope.launch {
            valued.collect { v -> if (v != null) xirr.value = repo.xirr(id, v.value.valuePaise) }
        }
    }

    fun trade(type: String, units: Double, price: Double, date: LocalDate) = viewModelScope.launch { repo.addTrade(id, type, units, price, date) }
    fun setManualPrice(key: String, price: Double) = viewModelScope.launch { repo.setManualPrice(key, price) }
    fun save(h: HoldingEntity) = viewModelScope.launch { repo.saveHolding(h) }
    fun delete(done: () -> Unit) = viewModelScope.launch { repo.deleteHolding(id); done() }
}

@HiltViewModel
class AddAssetViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: PortfolioRepository,
    private val dao: PortfolioDao,
) : ViewModel() {
    val editId: Long = savedState.get<Long>("id") ?: 0L
    val startAsLoan: Boolean = savedState.get<Boolean>("loan") ?: false
    val existing = MutableStateFlow<HoldingEntity?>(null)
    val goals = dao.observeGoals().st(this, emptyList())

    init {
        if (editId != 0L) viewModelScope.launch { existing.value = dao.holding(editId) }
    }

    fun save(h: HoldingEntity, buyDate: LocalDate?, done: () -> Unit) = viewModelScope.launch {
        val id = repo.saveHolding(h)
        if (editId == 0L && h.units > 0 && h.investedPaise > 0 && buyDate != null) {
            dao.insertTxn(app.openfriday.core.db.InvestmentTxnEntity(holdingId = id, type = "BUY", units = h.units, price1e4 = h.avgCost1e4,
                amountPaise = h.investedPaise, date = buyDate.toString()))
        }
        done()
    }

    fun saveLiability(l: LiabilityEntity, done: () -> Unit) = viewModelScope.launch { repo.saveLiability(l); done() }
}

@HiltViewModel
class ImportViewModel @Inject constructor(private val importer: PortfolioImporter, private val refresher: PriceRefresher) : ViewModel() {
    val busy = MutableStateFlow(false)
    val result = MutableStateFlow<String?>(null)
    val needsPassword = MutableStateFlow<Uri?>(null)

    fun import(uri: Uri, password: String? = null) = viewModelScope.launch {
        busy.value = true
        result.value = null
        runCatching { importer.importFile(uri, password) }
            .onSuccess {
                needsPassword.value = null
                result.value = "Imported: $it"
                runCatching { refresher.refresh() }
            }
            .onFailure {
                if (it is PortfolioImporter.PasswordNeeded) {
                    needsPassword.value = uri
                    if (password != null) result.value = "Wrong password. CAS PDFs usually use your PAN in capitals; NSDL/CDSL use PAN + date of birth."
                } else result.value = "Import failed: ${it.message}"
            }
        busy.value = false
    }
}

@HiltViewModel
class GoalsViewModel @Inject constructor(private val repo: PortfolioRepository, dao: PortfolioDao) : ViewModel() {
    val goals = dao.observeGoals().st(this, emptyList())
    val state = repo.observeState().st(this, PortfolioState(emptyList(), emptyList()))
    fun save(g: GoalEntity) = viewModelScope.launch { repo.saveGoal(g) }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteGoal(id) }
}

@HiltViewModel
class TaxViewModel @Inject constructor(private val repo: PortfolioRepository) : ViewModel() {
    data class Ui(val fy: Int, val summary: CapitalGains.FySummary, val gains: List<CapitalGains.Gain>, val names: Map<Long, String>, val sec80c: Long, val unrealisedLtcgPaise: Long)
    val fy = MutableStateFlow(CapitalGains.fyOf(LocalDate.now()))
    val ui = MutableStateFlow<Ui?>(null)

    init { load() }

    fun setFy(v: Int) { fy.value = v; load() }

    private fun load() = viewModelScope.launch {
        val (gains, classes) = repo.realisedGains()
        val state = repo.state()
        val names = state.holdings.associate { it.holding.id to it.holding.name }
        val f = fy.value
        // Unrealised long-term equity gains: a hint for using the yearly ₹1.25 lakh exemption.
        val unrealised = state.holdings.filter { it.assetClass.equityTax }.sumOf { maxOf(0L, it.value.gainPaise) }
        ui.value = Ui(f, CapitalGains.summary(f, gains, classes), gains.filter { CapitalGains.fyOf(it.saleDate) == f }, names, repo.section80c(f), unrealised)
    }
}

@HiltViewModel
class AlertsViewModel @Inject constructor(private val dao: PortfolioDao) : ViewModel() {
    val alerts = dao.observeAlerts().st(this, emptyList())
    fun add(a: PriceAlertEntity) = viewModelScope.launch { dao.insertAlert(a) }
    fun toggle(a: PriceAlertEntity) = viewModelScope.launch { dao.updateAlert(a.copy(enabled = !a.enabled)) }
    fun delete(id: Long) = viewModelScope.launch {
        val old = alerts.value.firstOrNull { it.id == id }
        dao.deleteAlert(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Alert deleted") { dao.insertAlert(old) }
    }
}

@HiltViewModel
class LiabilitiesViewModel @Inject constructor(private val repo: PortfolioRepository) : ViewModel() {
    val state = repo.observeState().st(this, PortfolioState(emptyList(), emptyList()))
    fun save(l: LiabilityEntity) = viewModelScope.launch { repo.saveLiability(l) }
    fun delete(id: Long) = viewModelScope.launch { repo.deleteLiability(id) }
}
