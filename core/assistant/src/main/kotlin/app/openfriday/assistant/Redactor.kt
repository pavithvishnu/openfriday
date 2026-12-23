package app.openfriday.assistant

/**
 * Masks secrets and the owner's name before text goes to a cloud model, and puts the name back in the answer.
 * OTPs, card numbers (Luhn-checked), API keys and tokens, UPI IDs, Aadhaar and PAN numbers and long account
 * numbers are replaced with short labels such as "[card]". Plain emails, amounts, dates and phone numbers stay.
 */
object Redactor {
    const val NAME = "[name]"

    private val apiKey = Regex(
        """\b(?:sk-(?:or-|ant-)?[A-Za-z0-9_\-]{16,}|nvapi-[A-Za-z0-9_\-]{16,}|AIza[0-9A-Za-z_\-]{30,}|gh[pousr]_[A-Za-z0-9]{20,}|xox[abprs]-[A-Za-z0-9\-]{10,}|hf_[A-Za-z0-9]{20,}|eyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,})""",
    )
    private val bearer = Regex("""(?i)\b(bearer|token|api[ _-]?key|secret|password|passwd|pwd)(\s*[:=]?\s*)(\S{6,})""")
    private val longSecret = Regex("""\b(?=[A-Za-z0-9_\-]*\d)(?=[A-Za-z0-9_\-]*[A-Za-z])[A-Za-z0-9_\-]{32,}\b""")
    private val otp = Regex("""(?i)\b(otp|one[- ]time (?:password|code)|verification code|security code|passcode|pin|cvv|code)(\D{0,24}?)(\d{3,8})\b""")
    private val otpAfter = Regex("""(?i)\b(\d{4,8})(\s+is your\s+(?:otp|one[- ]time|verification|login|security)\b)""")
    private val card = Regex("""\b(?:\d[ \-]?){12,18}\d\b""")
    private val aadhaar = Regex("""\b[2-9]\d{3}[ \-]?\d{4}[ \-]?\d{4}\b""")
    private val pan = Regex("""\b[A-Z]{5}\d{4}[A-Z]\b""")
    private val upi = Regex("""\b[A-Za-z0-9.\-_]{2,64}@[A-Za-z]{2,32}\b(?!\.[A-Za-z])""")
    private val account = Regex("""\b\d{11,18}\b""")

    /** Masked copy of [text]; [names] are the owner's full and first name, matched as whole words. */
    fun clean(text: String, names: List<String> = emptyList()): String {
        var t = text
        t = apiKey.replace(t, "[key]")
        t = bearer.replace(t) { m -> m.groupValues[1] + m.groupValues[2] + "[secret]" }
        t = otpAfter.replace(t) { m -> "[code]" + m.groupValues[2] }
        t = otp.replace(t) { m -> m.groupValues[1] + m.groupValues[2] + "[code]" }
        t = card.replace(t) { m -> if (luhn(m.value)) "[card]" else m.value }
        t = aadhaar.replace(t) { m -> if (m.value.count { it.isDigit() } == 12 && (m.value.contains(' ') || m.value.contains('-') || m.value.length == 12)) "[aadhaar]" else m.value }
        t = pan.replace(t, "[pan]")
        t = upi.replace(t, "[upi id]")
        t = account.replace(t, "[account no]")
        t = longSecret.replace(t, "[key]")
        names.map { it.trim() }.filter { it.length >= 2 }.sortedByDescending { it.length }.distinct().forEach { n ->
            t = Regex("""(?i)(?<![\p{L}\p{N}])${Regex.escape(n)}(?![\p{L}\p{N}])""").replace(t, NAME)
        }
        return t
    }

    private val money = Regex("""(?i)(?:₹|\bRs\.?|\bINR)\s?-?\d[\d,]*(?:\.\d+)?(?:\s?(?:lakhs?|crores?|cr|k|l)\b)?|\b\d[\d,]*(?:\.\d+)?\s?(?:rupees|lakhs?|crores?)\b""")

    /** For "Hide amounts": money in an answer a model wrote. */
    fun hideAmounts(text: String): String = money.replace(text, "₹•••")

    /** Puts the owner's name back where a cloud model wrote the placeholder. */
    fun restore(text: String, name: String): String =
        if (name.isBlank()) text.replace(NAME, "you") else text.replace(NAME, name).replace("[Name]", name).replace("[NAME]", name)

    /** The owner's full name and first name, for [clean]. */
    fun namesOf(full: String): List<String> = listOf(full.trim(), full.trim().substringBefore(' ')).filter { it.length >= 2 }.distinct()

    private fun luhn(s: String): Boolean {
        val d = s.filter { it.isDigit() }
        if (d.length !in 15..19) return false
        var sum = 0
        d.reversed().forEachIndexed { i, c ->
            var x = c - '0'
            if (i % 2 == 1) { x *= 2; if (x > 9) x -= 9 }
            sum += x
        }
        return sum % 10 == 0
    }
}
