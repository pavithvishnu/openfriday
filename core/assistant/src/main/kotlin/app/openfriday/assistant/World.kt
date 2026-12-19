package app.openfriday.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import kotlin.math.roundToInt

/** Weather from Open-Meteo: free, no key, no account. */
object OpenMeteo {
    fun forecastUrl(lat: Double, lon: Double) =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,precipitation" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset" +
            "&timezone=auto&forecast_days=7"

    fun airUrl(lat: Double, lon: Double) = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi,pm2_5"

    fun geocodeUrl(place: String) = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + URLEncoder.encode(place, "UTF-8")

    data class Place(val name: String, val lat: Double, val lon: Double)
    data class Day(val date: String, val code: Int, val max: Double, val min: Double, val rainChance: Int?)
    data class Forecast(
        val temp: Double, val feelsLike: Double?, val humidity: Int?, val code: Int, val windKmh: Double?,
        val days: List<Day>, val aqi: Int? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parseGeocode(body: String): Place? = runCatching {
        val r = json.parseToJsonElement(body).jsonObject["results"]!!.jsonArray.first().jsonObject
        val admin = r["admin1"]?.jsonPrimitive?.content
        Place(r["name"]!!.jsonPrimitive.content + (admin?.let { ", $it" } ?: ""), r["latitude"]!!.jsonPrimitive.doubleOrNull!!, r["longitude"]!!.jsonPrimitive.doubleOrNull!!)
    }.getOrNull()

    fun parseForecast(body: String): Forecast? = runCatching {
        val o = json.parseToJsonElement(body).jsonObject
        val c = o["current"]!!.jsonObject
        fun JsonObject.d(k: String) = this[k]?.jsonPrimitive?.doubleOrNull
        val d = o["daily"]!!.jsonObject
        fun arr(k: String) = d[k]?.jsonArray ?: JsonArray(emptyList())
        val dates = arr("time").map { it.jsonPrimitive.content }
        Forecast(
            temp = c.d("temperature_2m")!!,
            feelsLike = c.d("apparent_temperature"),
            humidity = c.d("relative_humidity_2m")?.roundToInt(),
            code = c["weather_code"]?.jsonPrimitive?.intOrNull ?: 0,
            windKmh = c.d("wind_speed_10m"),
            days = dates.indices.map { i ->
                Day(
                    dates[i],
                    arr("weather_code").getOrNull(i)?.jsonPrimitive?.intOrNull ?: 0,
                    arr("temperature_2m_max").getOrNull(i)?.jsonPrimitive?.doubleOrNull ?: Double.NaN,
                    arr("temperature_2m_min").getOrNull(i)?.jsonPrimitive?.doubleOrNull ?: Double.NaN,
                    arr("precipitation_probability_max").getOrNull(i)?.jsonPrimitive?.intOrNull,
                )
            },
        )
    }.getOrNull()

    fun parseAqi(body: String): Int? = runCatching {
        json.parseToJsonElement(body).jsonObject["current"]!!.jsonObject["us_aqi"]!!.jsonPrimitive.doubleOrNull!!.roundToInt()
    }.getOrNull()

    /** WMO weather codes in plain words. */
    fun describe(code: Int): String = when (code) {
        0 -> "clear sky"
        1 -> "mostly clear"
        2 -> "partly cloudy"
        3 -> "cloudy"
        45, 48 -> "foggy"
        51, 53, 55 -> "drizzle"
        56, 57 -> "freezing drizzle"
        61 -> "light rain"
        63 -> "rain"
        65 -> "heavy rain"
        66, 67 -> "freezing rain"
        71, 73, 75, 77 -> "snow"
        80 -> "light showers"
        81 -> "showers"
        82 -> "heavy showers"
        85, 86 -> "snow showers"
        95 -> "thunderstorms"
        96, 99 -> "thunderstorms with hail"
        else -> "mixed weather"
    }

    fun aqiLabel(aqi: Int) = when {
        aqi <= 50 -> "good"
        aqi <= 100 -> "moderate"
        aqi <= 150 -> "unhealthy for sensitive people"
        aqi <= 200 -> "unhealthy"
        aqi <= 300 -> "very unhealthy"
        else -> "hazardous"
    }

    private fun t(v: Double) = "${v.roundToInt()}°"

    /** A short spoken answer for [days] (0 now and today, 1 tomorrow, 7 the week). */
    fun answer(f: Forecast, place: String?, days: Int, dayName: (String) -> String): String {
        val where = place?.let { " in $it" } ?: ""
        return when {
            days >= 2 -> "This week$where: " + f.days.take(7).joinToString("; ") { d ->
                "${dayName(d.date)} ${describe(d.code)}, ${t(d.max)}/${t(d.min)}" + (d.rainChance?.takeIf { it >= 40 }?.let { ", $it% rain" } ?: "")
            } + "."
            days == 1 -> f.days.getOrNull(1)?.let { d ->
                "Tomorrow$where: ${describe(d.code)}, high ${t(d.max)}, low ${t(d.min)}" +
                    (d.rainChance?.let { if (it >= 50) ". $it% chance of rain, take an umbrella." else ", $it% chance of rain." } ?: ".")
            } ?: "No forecast for tomorrow."
            else -> {
                val today = f.days.firstOrNull()
                "It's ${t(f.temp)}$where and ${describe(f.code)}" +
                    (f.feelsLike?.takeIf { kotlin.math.abs(it - f.temp) >= 2 }?.let { ", feels like ${t(it)}" } ?: "") +
                    (f.humidity?.let { ", humidity $it%" } ?: "") + "." +
                    (today?.let { " Today ${t(it.max)} to ${t(it.min)}" + (it.rainChance?.takeIf { r -> r >= 30 }?.let { r -> ", $r% chance of rain" } ?: "") + "." } ?: "") +
                    (f.aqi?.let { " Air quality ${aqiLabel(it)} ($it)." } ?: "")
            }
        }
    }
}

/** Headlines from Google News RSS: free, no key. */
object GoogleNews {
    private const val TAIL = "hl=en-IN&gl=IN&ceid=IN:en"

