package app.openfriday.portfolio.data

import android.content.Context
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.finance.AssetClass
import app.openfriday.parsing.EpfParser
import app.openfriday.parsing.Money
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps one EPF holding per PF account (member ID) up to date from EPFO's SMS and the passbook PDF. Between updates
 * the balance grows at [DEFAULT_RATE] like any other EPF holding.
 */
@Singleton
class EpfSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
) {
    private val dao get() = db.portfolio()
    private val mutex = Mutex()
    private val prefs get() = context.getSharedPreferences("epf", Context.MODE_PRIVATE)

    /** True when the SMS was an EPFO balance message (handled here, so it isn't an expense). */
    suspend fun onSms(sender: String, body: String, receivedAt: Long, quiet: Boolean): Boolean {
        if (!EpfParser.isEpfoSender(sender)) return false
        val sms = EpfParser.parseSms(sender, body) ?: return true // OTPs and notices: nothing to record
        val received = Instant.ofEpochMilli(receivedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        mutex.withLock {
            when (sms) {
                is EpfParser.Balance -> {
                    // Only the newest balance SMS counts, so re-reading old messages can't move it backwards.
                    if (receivedAt < prefs.getLong("last_${sms.key}", 0)) return true
                    prefs.edit().putLong("last_${sms.key}", receivedAt).apply()
                    val h = upsert(sms.key, sms.balancePaise, received, null)
                    if (!quiet) notifyUpdate(h, sms.balancePaise, sms.contributionPaise)
                }
                is EpfParser.Interest -> {
                    val flag = "int_${sms.key}_${sms.asOf.year}"
                    if (prefs.getBoolean(flag, false)) return true
                    prefs.edit().putBoolean(flag, true).apply()
                    val h = holdingFor(sms.key)
                    val since = h?.manualValueDate?.let(LocalDate::parse)
                    if (h?.manualValuePaise != null && since != null && since.isAfter(sms.asOf)) {
                        // A newer monthly balance is stored, from before the interest landed: add the interest to it.
                        save(h.copy(manualValuePaise = h.manualValuePaise + sms.interestPaise, updatedAt = System.currentTimeMillis()))
                    } else {
                        upsert(sms.key, sms.closingPaise, sms.asOf, null)
                    }
                }
            }
        }
        return true
    }

    /** Imports a passbook PDF's text. Returns a one-line summary, or null if it isn't a passbook. */
    suspend fun importPassbook(text: String): String? {
        val p = EpfParser.parsePassbook(text) ?: return null
        mutex.withLock {
            val existing = holdingFor(p.key)
            // A newer SMS balance wins over an older passbook.
            val newer = existing?.manualValueDate?.let(LocalDate::parse)?.isAfter(p.asOf) == true
            if (!newer) upsert(p.key, p.balancePaise, p.asOf, p.establishment)
            else if (p.establishment != null && existing != null && existing.name == defaultName(p.key)) {
                save(existing.copy(name = "EPF · ${p.establishment}"))
            }
            val bal = Money.formatInr(p.balancePaise, false)
            return if (newer) "EPF ••${p.key}: an EPFO SMS after this passbook is already applied, so the balance stays."
            else "EPF ••${p.key}: balance $bal as of ${p.asOf}${if (existing == null) " (new holding)" else ""}."
        }
    }

    /** The first time only: reads every EPFO SMS in the inbox, oldest first. */
    suspend fun scanOnce() { if (!prefs.getBoolean("scanned", false)) scanInbox() }

    suspend fun scanInbox(): Int = withContext(Dispatchers.IO) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_SMS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return@withContext 0
        var n = 0
        context.contentResolver.query(
            android.provider.Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date"),
            "address LIKE ?", arrayOf("%EPFO%"), "date ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val sender = c.getString(0) ?: continue
                val body = c.getString(1) ?: continue
                if (runCatching { onSms(sender, body, c.getLong(2), quiet = true) }.getOrDefault(false)) n++
            }
        }
        prefs.edit().putBoolean("scanned", true).apply()
        n
    }

    private fun defaultName(key: String) = "EPF ••$key"

    private suspend fun holdingFor(key: String): HoldingEntity? {
        val epf = dao.allHoldings().filter { it.assetClass == AssetClass.EPF.name }
        epf.firstOrNull { it.folioOrDemat == key }?.let { return it }
        // Adopt a single EPF holding that was added by hand before, rather than counting it twice.
        val manual = epf.filter { it.folioOrDemat == null && !it.closed }
        return if (manual.size == 1 && epf.none { it.folioOrDemat != null }) manual.first() else null
    }

    private suspend fun upsert(key: String, balancePaise: Long, asOf: LocalDate, establishment: String?): HoldingEntity {
        val existing = holdingFor(key)
        val name = establishment?.let { "EPF · $it" }
        val h = if (existing == null) {
            HoldingEntity(
                assetClass = AssetClass.EPF.name, name = name ?: defaultName(key), folioOrDemat = key, platform = "EPFO",
                manualValuePaise = balancePaise, manualValueDate = asOf.toString(), investedPaise = balancePaise,
                ratePct = DEFAULT_RATE, counts80c = true,
            )
        } else {
            existing.copy(
                name = if (name != null && (existing.name == defaultName(key) || existing.name == AssetClass.EPF.label)) name else existing.name,
                folioOrDemat = key, platform = existing.platform ?: "EPFO",
                manualValuePaise = balancePaise, manualValueDate = asOf.toString(),
                // Gains on EPF are interest since the last statement, so the cost moves with each update.
                investedPaise = balancePaise, ratePct = existing.ratePct ?: DEFAULT_RATE, closed = false,
                updatedAt = System.currentTimeMillis(),
            )
        }
        return if (existing == null) h.copy(id = dao.insertHolding(h)) else h.also { save(it) }
    }

    private suspend fun save(h: HoldingEntity) = dao.updateHolding(h)

    private suspend fun notifyUpdate(h: HoldingEntity, balancePaise: Long, contributionPaise: Long?) {
        val hide = settings.current().hideAmounts
        fun inr(p: Long) = if (hide) "₹•••" else Money.formatInr(p, false)
        val text = buildString {
            contributionPaise?.let { append("${inr(it)} credited. ") }
            append("Balance ${inr(balancePaise)}.")
        }
        notifier.post(Notifier.Channel.TRANSACTIONS, 7_950_000 + Math.floorMod(h.folioOrDemat.hashCode(), 1000), "${h.name} updated", text,
            route = "holding/${h.id}")
    }

    companion object { const val DEFAULT_RATE = 8.25 }
}
