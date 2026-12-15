package app.openfriday.parsing

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/** Parses the date styles Indian banks use: 05-01-2027, 05/01/27, 05-JAN-27, 5 Jan 2027, 05-Jan-2027. */
object DateParser {
    private val patterns = listOf(
        "d-M-uuuu", "d/M/uuuu", "d-M-uu", "d/M/uu",
        "d-MMM-uuuu", "d-MMM-uu", "d MMM uuuu", "d MMM uu", "d MMM, uuuu", "d-MMMM-uuuu", "d MMMM uuuu",
    ).map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH)
    }

    fun parse(raw: String): LocalDate? {
        val text = raw.trim().trimEnd('.', ',').replace(Regex("\\s+"), " ")
        for (f in patterns) {
            try {
                return LocalDate.parse(text, f)
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun parseToEpochMillis(raw: String, zone: ZoneId = ZoneId.of("Asia/Kolkata")): Long? =
        parse(raw)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

    @Suppress("unused")
    private val iso: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
}
