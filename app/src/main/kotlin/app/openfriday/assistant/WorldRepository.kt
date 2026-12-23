package app.openfriday.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** Weather and news from free public sources, with the phone's approximate location. Cached for 20 minutes. */
@Singleton
class WorldRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voice: Voice,
) {
    private val http = app.openfriday.core.Http.builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private val cache = HashMap<String, Pair<Long, Any>>()

    data class Here(val lat: Double, val lon: Double, val city: String?)

    fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 16) Openfriday").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string().orEmpty()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> cached(key: String, load: suspend () -> T?): T? {
        cache[key]?.let { (at, v) -> if (System.currentTimeMillis() - at < 20 * 60_000) return v as T }
        return load()?.also { cache[key] = System.currentTimeMillis() to it }
    }

    @SuppressLint("MissingPermission")
    private suspend fun location(): Location? {
        if (!hasLocationPermission()) return null
        val lm = context.getSystemService(LocationManager::class.java)
        val last = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 3 * 3_600_000) return last
        val fresh = withTimeoutOrNull(8000) {
            suspendCancellableCoroutine { c ->
                runCatching {
                    lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, context.mainExecutor) { if (c.isActive) c.resume(it) }
                }.onFailure { if (c.isActive) c.resume(null) }
            }
        }
        return fresh ?: last
    }

    @Suppress("DEPRECATION")
    private suspend fun cityOf(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        runCatching { Geocoder(context, Locale.ENGLISH).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { it.locality ?: it.subAdminArea ?: it.adminArea } }.getOrNull()
    }

    /** The city the phone is in now, never the home city from Settings; null when it can't tell. */
    suspend fun cityNow(): String? = location()?.takeIf { System.currentTimeMillis() - it.time < 6 * 3_600_000 }?.let { cityOf(it.latitude, it.longitude) }

    /** Where the phone is, or the home city from Settings. */
    suspend fun here(): Here? = cached("here") {
        location()?.let { l -> Here(l.latitude, l.longitude, cityOf(l.latitude, l.longitude)) }
            ?: voice.prefs.first().homeCity?.let { c -> geocode(c)?.let { Here(it.lat, it.lon, c) } }
    }

    private suspend fun geocode(place: String): OpenMeteo.Place? = cached("geo:${place.lowercase()}") {
        withContext(Dispatchers.IO) { runCatching { OpenMeteo.parseGeocode(get(OpenMeteo.geocodeUrl(place))) }.getOrNull() }
    }

    data class WeatherResult(val forecast: OpenMeteo.Forecast, val place: String?)

    suspend fun weather(place: String? = null): WeatherResult? {
        val (lat, lon, name) = if (place != null) geocode(place)?.let { Triple(it.lat, it.lon, it.name) } ?: return null
        else here()?.let { Triple(it.lat, it.lon, it.city) } ?: return null
        val f = cached("wx:${"%.2f".format(lat)},${"%.2f".format(lon)}") {
            withContext(Dispatchers.IO) {
                runCatching {
                    val base = OpenMeteo.parseForecast(get(OpenMeteo.forecastUrl(lat, lon)))
                    val aqi = runCatching { OpenMeteo.parseAqi(get(OpenMeteo.airUrl(lat, lon))) }.getOrNull()
                    base?.copy(aqi = aqi)
                }.getOrNull()
            }
        } ?: return null
        return WeatherResult(f, name)
    }

    suspend fun news(scope: NewsScope, topic: String? = null): Pair<String, List<GoogleNews.Headline>> {
        val city = if (scope == NewsScope.LOCAL) here()?.city ?: voice.prefs.first().homeCity else null
        val label = when (scope) {
            NewsScope.TOP -> "top headlines"
            NewsScope.LOCAL -> city?.let { "latest from $it" } ?: "local headlines"
            NewsScope.NATIONAL -> "national headlines"
            NewsScope.WORLD -> "world headlines"
            NewsScope.TOPIC -> "latest on ${topic ?: "that"}"
        }
        val items = cached("news:$scope:$topic:$city") {
            withContext(Dispatchers.IO) { runCatching { GoogleNews.parse(get(GoogleNews.url(scope, topic, city))) }.getOrNull() }
        } ?: emptyList()
        return label to items
    }
}
