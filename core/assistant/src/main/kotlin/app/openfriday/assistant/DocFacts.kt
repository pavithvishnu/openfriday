package app.openfriday.assistant

/** Finds numbers like PAN, policy or vehicle registration in the text read from saved document photos. */
object DocFacts {
    enum class Field(val label: String, val words: List<String>) {
        PAN("PAN", listOf("pan")),
        AADHAAR("Aadhaar number", listOf("aadhaar", "aadhar", "adhar", "uid")),
        POLICY("policy number", listOf("policy", "insurance")),
        VEHICLE("vehicle number", listOf("rc", "registration", "vehicle number", "car number", "bike number", "number plate", "vehicle")),
        LICENCE("driving licence number", listOf("licence", "license", "dl", "driving")),
        PASSPORT("passport number", listOf("passport")),
        EXPIRY("expiry date", listOf("expiry", "expire", "valid till", "valid until", "valid upto", "renewal date")),
    }

    data class Doc(val title: String, val text: String)
    data class Answer(val field: Field?, val value: String?, val doc: Doc?)

    fun fieldFor(question: String): Field? {
        val q = question.lowercase()
        // Expiry questions name a document too ("when does my insurance expire"), so check them first.
        if (Field.EXPIRY.words.any { Regex("""\b${Regex.escape(it)}""").containsMatchIn(q) }) return Field.EXPIRY
        return Field.entries.firstOrNull { f -> f != Field.EXPIRY && f.words.any { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(q) } }
    }

    private val patterns: Map<Field, List<Regex>> = mapOf(
        Field.PAN to listOf(Regex("""\b([A-Z]{5}[0-9]{4}[A-Z])\b""")),
        Field.AADHAAR to listOf(Regex("""\b([2-9][0-9]{3}\s?[0-9]{4}\s?[0-9]{4})\b""")),
        Field.POLICY to listOf(
            Regex("""(?i)policy\s*(?:no|number|#)\.?\s*[:\-]?\s*([A-Z0-9][A-Z0-9/\-]{5,})"""),
            Regex("""(?i)certificate\s*(?:no|number)\.?\s*[:\-]?\s*([A-Z0-9][A-Z0-9/\-]{5,})"""),
        ),
        Field.VEHICLE to listOf(Regex("""\b([A-Z]{2}\s?[0-9]{1,2}\s?[A-Z]{0,3}\s?[0-9]{4})\b""")),
        Field.LICENCE to listOf(Regex("""\b([A-Z]{2}[0-9]{2}\s?[0-9]{4}\s?[0-9]{7})\b"""), Regex("""(?i)(?:dl|licen[cs]e)\s*(?:no|number)\.?\s*[:\-]?\s*([A-Z0-9][A-Z0-9 \-]{8,18})""")),
        Field.PASSPORT to listOf(Regex("""\b([A-PR-WY][0-9]{7})\b""")),
        Field.EXPIRY to listOf(
            Regex("""(?i)(?:valid\s*(?:till|until|upto|up to)|expir(?:y|es|ing)(?:\s*date)?|to\s*date|period\s*of\s*insurance.*?to)\s*[:\-]?\s*([0-9]{1,2}[/\-. ][0-9A-Za-z]{1,9}[/\-. ][0-9]{2,4})"""),
        ),
    )

    /** Which document the question is about: the one whose title or text best matches the question's words. */
    private fun rank(question: String, docs: List<Doc>): List<Doc> {
        val words = question.lowercase().split(Regex("""[^a-z0-9]+""")).filter { it.length >= 2 && it !in setOf("what", "my", "is", "the", "of", "show", "me", "number", "whats", "when", "does", "do", "s") }
        return docs.sortedByDescending { d -> words.count { w -> w in d.title.lowercase() } * 3 + words.count { w -> w in d.text.lowercase() } }
    }

    fun answer(question: String, docs: List<Doc>): Answer {
        val field = fieldFor(question)
        val ranked = rank(question, docs)
        if (field == null) return Answer(null, null, ranked.firstOrNull())
        for (d in ranked) {
            for (re in patterns.getValue(field)) {
                val m = re.find(d.text) ?: continue
                return Answer(field, m.groupValues[1].trim().replace(Regex("""\s+"""), " "), d)
            }
        }
        return Answer(field, null, null)
    }
}
