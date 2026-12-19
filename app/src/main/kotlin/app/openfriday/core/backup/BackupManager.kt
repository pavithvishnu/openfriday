package app.openfriday.core.backup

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
)

/** Exports the database to an encrypted file in Drive's appDataFolder, and restores from one. */
@Singleton
class BackupManager @Inject constructor(
    private val db: AppDatabase,
    private val drive: DriveClient,
    private val keys: DatabaseKeyStore,
    private val settings: SettingsRepository,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(): BackupPayload = withContext(Dispatchers.IO) {
        db.withTransaction {
            BackupPayload(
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
        val payload = export()
        val bytes = BackupCrypto.encrypt(json.encodeToString(BackupPayload.serializer(), payload).toByteArray(), passphrase)
        passphrase.fill(' ')
        val name = "openfriday-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".ofbk"
        val file = drive.upload(token, name, bytes)
        prune(token)
        settings.setLastBackupAt(System.currentTimeMillis())
        file
    }

    private suspend fun prune(token: String) {
        val files = drive.list(token).filter { it.name.endsWith(".ofbk") }
        BackupRetention.toDelete(files.map { BackupRetention.Item(it.id, it.createdAtMillis) }, ZoneId.systemDefault())
            .forEach { runCatching { drive.delete(token, it.id) } }
    }

    suspend fun list(token: String) = drive.list(token).filter { it.name.endsWith(".ofbk") }

    /** Replaces everything in the database with the backup's contents. */
    suspend fun restore(token: String, fileId: String, passphrase: CharArray) = withContext(Dispatchers.Default) {
        val blob = drive.download(token, fileId)
        val payload = json.decodeFromString(BackupPayload.serializer(), BackupCrypto.decrypt(blob, passphrase).decodeToString())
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
            }
        }
        keys.saveBackupPassphrase(passphrase)
        settings.setBackupEnabled(true)
    }
}
