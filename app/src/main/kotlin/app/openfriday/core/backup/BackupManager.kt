package app.openfriday.core.backup

import android.content.Context
import android.content.Intent
import android.util.Base64
import app.openfriday.core.security.KeyWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.jsonArray
import androidx.room.withTransaction
import app.openfriday.core.db.AccountEntity
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.BudgetEntity
import app.openfriday.core.db.CategoryEntity
import app.openfriday.core.db.CategoryRuleEntity
import app.openfriday.core.db.MerchantEntity
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.db.TransactionEntity
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.WorkoutEntity
import app.openfriday.core.db.HealthLogEntity
import app.openfriday.core.db.ReminderEntity
import app.openfriday.core.db.InvestmentTxnEntity
import app.openfriday.core.db.PriceEntity
import app.openfriday.core.db.LiabilityEntity
import app.openfriday.core.db.NetWorthSnapshotEntity
import app.openfriday.core.db.GoalEntity
import app.openfriday.core.db.PriceAlertEntity
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupPayload(
    /** 1: database only. 2 (0.26): also lists, settings, SmartThings favourites and photos. */
    val formatVersion: Int = 1,
    val createdAt: Long,
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val merchants: List<MerchantEntity>,
    val transactions: List<TransactionEntity>,
    val rules: List<CategoryRuleEntity>,
    val budgets: List<BudgetEntity>,
    val bills: List<RecurringBillEntity>,
    val holdings: List<HoldingEntity> = emptyList(),
    val investmentTxns: List<InvestmentTxnEntity> = emptyList(),
    val prices: List<PriceEntity> = emptyList(),
    val liabilities: List<LiabilityEntity> = emptyList(),
    val netWorth: List<NetWorthSnapshotEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val priceAlerts: List<PriceAlertEntity> = emptyList(),
    val healthDaily: List<HealthDailyEntity> = emptyList(),
    val workouts: List<WorkoutEntity> = emptyList(),
    val healthLogs: List<HealthLogEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
    val taskReminders: List<app.openfriday.core.db.TaskReminderEntity> = emptyList(),
    val routines: List<app.openfriday.core.db.RoutineEntity> = emptyList(),
    val renewals: List<app.openfriday.core.db.RenewalEntity> = emptyList(),
    val splits: List<app.openfriday.core.db.SplitEntity> = emptyList(),
    val devices: List<app.openfriday.core.db.DeviceEntity> = emptyList(),
    val scenes: List<app.openfriday.core.db.SceneEntity> = emptyList(),
    /** Encrypted lists by name, as JSON text. Null in backups from before 0.26. */
    val lists: Map<String, String>? = null,
    val prefs: Map<String, Map<String, PrefValue>>? = null,
    /** Photos in Drive that belong to this backup ("vault/123.bin"), and the key (Base64) that opens them. */
    val photos: List<String> = emptyList(),
    val photoKey: String? = null,
) {
    /** What's inside, for the person to check: "1,204 payments, 12 habits…". */
    fun summary(): String {
        fun items(name: String) = lists?.get(name)?.let { runCatching { Json.parseToJsonElement(it).jsonArray.size }.getOrNull() } ?: 0
        return listOf(
            transactions.size to "payments", accounts.size to "accounts", bills.size to "bills", holdings.size to "investments",
            healthDaily.size to "days of health", healthLogs.size to "health entries", items("voice_journal") to "journal entries",
            items("habits") to "habits", items("document_vault_index") to "documents", items("warranties") to "warranties",
            items("money_owed") to "money owed", photos.size to "photos",
        ).filter { it.first > 0 }.joinToString(", ") { "%,d %s".format(it.first, it.second) }.ifEmpty { "nothing yet" }
    }
}

