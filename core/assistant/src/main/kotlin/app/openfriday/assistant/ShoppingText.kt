package app.openfriday.assistant

/** Splits "milk, 2 dozen eggs and some bread" into separate list items. */
object ShoppingText {
    fun split(text: String): List<String> = text
        .replace(Regex("""\s+(?:and|&|plus|also)\s+"""), ",")
        .split(',', ';', '\n')
        .map { it.trim().removePrefix("some ").removePrefix("a ").removePrefix("an ").trim().trimEnd('.') }
        .filter { it.isNotBlank() }
        .map { it.replaceFirstChar(Char::uppercase) }
        .distinctBy { it.lowercase() }
}
