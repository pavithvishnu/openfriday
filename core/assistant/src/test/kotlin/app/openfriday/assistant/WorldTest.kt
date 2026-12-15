package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldTest {
    private val forecast = """
        {"latitude":13.08,"longitude":80.27,"current":{"time":"2026-12-15T19:00","temperature_2m":27.4,"apparent_temperature":31.0,
        "relative_humidity_2m":78,"weather_code":3,"wind_speed_10m":11.2,"precipitation":0.0},
        "daily":{"time":["2026-12-15","2026-12-16","2026-12-17"],"weather_code":[3,63,1],"temperature_2m_max":[30.1,28.0,29.5],
        "temperature_2m_min":[24.2,23.9,24.0],"precipitation_probability_max":[20,80,10]}}
    """.trimIndent()

    @Test fun weather() {
        val f = OpenMeteo.parseForecast(forecast)
        assertNotNull(f)
        val now = OpenMeteo.answer(f!!, null, 0) { it }
        assertTrue(now, now.startsWith("It's 27° and cloudy, feels like 31°, humidity 78%."))
        val tomorrow = OpenMeteo.answer(f, "Chennai", 1) { it }
        assertEquals("Tomorrow in Chennai: rain, high 28°, low 24°. 80% chance of rain, take an umbrella.", tomorrow)
        assertTrue(OpenMeteo.answer(f, null, 7) { "D" }.startsWith("This week: D cloudy, 30°/24°; D rain, 28°/24°, 80% rain"))
    }

    @Test fun geocode() {
        val p = OpenMeteo.parseGeocode("""{"results":[{"name":"Mumbai","latitude":19.07,"longitude":72.88,"admin1":"Maharashtra"}]}""")
        assertEquals("Mumbai, Maharashtra", p?.name)
    }

    @Test fun news() {
        val rss = """<rss><channel><title>Top stories</title>
            <item><title>Big rain alert for Chennai - The Hindu</title><link>https://news.google.com/a</link><pubDate>Tue, 15 Dec 2026 10:00:00 GMT</pubDate><source url="https://thehindu.com">The Hindu</source></item>
            <item><title><![CDATA[Markets rise &amp; rupee steadies - Mint]]></title><link>https://news.google.com/b</link><source url="https://livemint.com">Mint</source></item>
            </channel></rss>"""
        val items = GoogleNews.parse(rss)
        assertEquals(2, items.size)
        assertEquals("Big rain alert for Chennai", items[0].title)
        assertEquals("Markets rise & rupee steadies", items[1].title)
        assertEquals("Here are the top headlines. 1. Big rain alert for Chennai, The Hindu. 2. Markets rise & rupee steadies, Mint.", GoogleNews.answer(items, "top headlines"))
        assertTrue(GoogleNews.url(NewsScope.LOCAL, city = "Chennai").contains("q=Chennai+when%3A1d"))
    }
}
