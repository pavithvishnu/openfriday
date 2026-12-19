package app.openfriday.assistant

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recent notifications, kept only in memory (never written to disk or sent anywhere), so Friday can summarise
 * what was missed, read messages aloud in driving mode and reply through the app's own reply button after the
 * person says yes.
 */
@Singleton
class NotificationHub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voice: Voice,
) {
    data class Note(
        val key: String, val pkg: String, val app: String, val title: String, val text: String, val at: Long,
        val level: Triage.Level, val reply: Notification.Action?,
    )

    /** A reply waiting for the person's yes. */
    data class Draft(val note: Note, val text: String)

    private val notes = ArrayDeque<Note>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val driving = MutableStateFlow(false)
    @Volatile var pending: Draft? = null

    fun onPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        if (sbn.packageName == context.packageName || sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category in setOf(Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE, Notification.CATEGORY_SYSTEM)) return
        val e = n.extras ?: return
        val title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() ?: e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        @Suppress("DEPRECATION") val messages = e.getParcelableArray(Notification.EXTRA_MESSAGES)
        val lastMessage = messages?.lastOrNull()?.let { (it as? Bundle)?.getCharSequence("text")?.toString() }
        val text = (lastMessage ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim() ?: return
        if (text.isBlank()) return
        val group = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val label = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val note = Note(sbn.key, sbn.packageName, label, title, text.take(500), sbn.postTime, Triage.level(sbn.packageName, title, text, group), reply)
        synchronized(notes) {
            if (notes.any { it.key == note.key && it.text == note.text }) return
            notes.removeAll { it.key == note.key }
            notes.addLast(note)
            val cutoff = System.currentTimeMillis() - 24 * 3600_000L
            while (notes.size > 150 || (notes.firstOrNull()?.at ?: Long.MAX_VALUE) < cutoff) notes.removeFirst()
        }
        if (driving.value && note.level == Triage.Level.PEOPLE) scope.launch {
            runCatching { voice.speak("${note.title} on ${note.app} says: ${note.text.take(200)}" + if (note.reply != null) ". Say reply to ${note.title.split(" ").first()} to answer." else "") }
        }
    }

    fun onRemoved(sbn: StatusBarNotification) { synchronized(notes) { notes.removeAll { it.key == sbn.key && it.reply != null && System.currentTimeMillis() - it.at > 3600_000 } } }

    fun recent(sinceMs: Long = System.currentTimeMillis() - 12 * 3600_000L): List<Note> = synchronized(notes) { notes.filter { it.at >= sinceMs }.reversed() }

    /** A short spoken summary, most important first. Promotions are only counted. */
    fun summary(importantOnly: Boolean): String {
        val l = recent()
        if (l.isEmpty()) return "Nothing new in the last 12 hours. If you expected something, check that notification access is on for Openfriday."
        val promo = l.count { it.level == Triage.Level.PROMO }
        val shown = l.filter { it.level != Triage.Level.PROMO && (!importantOnly || it.level <= Triage.Level.PEOPLE) }
        if (shown.isEmpty()) return if (importantOnly) "Nothing important. ${l.size} other notifications, mostly updates and offers." else "Only $promo offers and promotions."
        val parts = shown.groupBy { it.level }.toSortedMap().flatMap { (lvl, items) ->
            when (lvl) {
                Triage.Level.URGENT -> items.take(3).map { "Important from ${it.app}: ${it.text.take(90)}" }
                Triage.Level.PEOPLE -> items.groupBy { it.title }.entries.take(5).map { (who, m) -> "$who${if (m.size > 1) " sent ${m.size} messages, last" else ""}: ${m.first().text.take(80)}" }
                Triage.Level.MONEY -> listOf("${items.size} money ${if (items.size == 1) "alert" else "alerts"}")
                else -> listOf("${items.size} ${if (items.size == 1) "update" else "updates"} from " + items.map { it.app }.distinct().take(3).joinToString())
            }
        }
        return parts.joinToString(". ") + (if (promo > 0 && !importantOnly) ". And $promo promotions." else ".")
    }

    /** The latest message from [who] that has a reply button. */
    fun replyTarget(who: String): Note? {
        val w = who.lowercase().trim()
        return recent(System.currentTimeMillis() - 24 * 3600_000L).firstOrNull { it.reply != null && (it.title.lowercase().contains(w) || w.contains(it.title.lowercase())) }
    }

    /** Sends [d] through the app's own reply action. Only called after the person said yes. */
    fun send(d: Draft): Boolean = runCatching {
        val action = d.note.reply ?: return false
        val inputs = action.remoteInputs ?: return false
        val bundle = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, d.text) } }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, bundle)
        action.actionIntent.send(context, 0, intent)
        true
    }.getOrDefault(false)
}
