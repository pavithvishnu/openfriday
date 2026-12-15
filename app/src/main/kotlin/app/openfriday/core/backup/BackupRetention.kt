package app.openfriday.core.backup

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.IsoFields

/** Keeps the newest backup of each of the last 7 days that have one, plus one per week for 4 more weeks. */
object BackupRetention {
    data class Item(val id: String, val createdAt: Long)

    fun toDelete(items: List<Item>, zone: ZoneId, keepDaily: Int = 7, keepWeekly: Int = 4): List<Item> {
        val sorted = items.sortedByDescending { it.createdAt }
        val keep = mutableSetOf<String>()
        val days = linkedMapOf<java.time.LocalDate, Item>()
        sorted.forEach { days.putIfAbsent(Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate(), it) }
        val dailyKept = days.values.take(keepDaily)
        dailyKept.forEach { keep += it.id }
        val oldestDaily = dailyKept.lastOrNull()?.createdAt ?: Long.MAX_VALUE
        val weeks = linkedMapOf<Pair<Int, Int>, Item>()
        sorted.filter { it.createdAt < oldestDaily }.forEach {
            val d = Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate()
            weeks.putIfAbsent(d.get(IsoFields.WEEK_BASED_YEAR) to d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR), it)
        }
        weeks.values.take(keepWeekly).forEach { keep += it.id }
        return sorted.filter { it.id !in keep }
    }
}
