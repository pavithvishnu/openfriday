package app.openfriday.parsing

import java.math.BigDecimal
import java.math.RoundingMode

/** Money helpers. All amounts are whole paise (1 rupee = 100 paise) held in a Long. */
object Money {

    /** Parses "1,250.50", "1250", "1,25,000.5" into paise. Returns null if it is not a number. */
    fun parseToPaise(raw: String): Long? {
        val cleaned = raw.replace(",", "").replace(" ", "").trimEnd('.')
        if (cleaned.isEmpty()) return null
        return try {
            BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
        } catch (e: NumberFormatException) {
            null
        } catch (e: ArithmeticException) {
            null
        }
    }

    /**
     * Formats paise as Indian rupees with lakh/crore grouping: 12345678 -> "₹1,23,456.78".
     * [showPaise] false drops the decimals (rounded half up).
     */
    fun formatInr(paise: Long, showPaise: Boolean = true): String {
        val negative = paise < 0
        val abs = kotlin.math.abs(paise)
        val rupees: Long
        val fraction: Long
        if (showPaise) {
            rupees = abs / 100
            fraction = abs % 100
        } else {
            rupees = (abs + 50) / 100
            fraction = 0
        }
        val grouped = groupIndian(rupees.toString())
        val body = if (showPaise) "$grouped.${fraction.toString().padStart(2, '0')}" else grouped
        return (if (negative) "-₹" else "₹") + body
    }

    /** Groups digits the Indian way: last three, then pairs. */
    internal fun groupIndian(digits: String): String {
        if (digits.length <= 3) return digits
        val last3 = digits.takeLast(3)
        var rest = digits.dropLast(3)
        val parts = ArrayDeque<String>()
        while (rest.length > 2) {
            parts.addFirst(rest.takeLast(2))
            rest = rest.dropLast(2)
        }
        if (rest.isNotEmpty()) parts.addFirst(rest)
        return parts.joinToString(",") + "," + last3
    }
}
