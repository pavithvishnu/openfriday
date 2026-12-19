package app.openfriday.assistant

/**
 * Auto model choice: how hard a request looks, so Friday can answer easy ones on the phone and send hard ones
 * (long, multi-part, writing, planning, reasoning or anything current) to a cloud model.
 */
object TaskRouter {
    enum class Level { EASY, HARD }

    private val hardWords = Regex(
        """\b(?:explain|compare|comparison|plan|planning|itinerary|write|draft|rewrite|summari[sz]e|summary|code|program|script|debug|essay|email|letter|story|poem|""" +
            """translate|analy[sz]e|analysis|difference|differences|pros and cons|recommend|suggest|strategy|step by step|steps to|how do i|how to|why does|why do|why is|""" +
            """calculate|solve|research|review|outline|brainstorm|ideas for)\b""",
    )
    private val currentWords = Regex("""\b(?:latest|news|today'?s|tonight|this week|price of|stock price|score|who won|weather|election|released|update on|current)\b""")

    fun level(text: String): Level {
        val t = text.lowercase().trim()
        val words = t.split(Regex("\\s+")).count { it.isNotBlank() }
        val questions = t.count { it == '?' }
        return when {
            words > 16 -> Level.HARD
            questions > 1 || Regex("""\b(?:and also|as well as|then tell me)\b""").containsMatchIn(t) -> Level.HARD
            hardWords.containsMatchIn(t) -> Level.HARD
            currentWords.containsMatchIn(t) -> Level.HARD
            else -> Level.EASY
        }
    }

    /** True when the request is about current events and needs the web, which only a cloud model has. */
    fun needsWeb(text: String) = currentWords.containsMatchIn(text.lowercase())
}
