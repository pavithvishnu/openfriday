package app.openfriday.core.security

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Small lists kept as Keystore-encrypted JSON (refunds, journal, meals, lab results, parcels, trips). */
@Singleton
class SecureStore @Inject constructor(private val keys: DatabaseKeyStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun <T> list(name: String, s: KSerializer<T>): List<T> =
        keys.secret(name)?.let { runCatching { json.decodeFromString(ListSerializer(s), it) }.getOrNull() } ?: emptyList()

    fun <T> save(name: String, s: KSerializer<T>, items: List<T>) = keys.saveSecret(name, json.encodeToString(ListSerializer(s), items))

    fun <T> update(name: String, s: KSerializer<T>, f: (List<T>) -> List<T>): List<T> = f(list(name, s)).also { save(name, s, it) }
}
