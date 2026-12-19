package app.openfriday.assistant

/** Pure helpers for the assistant's smarter features: multi-step commands, memory lookup, triage and insights. */
object MultiStep {
    private val joiner = Regex("""\s*(?:,\s*(?:and\s+)?then\s+|\s+and\s+then\s+|\s+then\s+|,\s*and\s+|;\s*|,\s+|\s+and\s+(?=(?:split|remind|add|log|set|turn|switch|call|tell|text|message|play|open|start|stop|send|put|mark|note)\b))""")

    /** Splits "log 300 lunch, split it with Ravi and remind him Friday" into its steps; null when it's one step. */
    fun parts(input: String): List<String>? {
        val p = input.trim().split(joiner).map { it.trim() }.filter { it.isNotEmpty() }
        return p.takeIf { it.size in 2..5 }
    }

    /** "split it with Ravi" after an expense becomes "split 300 with Ravi". */
    fun withAmount(part: String, amountPaise: Long?): String {
        if (amountPaise == null) return part
        val rs = if (amountPaise % 100 == 0L) (amountPaise / 100).toString() else "%.2f".format(amountPaise / 100.0)
        return part.replace(Regex("""^split (?:it|that|this|the bill|the amount)\b""", RegexOption.IGNORE_CASE), "split $rs")
    }

    /** "remind him Friday" after a split becomes "remind me to collect ₹150 from Ravi Friday". */
    fun remindPerson(part: String, people: List<String>, sharePaise: Long?): String {
        val m = Regex("""^remind (him|her|them)\b(?:\s+to\s+pay(?:\s+me)?)?\s*(.*)$""", RegexOption.IGNORE_CASE).find(part.trim()) ?: return part
        if (people.isEmpty()) return part
        val who = people.joinToString(" and ")
        val amount = sharePaise?.let { " ₹" + (it / 100) } ?: ""
        return "remind me to collect$amount from $who ${m.groupValues[2]}".trim()
    }
}

/** Finds the saved fact that best answers a question. */
object FactMatch {
    private val stop = setOf(
        "what", "whats", "what's", "is", "are", "my", "the", "a", "an", "of", "do", "you", "remember", "i", "me", "tell", "for", "to", "in",
        "on", "at", "it", "that", "was", "where", "when", "which", "who", "did", "put", "keep", "kept", "know", "about", "and", "s",
    )
    fun words(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(" ").filter { it.length > 1 && it !in stop }.map { it.removeSuffix("s") }.toSet()

    /** The best fact for [question], or null when none shares enough words. */
    fun best(question: String, facts: List<String>): String? {
        val q = words(question)
        if (q.isEmpty()) return null
        return facts.map { f -> f to q.count { it in words(f) } }
            .filter { (_, n) -> n >= 1 && n * 2 >= q.size.coerceAtMost(4) }
            .maxByOrNull { it.second }?.first
    }
}

/** Sorts notifications by how much they matter. All on the phone. */
object Triage {
    enum class Level { URGENT, PEOPLE, MONEY, UPDATES, PROMO }

    val messaging = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "com.instagram.android", "com.facebook.orca", "com.google.android.gm", "com.microsoft.teams", "com.slack",
    )

    fun level(pkg: String, title: String?, text: String?, isGroupConversation: Boolean = false): Level {
        val t = "${title.orEmpty()} ${text.orEmpty()}".lowercase()
        return when {
            Regex("""\b(?:otp|one[- ]time password|verification code|login attempt|new sign-?in|security alert|fraud|suspicious|blocked)\b""").containsMatchIn(t) -> Level.URGENT
            Regex("""\b(?:missed call|calling you|emergency|urgent|asap)\b""").containsMatchIn(t) -> Level.URGENT
            Regex("""\b(?:offer|sale|% off|cashback offer|discount|deal|coupon|win |hurry|limited time|exclusive|recharge now|subscribe)\b""").containsMatchIn(t) -> Level.PROMO
            pkg in messaging && !isGroupConversation -> Level.PEOPLE
            pkg in messaging -> Level.UPDATES
            Regex("""\b(?:debited|credited|paid|payment|upi|a/c|bill|due|refund|emi)\b""").containsMatchIn(t) -> Level.MONEY
            else -> Level.UPDATES
        }
    }
}

/** Spotting patterns worth a gentle nudge. */
object Insights {
    data class Spike(val category: String, val nowPaise: Long, val usualPaise: Long)

    /** Categories where this week's spending is at least 1.5x the usual week and ₹1,000 more. Needs 3 past weeks. */
    fun spendingSpikes(thisWeek: Map<String, Long>, pastWeeks: List<Map<String, Long>>): List<Spike> {
        if (pastWeeks.size < 3) return emptyList()
        return thisWeek.mapNotNull { (cat, now) ->
            val usual = pastWeeks.map { it[cat] ?: 0L }.sorted().let { it[it.size / 2] } // median week
            if (now >= usual * 3 / 2 && now - usual >= 100_000) Spike(cat, now, usual) else null
        }.sortedByDescending { it.nowPaise - it.usualPaise }
    }

    /** How many of the latest nights in a row were shorter than [minMinutes]; nights without data end the run. */
    fun shortSleepRun(nightsOldestFirst: List<Int?>, minMinutes: Int = 360): Int =
        nightsOldestFirst.asReversed().takeWhile { it != null && it < minMinutes }.size

    /** Average of [a] when [flag] is true versus false, for "sleep on workout days". Null when either side has fewer than 2. */
    fun splitAverage(values: List<Pair<Boolean, Int>>): Pair<Int, Int>? {
        val yes = values.filter { it.first }.map { it.second }
        val no = values.filter { !it.first }.map { it.second }
        if (yes.size < 2 || no.size < 2) return null
        return yes.average().toInt() to no.average().toInt()
    }
}
