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
                db.categories().insertAll(payload.categories)
                db.accounts().insertAll(payload.accounts)
                db.merchants().insertAll(payload.merchants)
                db.transactions().insertAll(payload.transactions)
                db.rules().insertAll(payload.rules)
                db.budgets().insertAll(payload.budgets)
                db.bills().insertAll(payload.bills)
            }
        }
        keys.saveBackupPassphrase(passphrase)
        settings.setBackupEnabled(true)
    }
}
