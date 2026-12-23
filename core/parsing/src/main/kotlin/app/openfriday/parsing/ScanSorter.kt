package app.openfriday.parsing

import java.time.LocalDate
import java.time.YearMonth

/** Decides what the camera is looking at from the printed words: a bill, a warranty card or a medicine strip. */
object ScanSorter {
    enum class Kind(val label: String) { BILL("Bill"), WARRANTY("Warranty"), MEDICINE("Medicine") }

    /** What could be read. [name] is the shop, product or medicine; [months] is a warranty's length; [expires] a medicine's. */
    data class Scan(
        val kind: Kind, val name: String? = null, val totalPaise: Long? = null, val date: LocalDate? = null,
        val shop: String? = null, val months: Int? = null, val expires: YearMonth? = null,
    ) {
        /** Enough was read to be worth showing. */
        val useful get() = when (kind) { Kind.BILL -> totalPaise != null; Kind.WARRANTY -> name != null || months != null; Kind.MEDICINE -> name != null }
    }

    private val warranty = Regex("""(?i)\b(warranty|guarantee)\b""")
    private val total = Regex("""(?i)\b(grand\s*total|net\s*(?:amount|payable)|total|amount\s*(?:payable|due|paid)|to\s*pay)\b""")
    private val dose = Regex("""(?i)\b\d+(?:\.\d+)?\s?(?:mg|mcg|ml|iu|%\s*w/w)\b""")
    private val pack = Regex("""(?i)\b(tablets?|capsules?|syrup|ointment|drops|suspension|schedule\s*h1?|dosage|physician|i\.?p\.?|b\.?p\.?)\b""")
    private val batch = Regex("""(?i)\b(batch|b\.?\s*no|mfg|mfd|exp(?:iry)?)\b""")

    fun kindOf(text: String): Kind {
        val med = (if (dose.containsMatchIn(text)) 2 else 0) + (if (pack.containsMatchIn(text)) 1 else 0) + (if (batch.containsMatchIn(text)) 1 else 0)
        val hasTotal = total.containsMatchIn(text)
        return when {
            warranty.containsMatchIn(text) && !hasTotal -> Kind.WARRANTY
            med >= 3 && !hasTotal -> Kind.MEDICINE
            else -> Kind.BILL
        }
    }

    /** Reads [text]; [asKind] overrides the guess when the person picked what it is. */
    fun read(text: String, asKind: Kind? = null): Scan {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val receipt = ReceiptParser.parse(text)
        return when (val k = asKind ?: kindOf(text)) {
            Kind.BILL -> Scan(k, receipt.merchant, receipt.totalPaise, receipt.date, shop = receipt.merchant)
            Kind.WARRANTY -> Scan(k, product(lines), receipt.totalPaise.takeIf { total.containsMatchIn(text) }, receipt.date, shop = shop(lines), months = months(text))
            Kind.MEDICINE -> Scan(k, medicine(lines), expires = expiry(text))
        }
    }

    private val numberWords = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "ten" to 10, "twelve" to 12, "eighteen" to 18, "twenty four" to 24)
    private val length = Regex("""(?i)\b(\d{1,2}|one|two|three|four|five|six|ten|twelve|eighteen|twenty[ -]four)\s*(?:\(\w+\)\s*)?[- ]?(years?|yrs?|months?|mths?)\b""")

    /** Warranty length: the period printed nearest to the word "warranty". */
    private fun months(text: String): Int? {
        val at = warranty.findAll(text).map { it.range.first }.toList()
        return length.findAll(text).mapNotNull { m ->
            val n = m.groupValues[1].lowercase().replace('-', ' ').let { it.toIntOrNull() ?: numberWords[it] } ?: return@mapNotNull null
            val months = if (m.groupValues[2].lowercase().startsWith("y")) n * 12 else n
            if (months !in 1..180) null else months to (at.minOfOrNull { kotlin.math.abs(it - m.range.first) } ?: 0)
        }.minByOrNull { it.second }?.first
    }

    private fun labelled(lines: List<String>, label: Regex): String? {
        lines.forEachIndexed { i, l ->
            val m = label.find(l) ?: return@forEachIndexed
            val rest = l.substring(m.range.last + 1).trim(' ', ':', '-', '.', '=')
            (rest.ifBlank { lines.getOrNull(i + 1).orEmpty() }).takeIf { it.count(Char::isLetterOrDigit) >= 2 }?.let { return it.take(60) }
        }
        return null
    }

    private val productLabel = Regex("""(?i)^\s*(?:product(?:\s*name)?|item|model(?:\s*(?:name|no\.?|number))?|description)\b""")
    private val shopLabel = Regex("""(?i)^\s*(?:dealer(?:'?s)?(?:\s*name)?|sold\s*by|purchased\s*from|shop|store|seller)\b""")
    private fun shop(lines: List<String>) = labelled(lines, shopLabel)?.let(::tidy)

    private val dull = Regex("""(?i)warranty|guarantee|card|certificate|congratulations|thank|customer|serial|invoice|date|terms|conditions|www\.|@""")
    private fun product(lines: List<String>): String? = (labelled(lines, productLabel)
        ?: lines.take(8).firstOrNull { l -> l.count(Char::isLetter) >= 3 && l.count(Char::isLetter) >= l.length / 2 && !dull.containsMatchIn(l) && !length.containsMatchIn(l) })?.let(::tidy)

    private val notName = Regex("""(?i)\b(each|contains|composition|dosage|store|keep|batch|b\.?\s*no|mfg|mfd|exp|mrp|schedule|warning|physician|manufactured|marketed|lic|tablets?\s*i\.?p|capsules?\s*i\.?p|coated)\b""")

    /** The brand with its strength ("Dolo 650"), or the line that carries the dose. */
    private fun medicine(lines: List<String>): String? {
        val good = lines.filter { l -> l.count(Char::isLetter) in 3..40 && !notName.containsMatchIn(l) && l.length <= 45 }
        val strength = lines.firstNotNullOfOrNull { dose.find(it)?.value }
        val brand = good.firstOrNull { l -> Regex("""^[A-Za-z][A-Za-z-]{2,}\s*-?\s*\d{2,4}\b""").containsMatchIn(l) } ?: good.firstOrNull { dose.containsMatchIn(it) } ?: good.firstOrNull() ?: return null
        val name = tidy(brand)
        return if (name.any(Char::isDigit) || strength == null) name else "$name $strength"
    }

    private fun tidy(s: String): String = s.trim().trim('®', '™', '*', '.', ',', ':').replace(Regex("""[®™]|\s+"""), " ").replace(Regex(" +"), " ").trim()
        .split(' ').joinToString(" ") { w -> if (w.length > 3 && w.all { it.isUpperCase() || !it.isLetter() } && w.none(Char::isDigit)) w.lowercase().replaceFirstChar(Char::uppercase) else w }.take(60)

    private val monthsByName = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val expiryPattern = Regex("""(?i)\bexp(?:iry)?\.?\s*(?:date|dt)?\s*[.:\-]*\s*(?:(\d{1,2})\s*[/.\-]\s*)?(\d{1,2}|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s*[/.\-,' ]\s*(\d{4}|\d{2})\b""")

    private fun expiry(text: String): YearMonth? = expiryPattern.findAll(text).firstNotNullOfOrNull { m ->
        val mon = m.groupValues[2].lowercase().let { it.toIntOrNull() ?: (monthsByName.indexOf(it) + 1) }
        val year = m.groupValues[3].toInt().let { if (it < 100) 2000 + it else it }
        if (mon in 1..12 && year in 2015..2060) YearMonth.of(year, mon) else null
    }
}
