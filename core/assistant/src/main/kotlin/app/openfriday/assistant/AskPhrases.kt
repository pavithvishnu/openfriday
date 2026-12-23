package app.openfriday.assistant

/** Requests that open a screen or search the person's own notes, recognised by their wording. */
object AskPhrases {
    /** "What's this?", "count my squats", "scan this medicine": opens the camera screen. */
    fun camera(input: String): Pair<String, String>? {
        val t = input.lowercase().trim().removeSuffix("?")
        if (Regex("""^(?:what(?:'s| is) this|what am i looking at|what do you see|identify this|scan this object|look at this)$""").containsMatchIn(t)) return "OBJECTS" to "Opening the camera. Point it at the thing."
        Regex("""^(?:count|track) (?:my )?(squats?|push-?ups?)""").find(t)?.let { return "REPS" to "Opening the rep counter. Stand side-on so I can see you." }
        if (Regex("""^(?:point and add|(?:scan|read|add) (?:this|my|a) (?:warranty|warranty card|medicine|tablets?|strip|prescription strip))$""").containsMatchIn(t)) return "ADD" to "Opening the camera. Hold it in view and I'll read it."
        return null
    }

    /** "Search my notes for the car", "what did I write about Goa", "find the document about insurance". */
    fun search(input: String): String? {
        val t = input.lowercase().trim().removeSuffix("?")
        Regex("""^(?:search|find|look for|look up)\s+(?:in\s+)?(?:my\s+)?(?:notes|journal|diary|documents|docs|memory|stuff|things)\s+(?:for|about)\s+(.{2,})$""").find(t)?.let { return it.groupValues[1] }
        Regex("""^(?:search|find|look for)\s+(.{2,}?)\s+in\s+my\s+(?:notes|journal|diary|documents|docs|stuff|things)$""").find(t)?.let { return it.groupValues[1] }
        Regex("""^what did i (?:write|note|say|journal) about\s+(.{2,})$""").find(t)?.let { return it.groupValues[1] }
        Regex("""^find (?:the |my )?(?:document|doc|paper|note)s? (?:about|for|on)\s+(.{2,})$""").find(t)?.let { return it.groupValues[1] }
        return null
    }
}
