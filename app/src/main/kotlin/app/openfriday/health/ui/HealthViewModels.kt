package app.openfriday.health.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.ReminderEntity
import app.openfriday.health.Readiness
import app.openfriday.health.data.HealthConnectSource
import app.openfriday.health.data.HealthGoals
import app.openfriday.health.data.HealthPrefs
import app.openfriday.health.data.HealthRepository
import app.openfriday.health.reminders.ReminderScheduler
import app.openfriday.wear.WatchSync
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

private fun <T> kotlinx.coroutines.flow.Flow<T>.st(vm: ViewModel, init: T): StateFlow<T> =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), init)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class HealthViewModel @Inject constructor(
    private val repo: HealthRepository,
    val source: HealthConnectSource,
    private val prefs: HealthPrefs,
    private val dao: HealthDao,
    private val watch: WatchSync,
    private val evening: app.openfriday.brief.EveningBuilder,
) : ViewModel() {
    val weekly = MutableStateFlow<List<app.openfriday.health.WeeklySummary.Line>>(emptyList())
    fun loadWeekly() = viewModelScope.launch { weekly.value = runCatching { evening.weeklyHealth() }.getOrDefault(emptyList()) }
    enum class Access { CHECKING, UNAVAILABLE, NEEDS_UPDATE, NOT_GRANTED, GRANTED }

    val access = MutableStateFlow(Access.CHECKING)
    val backgroundGranted = MutableStateFlow(false)
    val rangeDays = MutableStateFlow(7)
    val days: StateFlow<List<HealthDailyEntity>> = rangeDays.flatMapLatest { repo.observeDays(maxOf(it, 14)) }.st(this, emptyList())
    val goals = prefs.goals.st(this, HealthGoals())
    val lastSync = prefs.lastSync.st(this, null)
    val workouts = dao.observeWorkouts(20).st(this, emptyList())
    val todayLogs = repo.observeTodayLogs().st(this, emptyList())
    val readiness = MutableStateFlow<Readiness.Result?>(null)
    val syncing = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    init { refreshAccess(syncAfter = true) }

    fun refreshAccess(syncAfter: Boolean) = viewModelScope.launch {
        access.value = when (source.availability()) {
            HealthConnectSource.Availability.UNAVAILABLE -> Access.UNAVAILABLE
            HealthConnectSource.Availability.NEEDS_UPDATE -> Access.NEEDS_UPDATE
            HealthConnectSource.Availability.AVAILABLE -> if (source.hasAnyRead()) Access.GRANTED else Access.NOT_GRANTED
        }
        if (access.value == Access.GRANTED) {
            backgroundGranted.value = runCatching { source.canReadInBackground() }.getOrDefault(false)
            if (syncAfter) sync(quiet = true)
        }
    }

    fun sync(quiet: Boolean = false) = viewModelScope.launch {
        syncing.value = true
        val r = repo.sync()
        syncing.value = false
        readiness.value = repo.readiness(repo.today())
        runCatching { watch.push() }
        if (!quiet || r is HealthRepository.SyncResult.Failed) message.value = when (r) {
            is HealthRepository.SyncResult.Done -> "Updated ${r.days} days and ${r.workouts} workouts."
            HealthRepository.SyncResult.NoPermission -> "Health Connect access is off."
            HealthRepository.SyncResult.Unavailable -> "Health Connect isn't available."
            is HealthRepository.SyncResult.Failed -> "Couldn't read Health Connect: ${r.message}"
        }
    }

    fun setRange(d: Int) { rangeDays.value = d }

    fun logWater(ml: Double) = viewModelScope.launch {
        val wrote = repo.logWater(ml)
        message.value = if (wrote) "Logged ${ml.toInt()} ml." else "Logged ${ml.toInt()} ml here (Health Connect write is off)."
        repo.sync()
    }

    fun logWeight(kg: Double) = viewModelScope.launch {
        val wrote = repo.logWeight(kg)
        message.value = if (wrote) "Weight saved to Health Connect." else "Weight saved here (Health Connect write is off)."
        repo.sync()
    }

    fun logMood(v: Int, note: String?) = viewModelScope.launch { repo.logMood(v, note); message.value = "Mood logged." }
    fun deleteLog(id: Long) = viewModelScope.launch { repo.deleteLog(id) }
    fun setGoals(g: HealthGoals) = viewModelScope.launch { prefs.setGoals(g); runCatching { watch.push() } }

    fun today(list: List<HealthDailyEntity>) = list.lastOrNull { it.date == LocalDate.now().toString() }
}

@HiltViewModel
class RemindersViewModel @Inject constructor(
    private val dao: HealthDao,
    private val scheduler: ReminderScheduler,
    private val water: app.openfriday.health.reminders.WaterReminders,
) : ViewModel() {
    val reminders = dao.observeReminders().st(this, emptyList())
    val waterConfig = kotlinx.coroutines.flow.MutableStateFlow(water.config())
    fun saveWater(c: app.openfriday.health.reminders.WaterReminders.Config) { water.save(c); waterConfig.value = c }

    fun save(r: ReminderEntity) = viewModelScope.launch {
        val id = if (r.id == 0L) dao.insertReminder(r) else { dao.updateReminder(r); r.id }
        scheduler.schedule(r.copy(id = id))
    }

    fun toggle(r: ReminderEntity) = save(r.copy(enabled = !r.enabled))

    fun delete(r: ReminderEntity) = viewModelScope.launch {
        scheduler.cancel(r.id)
        dao.deleteReminder(r.id)
        app.openfriday.ui.common.Undo.offer("Deleted ${r.title}") { dao.insertReminder(r); scheduler.schedule(r) }
    }
}
