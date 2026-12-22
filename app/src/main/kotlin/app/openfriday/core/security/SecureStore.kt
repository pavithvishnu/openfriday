package app.openfriday.core.security

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Small lists kept as encrypted JSON (refunds, journal, meals, lab results, parcels, trips). */
@Singleton
class SecureStore @Inject constructor(private val keys: DatabaseKeyStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val locks = ConcurrentHashMap<String, Any>()

    /** A list that can't be read is set aside, not lost: see [DatabaseKeyStore.readable]. */
    fun <T> list(name: String, s: KSerializer<T>): List<T> =
        keys.readable(name) { json.decodeFromString(ListSerializer(s), it) } ?: emptyList()

    fun <T> save(name: String, s: KSerializer<T>, items: List<T>) =
        synchronized(lock(name)) { keys.saveSecret(name, json.encodeToString(ListSerializer(s), items)) }

    /** Reads, changes and saves in one step, so two changes at the same time can't undo each other. */
    fun <T> update(name: String, s: KSerializer<T>, f: (List<T>) -> List<T>): List<T> =
        synchronized(lock(name)) { f(list(name, s)).also { save(name, s, it) } }

    private fun lock(name: String) = locks.getOrPut(name) { Any() }
}
