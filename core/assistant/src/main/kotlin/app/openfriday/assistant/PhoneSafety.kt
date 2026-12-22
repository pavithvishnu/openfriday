package app.openfriday.assistant

/** The rules phone control can't be talked out of: which taps wait for the person, and whose screens stay on the phone. */
object PhoneSafety {
    /** Taps that commit money, messages or bookings always wait for the person. */
    fun needsOk(label: String) = Regex(
        """(?i)\b(?:pay|paid|send|sent|submit|confirm|place order|order now|buy|book|checkout|check out|proceed|transfer|withdraw|delete|remove|post|publish|share|request ride|request|subscribe|purchase|donate|accept|agree|call)\b""",
    ).containsMatchIn(label)

    private val sensitivePkgs = setOf(
        "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp", "com.dreamplug.androidapp",
        "com.csam.icici.bank.imobile", "com.snapwork.hdfc", "com.hdfcbank.payzapp", "com.canarabank.mobility", "com.sbi.lotusintouch",
        "com.samsung.android.spay", "com.nextbillion.groww", "in.indwealth", "com.zerodha.kite3", "com.mobikwik_new", "com.freecharge.android",
        "com.sec.android.app.shealth", "com.google.android.apps.fitness", "com.google.android.apps.healthdata", "com.fitbit.FitbitMobile",
        "com.android.vending.billing",
    )

    fun isSensitive(pkg: String) = pkg in sensitivePkgs || Regex("(?i)bank|upi|wallet|pay\\b|health|insurance|loan|mutualfund|demat").containsMatchIn(pkg)

    /** Chat, mail and social apps: other people's words are on screen, and Enter may send. */
    fun isPersonal(pkg: String) = Regex("(?i)whatsapp|telegram|messag|\\bmms\\b|android\\.gm\\b|outlook|mail|signal|securesms|instagram|facebook|orca|slack|teams|discord|snapchat|linkedin|twitter|dialer|contacts|calendar")
        .containsMatchIn(pkg)
}
