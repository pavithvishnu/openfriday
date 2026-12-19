package app.openfriday.assistant

import android.content.Context
import app.openfriday.core.security.SecureStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory across sessions: every question and answer, kept encrypted on the phone (90 days, at most 600 turns), so
 * "what about the second option we discussed last week?" can find the earlier chat. Never backed up to a cloud
 * model: [Turn.cloud] marks the turns that were already answered by one, and only those may be sent again.
 */
@Singleton
class ChatHistory @Inject constructor(
    private val store: SecureStore,
    @ApplicationContext context: Context,
) {
    @Serializable data class Turn(val at: Long, val q: String, val a: String, val cloud: Boolean = false)

    private val prefs = context.getSharedPreferences("chat_history", Context.MODE_PRIVATE)

    /** On by default; switched in Settings → Assistant. */
    var enabled: Boolean
        get() = prefs.getBoolean("on", true)
        set(v) { prefs.edit().putBoolean("on", v).apply(); if (!v) clear() }

    fun all(): List<Turn> = store.list(KEY, Turn.serializer())

    fun count(): Int = all().size

    fun add(q: String, a: String, cloud: Boolean) {
        if (!enabled || q.isBlank() || a.isBlank()) return
        // Secrets never get saved, even locally (OTPs, card numbers, keys).
        val turn = Turn(System.currentTimeMillis(), Redactor.clean(q.take(500)), Redactor.clean(a.take(1500)), cloud)
        val cutoff = System.currentTimeMillis() - KEEP_MS
        store.update(KEY, Turn.serializer()) { l -> (l.filter { it.at > cutoff } + turn).takeLast(MAX) }
    }

    fun clear() = store.save(KEY, Turn.serializer(), emptyList())

    data class Found(val turns: List<Turn>, val best: Turn?)

    /**
     * The earlier chat a question points back at: the best-matching turn in the time it names, with the turns
     * around it from the same conversation (10 quiet minutes start a new one). Turns from the last [skipMs] are
     * left out, since those are already in the current conversation.
     */
    fun find(question: String, skipMs: Long = 10 * 60_000L): Found {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = LocalDate.now(zone)
        val window = ChatRecall.window(question, today)
        val inWindow = all().filter { t -> window == null || Instant.ofEpochMilli(t.at).atZone(zone).toLocalDate() in window }
        // Older chats first; if nothing there matches, the current conversation too.
        val best = listOf(inWindow.filter { now - it.at > skipMs }, inWindow).firstNotNullOfOrNull { pool ->
            pool.map { it to ChatRecall.score(question, it.q + " " + it.a) }
                .filter { it.second >= 0.25 }.maxWithOrNull(compareBy({ it.second }, { it.first.at }))?.first
        }
        // "The second option we discussed": no words of its own, so the latest answer that offered choices.
        val choices = Regex("""(?m)^\s*(?:\d+[.)]|•|-)\s|\bor\b|(?:[^,]+,){2,}""")
        val picked = best ?: if (ChatRecall.keywords(question).isEmpty() && window == null)
            inWindow.lastOrNull { choices.containsMatchIn(it.a) && !it.q.equals(question, true) } else null
        if (picked != null && best == null) return around(picked)
        if (best == null) {
            // Nothing matches by words: with a time ("what did we talk about today") list that whole day's chat.
            return if (window != null) Found(inWindow.takeLast(12), null) else Found(emptyList(), null)
        }
        return around(best)
    }

    private fun around(best: Turn): Found {
        val all = all()
        val i = all.indexOf(best)
        var s = i; while (s > 0 && all[s].at - all[s - 1].at < SESSION_GAP && i - s < 3) s--
        var e = i; while (e < all.lastIndex && all[e + 1].at - all[e].at < SESSION_GAP && e - i < 2) e++
        return Found(all.subList(s, e + 1), best)
    }

    private companion object {
        const val KEY = "chat_history"
        const val MAX = 600
        const val KEEP_MS = 90 * 86_400_000L
        const val SESSION_GAP = 10 * 60_000L
    }
}
