package app.openfriday.parsing

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Reads the shop, total and date from the OCR text of a printed bill or receipt. */
object ReceiptParser {
    data class Receipt(val merchant: String?, val totalPaise: Long?, val date: LocalDate?)

    private val number = Regex("""(?<![\d.])(\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?![\d])""")
    private val totalWords = Regex(
        """(?i)\b(grand\s*total|net\s*(?:amount|payable|total)|total\s*(?:amount|payable|due|rs|inr|₹)?|amount\s*(?:payable|due|paid)|bill\s*amount|to\s*pay|payable)\b""",
    )
    private val notTotal = Regex("""(?i)\b(sub\s*-?\s*total|total\s*(?:qty|quantity|items?|savings?|discount|tax|gst)|saved|you\s*saved|round\s*off|change|cash\s*tendered|tendered)\b""")
    private val skipMerchant = Regex(
        """(?i)^(tax\s*invoice|invoice|bill|receipt|cash\s*memo|retail\s*invoice|gstin.*|gst.*|fssai.*|ph(one)?[:.].*|tel[:.].*|mob.*|date.*|time.*|welcome.*|thank.*|original.*|duplicate.*|customer.*|bill\s*no.*|table.*|order.*|cashier.*|kot.*|www\..*|.*@.*)$""",
    )

    fun parse(text: String): Receipt {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return Receipt(merchant(lines), total(lines), date(text))
    }

    private fun amounts(line: String): List<Long> = number.findAll(line).mapNotNull { m ->
        val raw = m.value.replace(",", "")
        // Skip things that look like years, phone numbers or long ids.
        if (!raw.contains('.') && raw.length > 6) return@mapNotNull null
        Money.parseToPaise(raw)?.takeIf { it > 0 }
    }.toList()

    private fun total(lines: List<String>): Long? {
        val candidates = mutableListOf<Long>()
        lines.forEachIndexed { i, l ->
            if (totalWords.containsMatchIn(l) && !notTotal.containsMatchIn(l)) {
                val here = amounts(l)
                // Totals are often printed on the next line on narrow receipts.
                candidates += here.ifEmpty { lines.getOrNull(i + 1)?.let(::amounts).orEmpty() }
            }
        }
        if (candidates.isNotEmpty()) return candidates.max()
        // No "total" label: the biggest amount with a decimal point or rupee sign.
        return lines.filter { it.contains('₹') || Regex("""(?i)\b(rs|inr)\b""").containsMatchIn(it) || Regex("""\d\.\d{2}\b""").containsMatchIn(it) }
            .flatMap(::amounts).maxOrNull()
    }

    private fun merchant(lines: List<String>): String? = lines.take(6).firstOrNull { l ->
        val letters = l.count { it.isLetter() }
        letters >= 3 && letters >= l.length / 2 && !skipMerchant.matches(l) && !totalWords.containsMatchIn(l)
    }?.let { l -> l.split(' ').joinToString(" ") { w -> if (w.length > 3 && w == w.uppercase()) w.lowercase().replaceFirstChar { it.uppercase() } else w } }

    private val monthNames = "jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec"
    private val datePatterns = listOf(
        Regex("""\b(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4}|\d{2})\b""") to "dmy",
        Regex("""\b(\d{4})[/\-.](\d{1,2})[/\-.](\d{1,2})\b""") to "ymd",
        Regex("""(?i)\b(\d{1,2})[\s\-]*($monthNames)[a-z]*[\s\-,']*(\d{4}|\d{2})\b""") to "dMy",
    )

    private fun date(text: String): LocalDate? {
        for ((re, kind) in datePatterns) {
            val m = re.find(text) ?: continue
            val g = m.groupValues
            val d = runCatching {
                when (kind) {
                    "dmy" -> LocalDate.of(year(g[3]), g[2].toInt(), g[1].toInt())
                    "ymd" -> LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())
                    else -> LocalDate.parse("${g[1].padStart(2, '0')} ${g[2].take(3).lowercase().replaceFirstChar { it.uppercase() }} ${year(g[3])}",
                        DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
                }
            }.getOrNull()
            if (d != null) return d
        }
        return null
    }

    private fun year(s: String) = if (s.length == 2) 2000 + s.toInt() else s.toInt()
}
