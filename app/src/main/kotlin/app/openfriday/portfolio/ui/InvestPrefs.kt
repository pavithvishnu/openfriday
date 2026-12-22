package app.openfriday.portfolio.ui

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.openfriday.finance.Allocation
import app.openfriday.finance.Bucket
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.investStore by preferencesDataStore(name = "invest")

/** Target asset mix, stored as "EQUITY=60;DEBT=25;..." */
@Singleton
class InvestPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private val key = stringPreferencesKey("target_mix")

    val target: Flow<Map<Bucket, Double>> = context.investStore.data.map { p ->
        p[key]?.split(';')?.mapNotNull { part ->
            val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            runCatching { Bucket.valueOf(k) to v.toDouble() }.getOrNull()
        }?.toMap()?.takeIf { it.isNotEmpty() } ?: Allocation.defaultTarget
    }

    suspend fun setTarget(t: Map<Bucket, Double>) = context.investStore.edit { it[key] = t.entries.joinToString(";") { (k, v) -> "${k.name}=$v" } }
}
