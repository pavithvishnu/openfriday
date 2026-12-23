package app.openfriday.vision

import app.openfriday.parsing.ScanSorter

/**
 * Carries one camera reading to the form that will save it. The form takes it once and shows it for the person to
 * check; nothing is stored until they save. Kept in memory only.
 */
object ScanHandoff {
    /** [photo] is a cached JPEG of the warranty card or bill, to go with the warranty if it's saved. */
    class Pending(val scan: ScanSorter.Scan, val photo: android.net.Uri? = null)

    private var pending: Pending? = null
    fun offer(p: Pending) { pending = p }
    fun take(kind: ScanSorter.Kind): Pending? = pending?.takeIf { it.scan.kind == kind }?.also { pending = null }
}
