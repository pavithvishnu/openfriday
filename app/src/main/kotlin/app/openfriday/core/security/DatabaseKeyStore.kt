package app.openfriday.core.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** Keeps the random 256-bit SQLCipher key, wrapped by the Keystore, in the app's private files. */
@Singleton
class DatabaseKeyStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val keyFile get() = File(context.noBackupFilesDir, "db.key")
    private val passphraseFile get() = File(context.noBackupFilesDir, "backup.pass")

    @Synchronized
    fun databaseKey(): ByteArray {
        val f = keyFile
        if (f.exists()) return KeyWrapper.unwrap(f.readBytes())
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        f.writeBytes(KeyWrapper.wrap(key))
        return key
    }

    /** The backup passphrase is kept wrapped so nightly backups can run without asking for it. */
    fun saveBackupPassphrase(passphrase: CharArray) {
        passphraseFile.writeBytes(KeyWrapper.wrap(String(passphrase).toByteArray(Charsets.UTF_8)))
    }

    fun backupPassphrase(): CharArray? =
        passphraseFile.takeIf { it.exists() }?.let { String(KeyWrapper.unwrap(it.readBytes()), Charsets.UTF_8).toCharArray() }

    fun hasBackupPassphrase(): Boolean = passphraseFile.exists()

    /** Other secrets (SmartThings token), wrapped by the Keystore like the database key. */
    fun saveSecret(name: String, value: String?) {
        val f = File(context.noBackupFilesDir, "secret_$name")
        if (value.isNullOrEmpty()) f.delete() else f.writeBytes(KeyWrapper.wrap(value.toByteArray(Charsets.UTF_8)))
    }

    fun secret(name: String): String? =
        File(context.noBackupFilesDir, "secret_$name").takeIf { it.exists() }?.let { String(KeyWrapper.unwrap(it.readBytes()), Charsets.UTF_8) }
}
