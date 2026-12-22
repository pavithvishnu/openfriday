package app.openfriday.assistant

/** The conversation so far, so follow-ups like "and tomorrow?" work, and what part of it may leave the phone. */
class Conversation(private val max: Int = 6) {
    /** One question and answer. [cloud]: answered by a cloud model, so it holds nothing private from this phone. */
    data class Turn(val question: String, val answer: String, val cloud: Boolean)

    private val turns = ArrayDeque<Turn>()

    @Synchronized fun keep(question: String, answer: String, cloud: Boolean = false) {
        turns.addLast(Turn(question, answer, cloud))
        while (turns.size > max) turns.removeFirst()
    }

    @Synchronized fun all(): List<Turn> = turns.toList()
    @Synchronized fun clear() = turns.clear()

    /** Replaces the conversation, for example to go back to an earlier one. */
    @Synchronized fun set(list: List<Turn>) { turns.clear(); list.takeLast(max).forEach { turns.addLast(it) } }

    /**
     * The turns that may be sent to a model outside the phone: only those one already answered. Answers about money,
     * health, home or notes are made on the phone and never go along with a later question. The home-network model
     * gets the same, because its connection isn't always encrypted.
     */
    @Synchronized fun shareable(): List<Pair<String, String>> = turns.filter { it.cloud }.map { it.question to it.answer }
}