    fun url(scope: NewsScope, topic: String? = null, city: String? = null): String = when (scope) {
        NewsScope.TOP -> "https://news.google.com/rss?$TAIL"
        NewsScope.NATIONAL -> "https://news.google.com/rss/headlines/section/topic/NATION?$TAIL"
        NewsScope.WORLD -> "https://news.google.com/rss/headlines/section/topic/WORLD?$TAIL"
        NewsScope.LOCAL -> search((city ?: "India") + " when:1d")
        NewsScope.TOPIC -> when (topic?.lowercase()) {
            "tech", "technology" -> "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?$TAIL"
            "business", "market", "markets", "stock market" -> "https://news.google.com/rss/headlines/section/topic/BUSINESS?$TAIL"
            "sports", "sport" -> "https://news.google.com/rss/headlines/section/topic/SPORTS?$TAIL"
            "science" -> "https://news.google.com/rss/headlines/section/topic/SCIENCE?$TAIL"
            "health" -> "https://news.google.com/rss/headlines/section/topic/HEALTH?$TAIL"
            "entertainment", "movie", "movies", "film" -> "https://news.google.com/rss/headlines/section/topic/ENTERTAINMENT?$TAIL"
            else -> search((topic ?: "India") + " when:2d")
        }
    }

    private fun search(q: String) = "https://news.google.com/rss/search?q=" + URLEncoder.encode(q, "UTF-8") + "&" + TAIL

    data class Headline(val title: String, val source: String?, val link: String, val published: String?)

    private fun unescape(s: String) = s.replace("<![CDATA[", "").replace("]]>", "")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").trim()

    private fun tag(item: String, name: String) =
        Regex("<$name(?:\\s[^>]*)?>([\\s\\S]*?)</$name>").find(item)?.groupValues?.get(1)?.let(::unescape)

    fun parse(rss: String, limit: Int = 8): List<Headline> =
        Regex("<item>([\\s\\S]*?)</item>").findAll(rss).mapNotNull { m ->
            val item = m.groupValues[1]
            val rawTitle = tag(item, "title") ?: return@mapNotNull null
            val source = tag(item, "source")
            val title = source?.let { rawTitle.removeSuffix(" - $it") } ?: rawTitle.substringBeforeLast(" - ")
            Headline(title, source, tag(item, "link") ?: "", tag(item, "pubDate"))
        }.distinctBy { it.title.lowercase() }.take(limit).toList()

    fun answer(items: List<Headline>, label: String): String =
        if (items.isEmpty()) "I couldn't get $label right now."
        else "Here are the $label. " + items.take(5).mapIndexed { i, h -> "${i + 1}. ${h.title}" + (h.source?.let { ", $it" } ?: "") + "." }.joinToString(" ")
}