/** Exports the database to an encrypted file in Drive's appDataFolder, and restores from one. */
@Singleton
class BackupManager @Inject constructor(
    private val db: AppDatabase,
    private val drive: DriveClient,
    private val keys: DatabaseKeyStore,
    private val settings: SettingsRepository,
    private val extras: BackupExtras,
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(): BackupPayload = withContext(Dispatchers.IO) {
        val lists = extras.lists()
        val prefs = extras.prefs()
        db.withTransaction {
            BackupPayload(
                formatVersion = 2,
                lists = lists,
                prefs = prefs,
                devices = db.home().devices().map { it.copy(statusJson = null, online = null, statusAt = null) },
                scenes = db.home().scenes(),
                createdAt = System.currentTimeMillis(),
                accounts = db.accounts().all(),
                categories = db.categories().all(),
                merchants = db.merchants().all(),
                transactions = db.transactions().all(),
                rules = db.rules().all(),
                budgets = db.budgets().all(),
                bills = db.bills().all(),
                holdings = db.portfolio().allHoldings(),
                investmentTxns = db.portfolio().allTxns(),
                prices = db.portfolio().allPrices(),
                liabilities = db.portfolio().allLiabilities(),
                netWorth = db.portfolio().allSnapshots(),
                goals = db.portfolio().allGoals(),
                priceAlerts = db.portfolio().allAlerts(),
                healthDaily = db.health().allDaily(),
                workouts = db.health().allWorkouts(),
                healthLogs = db.health().allLogs(),
                reminders = db.health().allReminders(),
                taskReminders = db.life().allTaskReminders(),
                routines = db.life().routines(),
                renewals = db.life().renewals(),
                splits = db.life().splits(),
            )
        }
    }

    suspend fun backUp(token: String): DriveClient.DriveFile = withContext(Dispatchers.Default) {
        val passphrase = keys.backupPassphrase() ?: error("Set a backup passphrase first")
        val remote = drive.list(token)
        val photoKey = photoKey()
        val photos = uploadPhotos(token, photoKey, remote)
        val payload = export().copy(photos = photos, photoKey = Base64.encodeToString(photoKey, Base64.NO_WRAP))
        val bytes = BackupCrypto.encrypt(json.encodeToString(BackupPayload.serializer(), payload).toByteArray(), passphrase)
        // Open it again before it goes out: a backup that can't be opened is worse than an error now.
        open(bytes, passphrase)
        passphrase.fill(' ')
        val name = "openfriday-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".ofbk"
        val file = drive.upload(token, name, bytes)
        runCatching { prune(token) }
        settings.setLastBackupAt(System.currentTimeMillis())
        file
    }

    private fun open(blob: ByteArray, passphrase: CharArray): BackupPayload =
        json.decodeFromString(BackupPayload.serializer(), BackupCrypto.decrypt(blob, passphrase).decodeToString())

    /** Photos are encrypted with their own random key, which travels inside the passphrase-protected backup. */
    private fun photoKey(): ByteArray = keys.secret(PHOTO_KEY)?.let { Base64.decode(it, Base64.NO_WRAP) }
        ?: ByteArray(32).also { SecureRandom().nextBytes(it); keys.saveSecret(PHOTO_KEY, Base64.encodeToString(it, Base64.NO_WRAP)) }

    /** "vault/123.bin" is saved in Drive as "photo-<key id>-vault-123.ofph", so photos of another key never mix in. */
    private fun driveName(photo: String, key: ByteArray): String {
        val id = MessageDigest.getInstance("SHA-256").digest(key).take(4).joinToString("") { "%02x".format(it) }
        return "photo-$id-" + photo.replace('/', '-').removeSuffix(".bin") + ".ofph"
    }

    /** Uploads photos Drive doesn't have yet (each one only once) and returns the names of all that are there. */
    private suspend fun uploadPhotos(token: String, key: ByteArray, remote: List<DriveClient.DriveFile>): List<String> {
        val aes = SecretKeySpec(key, "AES")
        val there = remote.map { it.name }.toSet()
        val local = extras.photos()
        val done = local.mapNotNull { (name, file) ->
            if (driveName(name, key) !in there) {
                // A photo this phone itself can't open any more is skipped, not allowed to stop the backup.
                val plain = runCatching { keys.decrypt(file.readBytes()) }.getOrNull() ?: return@mapNotNull null
                drive.upload(token, driveName(name, key), KeyWrapper.encrypt(aes, plain))
            }
            name
        }
        prunePhotos(token, remote, local.keys.map { driveName(it, key) }.toSet())
        return done
    }

    /** A photo deleted on the phone stays in Drive for 40 days, as long as any kept backup may still need it. */
    private suspend fun prunePhotos(token: String, remote: List<DriveClient.DriveFile>, wanted: Set<String>) {
        val sp = context.getSharedPreferences("backup_photos", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val edit = sp.edit()
        wanted.forEach { if (sp.contains(it)) edit.remove(it) }
        remote.filter { it.name.endsWith(".ofph") && it.name !in wanted }.forEach { f ->
            val since = sp.getLong(f.name, 0L)
            if (since == 0L) edit.putLong(f.name, now)
            else if (now - since > 40 * 86_400_000L) runCatching { drive.delete(token, f.id) }.onSuccess { edit.remove(f.name) }
        }
        edit.apply()
    }

    private suspend fun prune(token: String) {
        val files = drive.list(token).filter { it.name.endsWith(".ofbk") }
        BackupRetention.toDelete(files.map { BackupRetention.Item(it.id, it.createdAtMillis) }, ZoneId.systemDefault())
            .forEach { runCatching { drive.delete(token, it.id) } }
    }

    suspend fun list(token: String) = drive.list(token).filter { it.name.endsWith(".ofbk") }

    /** Downloads a backup and opens it with the saved passphrase, changing nothing. Returns what's inside. */
    suspend fun check(token: String, fileId: String): String = withContext(Dispatchers.Default) {
        val passphrase = keys.backupPassphrase() ?: error("Set a backup passphrase first")
        val payload = open(drive.download(token, fileId), passphrase)
        val there = drive.list(token).map { it.name }.toSet()
        val key = payload.photoKey?.let { Base64.decode(it, Base64.NO_WRAP) }
        val missing = if (key == null) 0 else payload.photos.count { driveName(it, key) !in there }
        payload.summary() + (if (missing > 0) ". $missing photos are missing from Drive" else "")
    }

    /**
     * Replaces what's in the app with the backup's contents. Everything is downloaded and opened first, so a lost
     * connection or wrong passphrase changes nothing. Returns how many photos couldn't be brought back. The app has to
     * start again afterwards ([restartApp]), because screens and stores still hold the old data.
     */
    suspend fun restore(token: String, fileId: String, passphrase: CharArray): Int = withContext(Dispatchers.Default) {
        val blob = drive.download(token, fileId)
        val payload = open(blob, passphrase)
        val photoKey = payload.photoKey?.let { Base64.decode(it, Base64.NO_WRAP) }
        var missing = 0
        if (photoKey != null) {
            // Photo names are never reused, so saving them before the rest can't damage what's here.
            val aes = SecretKeySpec(photoKey, "AES")
            val remote = drive.list(token).associateBy { it.name }
            val here = extras.photos().keys
            payload.photos.filter { it !in here }.forEach { name ->
                val f = remote[driveName(name, photoKey)]
                val plain = f?.let { drive.download(token, it.id) }?.let { b -> runCatching { KeyWrapper.decrypt(aes, b) }.getOrNull() }
                if (plain == null) missing++ else extras.savePhoto(name, plain)
            }
        }
        withContext(Dispatchers.IO) {
            db.withTransaction {
                db.maintenance().clearBackedUpTables()
                with(db.portfolio()) {
                    clearTxns(); clearHoldings(); clearPrices(); clearLiabilities(); clearSnapshots(); clearGoals(); clearAlerts()
                }
                with(db.health()) { clearDaily(); clearWorkouts(); clearLogs(); clearReminders() }
                with(db.life()) { clearTaskReminders(); clearRoutines(); clearRenewals(); clearSplits() }
                db.categories().insertAll(payload.categories)
                db.accounts().insertAll(payload.accounts)
                db.merchants().insertAll(payload.merchants)
                db.transactions().insertAll(payload.transactions)
                db.rules().insertAll(payload.rules)
                db.budgets().insertAll(payload.budgets)
                db.bills().insertAll(payload.bills)
                with(db.portfolio()) {
                    insertGoals(payload.goals)
                    insertHoldings(payload.holdings)
                    insertTxns(payload.investmentTxns)
                    insertPrices(payload.prices)
                    insertLiabilities(payload.liabilities)
                    insertSnapshots(payload.netWorth)
                    insertAlerts(payload.priceAlerts)
                }
                with(db.health()) {
                    insertDailies(payload.healthDaily)
                    insertWorkouts(payload.workouts)
                    insertLogs(payload.healthLogs)
                    insertReminders(payload.reminders)
                }
                with(db.life()) {
                    insertTaskReminders(payload.taskReminders)
                    insertRoutines(payload.routines)
                    insertRenewals(payload.renewals)
                    insertSplits(payload.splits)
                }
                if (payload.devices.isNotEmpty()) with(db.home()) {
                    clearDevices(); clearScenes()
                    insertDevices(payload.devices); insertScenes(payload.scenes)
                }
            }
        }
        // Backups from before 0.26 have none of this: keep what's on the phone.
        payload.lists?.let { extras.restoreLists(it) }
        payload.prefs?.let { extras.restorePrefs(it) }
        payload.photoKey?.let { keys.saveSecret(PHOTO_KEY, it) }
        keys.saveBackupPassphrase(passphrase)
        settings.setBackupEnabled(true)
        context.getSharedPreferences("restore", Context.MODE_PRIVATE).edit().putBoolean(REARM, true).commit()
        missing
    }

    /** Starts the app again with the restored data. */
    fun restartApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch.component))
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val PHOTO_KEY = "backup_photo_key"
        private const val REARM = "rearm"

        /** True once after a restore: alarms, geofences and jobs must be set up from the restored data. */
        fun takeRearm(context: Context): Boolean {
            val sp = context.getSharedPreferences("restore", Context.MODE_PRIVATE)
            return sp.getBoolean(REARM, false).also { if (it) sp.edit().remove(REARM).commit() }
        }
    }
}
