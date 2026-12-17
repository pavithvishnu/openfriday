package app.openfriday.assistant

import java.time.LocalDate

/** A week of voice-journal notes, summed up on the phone without any AI: mood, what came up most, best moment. */
object Journal {
    data class Note(val date: LocalDate, val text: String)
    data class Week(val notes: Int, val days: Int, val mood: String, val themes: List<String>, val best: String?, val hard: String?)

    private val good = setOf("great", "good", "happy", "fun", "amazing", "awesome", "relaxed", "calm", "proud", "excited", "grateful", "thankful",
        "productive", "love", "loved", "enjoyed", "nice", "wonderful", "fantastic", "better", "glad", "peaceful", "energetic", "won", "success", "celebrated")
    private val bad = setOf("bad", "sad", "tired", "stressed", "stress", "angry", "upset", "anxious", "worried", "sick", "ill", "exhausted", "frustrated",
        "lonely", "awful", "terrible", "headache", "fight", "argument", "lost", "late", "missed", "bored", "hurt", "pain", "worse", "difficult", "hard")
    private val stop = setOf("the", "a", "an", "and", "or", "but", "to", "of", "in", "on", "at", "for", "with", "was", "were", "is", "are", "be", "been",
        "i", "me", "my", "we", "our", "us", "it", "its", "this", "that", "today", "yesterday", "tomorrow", "had", "have", "has", "did", "do", "went",
        "got", "get", "very", "really", "so", "just", "then", "after", "before", "some", "lot", "lots", "bit", "also", "too", "from", "about", "out",
        "up", "down", "all", "day", "time", "much", "more", "felt", "feel", "feeling", "after", "into", "there", "they", "them", "he", "she", "his",
        "her", "you", "your", "what", "when", "which", "who", "will", "would", "could", "should", "can", "not", "no", "yes", "am", "pm", "morning",
        "evening", "night", "afternoon", "one", "two", "three", "back", "again", "still", "even", "only", "over", "around", "made", "make", "going", "go") + good + bad

    private fun words(s: String) = s.lowercase().split(Regex("""[^a-z']+""")).map { it.trim('\'') }.filter { it.length > 2 }

    fun score(text: String): Int { val w = words(text); return w.count { it in good } - w.count { it in bad } }

    fun week(notes: List<Note>): Week? {
        if (notes.isEmpty()) return null
        val scores = notes.map { score(it.text) }
        val total = scores.sum()
        val mood = when {
            total >= notes.size -> "mostly positive"
            total > 0 -> "a bit more good than bad"
            total == 0 -> "mixed"
            total > -notes.size -> "a little rough"
            else -> "a tough week"
        }
        val themes = notes.flatMap { n -> words(n.text).filter { it !in stop }.distinct() }
            .groupingBy { it }.eachCount().filter { it.value >= 2 }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(5).map { it.key }
        fun sentence(n: Note) = n.text.split(Regex("""(?<=[.!?])\s+""")).maxByOrNull { kotlin.math.abs(score(it)) }?.trim()?.take(140)
        val bestI = scores.indices.maxByOrNull { scores[it] }?.takeIf { scores[it] > 0 }
        val hardI = scores.indices.minByOrNull { scores[it] }?.takeIf { scores[it] < 0 }
        return Week(notes.size, notes.map { it.date }.distinct().size, mood, themes, bestI?.let { sentence(notes[it]) }, hardI?.let { sentence(notes[it]) })
    }

    fun spoken(w: Week): String = buildString {
        append("You wrote ${w.notes} journal note${if (w.notes == 1) "" else "s"} on ${w.days} day${if (w.days == 1) "" else "s"} this week, and it reads ${w.mood}.")
        if (w.themes.isNotEmpty()) append(" What came up most: ${w.themes.joinToString(", ")}.")
        w.best?.let { append(" A high point: \"$it\"") }
    }

}
