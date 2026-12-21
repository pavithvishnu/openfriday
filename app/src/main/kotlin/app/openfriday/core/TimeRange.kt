package app.openfriday.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Month and day boundaries in the phone's time zone (IST in India). */
object TimeRange {
    val zone: ZoneId get() = ZoneId.systemDefault()

    fun month(ym: YearMonth = YearMonth.now(zone)): LongRange {
        val start = ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = ym.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return start..end
    }

    fun day(date: LocalDate = LocalDate.now(zone)): LongRange {
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return start..end
    }

    fun monthOf(epochMillis: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun offsetSeconds(): Long = zone.rules.getOffset(Instant.now()).totalSeconds.toLong()
}
