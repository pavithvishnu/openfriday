package app.openfriday.events

import android.util.Log
import app.openfriday.core.security.SecureStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Something that happened, as a typed event. Every event has a stable [id] built from what it is about
 * ("tx:123", "bill:4:1734567890000"), so the same thing seen twice is only handled once.
 */
@Serializable
sealed interface FridayEvent {
    val id: String
    val at: Long

    @Serializable @SerialName("tx")
    data class TransactionDetected(
        override val id: String, override val at: Long,
        val txId: Long, val amountPaise: Long, val debit: Boolean, val category: String?,
        /** Bulk imports (old SMS, Gmail history) are recorded but never nudge. */
        val quiet: Boolean = false,
    ) : FridayEvent

    @Serializable @SerialName("bill")
    data class BillDue(override val id: String, override val at: Long, val billId: Long, val name: String, val amountPaise: Long?, val dueAt: Long) : FridayEvent

    @Serializable @SerialName("sleep")
    data class SleepUpdated(override val id: String, override val at: Long, val date: String, val sleepMin: Int) : FridayEvent

    @Serializable @SerialName("device")
    data class DeviceStateChanged(override val id: String, override val at: Long, val deviceId: String, val name: String, val online: Boolean?, val state: String) : FridayEvent

    @Serializable @SerialName("reminder")
    data class ReminderDue(override val id: String, override val at: Long, val reminderId: Long, val kind: String) : FridayEvent

    @Serializable @SerialName("goal")
    data class GoalBehind(override val id: String, override val at: Long, val goalId: Long, val name: String, val behindPaise: Long, val monthlyPaise: Long?) : FridayEvent

    companion object {
        fun transaction(txId: Long, amountPaise: Long, debit: Boolean, category: String?, quiet: Boolean) =
            TransactionDetected("tx:$txId", System.currentTimeMillis(), txId, amountPaise, debit, category, quiet)
        fun bill(billId: Long, name: String, amountPaise: Long?, dueAt: Long) = BillDue("bill:$billId:$dueAt", System.currentTimeMillis(), billId, name, amountPaise, dueAt)
        fun sleep(date: String, sleepMin: Int) = SleepUpdated("sleep:$date:$sleepMin", System.currentTimeMillis(), date, sleepMin)
        fun device(deviceId: String, name: String, online: Boolean?, state: String) =
            System.currentTimeMillis().let { now -> DeviceStateChanged("device:$deviceId:$online:${state.hashCode()}:${now / 60_000}", now, deviceId, name, online, state) }
        fun goalBehind(goalId: Long, name: String, behindPaise: Long, monthlyPaise: Long?) =
            GoalBehind("goal:$goalId:${java.time.LocalDate.now()}", System.currentTimeMillis(), goalId, name, behindPaise, monthlyPaise)
        fun reminder(reminderId: Long, kind: String, firedAt: Long) = ReminderDue("reminder:$reminderId:${firedAt / 60_000}", firedAt, reminderId, kind)
    }
}

/** Reacts to events. [name] is stable: it records which events this handler has already finished. */
interface EventHandler {
    val name: String
    fun wants(e: FridayEvent): Boolean
    suspend fun handle(e: FridayEvent)
}

/**
 * Friday's internal event bus. Modules publish what happened; handlers react, instead of each module running
 * its own checks and notifications. Events are kept (encrypted, on the phone) until every interested handler has
 * finished them, so a reaction isn't lost if Android stops the app half-way: [replay] picks them up on the next start.
 */
@Singleton
class EventBus @Inject constructor(
    private val store: SecureStore,
    private val handlers: dagger.Lazy<Set<@JvmSuppressWildcards EventHandler>>,
) {
    @Serializable private data class Stored(val event: FridayEvent, val done: Set<String> = emptySet())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val _events = MutableSharedFlow<FridayEvent>(extraBufferCapacity = 32)
    /** Live events, for screens that want to refresh when something happens. */
    val events: SharedFlow<FridayEvent> = _events

    /** Records [e] and lets the handlers react, once per id: publishing the same event again does nothing. */
    fun publish(e: FridayEvent) {
        scope.launch {
            val fresh = lock.withLock {
                val all = load()
                if (all.any { it.event.id == e.id }) false
                else { save(all + Stored(e)); true }
            }
            if (!fresh) return@launch
            _events.tryEmit(e)
            dispatch(e, emptySet())
        }
    }

    /** Finishes events that some handler hadn't finished (the app was stopped), then forgets old ones. */
    fun replay() {
        scope.launch {
            val now = System.currentTimeMillis()
            val pending = lock.withLock { load() }
                .filter { now - it.event.at < REPLAY_MS }
                .filter { s -> handlers.get().any { h -> h.wants(s.event) && h.name !in s.done } }
            pending.forEach { dispatch(it.event, it.done) }
        }
    }

    /** Counts for the Connection health page: events in the last day, and how many still wait for a handler. */
    fun stats(): Pair<Int, Int> {
        val now = System.currentTimeMillis()
        val all = store.list(KEY, Stored.serializer())
        val day = all.filter { now - it.event.at < 86_400_000L }
        val waiting = day.count { s -> handlers.get().any { h -> h.wants(s.event) && h.name !in s.done } }
        return day.size to waiting
    }

    private suspend fun dispatch(e: FridayEvent, done: Set<String>) {
        for (h in handlers.get()) {
            if (h.name in done || !h.wants(e)) continue
            val ok = runCatching { h.handle(e) }.onFailure { Log.w(TAG, "${h.name} failed on ${e.id.substringBefore(':')}: ${it.message?.take(80)}") }.isSuccess
            if (ok) lock.withLock {
                save(load().map { s -> if (s.event.id == e.id) s.copy(done = s.done + h.name) else s })
            }
        }
    }

    /** The saved events, read from storage once (only used while holding [lock]). */
    private var cache: List<Stored>? = null
    private fun load(): List<Stored> = cache ?: store.list(KEY, Stored.serializer()).also { cache = it }

    private fun save(all: List<Stored>) {
        val now = System.currentTimeMillis()
        // Keep two weeks of events (ids stop repeats), at most 400.
        val kept = all.filter { now - it.event.at < KEEP_MS }.takeLast(400)
        cache = kept
        store.save(KEY, Stored.serializer(), kept)
    }

    private companion object {
        const val TAG = "EventBus"
        const val KEY = "event_log"
        const val KEEP_MS = 14 * 86_400_000L
        const val REPLAY_MS = 86_400_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EventHandlersModule {
    @Binds @IntoSet abstract fun money(h: MoneyEventHandler): EventHandler
    @Binds @IntoSet abstract fun sleep(h: SleepEventHandler): EventHandler
    @Binds @IntoSet abstract fun bills(h: BillEventHandler): EventHandler
    @Binds @IntoSet abstract fun devices(h: DeviceEventHandler): EventHandler
    @Binds @IntoSet abstract fun goals(h: GoalEventHandler): EventHandler
}
