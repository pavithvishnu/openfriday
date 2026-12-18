package app.openfriday.assistant

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicInteger

/** What Friday is doing outside the conversation itself, for the orb: running a tool or driving an app. */
object FridayStatus {
    private val jobs = AtomicInteger(0)
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working

    /** Marks Friday as working while [block] runs (nested calls are counted). */
    suspend fun <T> busy(block: suspend () -> T): T {
        _working.value = jobs.incrementAndGet() > 0
        try { return block() } finally { _working.value = jobs.decrementAndGet() > 0 }
    }

    fun start() { _working.value = jobs.incrementAndGet() > 0 }
    fun stop() { _working.value = jobs.updateAndGet { maxOf(0, it - 1) } > 0 }
}
