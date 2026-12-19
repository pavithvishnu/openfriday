package app.openfriday.life

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Reads events from the phone's calendars (Google, Samsung, Outlook… whatever syncs to the phone). Read-only. */
@Singleton
class CalendarRepository @Inject constructor(@ApplicationContext private val context: Context) {
    data class Event(val title: String, val begin: Long, val end: Long, val allDay: Boolean, val location: String?)

    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    suspend fun eventsOn(date: LocalDate): List<Event> {
        val zone = ZoneId.systemDefault()
        return events(date.atStartOfDay(zone).toInstant().toEpochMilli(), date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
    }

    suspend fun events(from: Long, to: Long): List<Event> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from); ContentUris.appendId(it, to)
        }.build()
        val proj = arrayOf(
            CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val out = mutableListOf<Event>()
        runCatching {
            context.contentResolver.query(uri, proj, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(5) == CalendarContract.Events.STATUS_CANCELED) continue
                    if (c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    out += Event(c.getString(0)?.ifBlank { null } ?: "(No title)", c.getLong(1), c.getLong(2), c.getInt(3) == 1, c.getString(4)?.ifBlank { null })
                }
            }
        }
        // All-day events are stored in UTC; keep only those that fall on the asked day.
        out.distinctBy { Triple(it.title, it.begin, it.end) }
    }

    companion object {
        private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        fun time(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

        fun describe(e: Event): String = if (e.allDay) "${e.title} (all day)" else "${time(e.begin)} ${e.title}" + (e.location?.let { " at $it" } ?: "")
    }
}
