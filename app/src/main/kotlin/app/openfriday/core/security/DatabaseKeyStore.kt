package app.openfriday.core.security

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the random 256-bit SQLCipher key, wrapped by the Keystore, in the app's private files, plus the app's other
 * secrets and encrypted lists.
 *
 * Secrets are written to a temporary file and renamed, so a crash can't leave half a file, and the version before
 * the last change is kept as "<name>.prev". A file that can't be read is set aside as "<name>.damaged", never
 * overwritten.
 */
@Singleton
class DatabaseKeyStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val dir: File get() = context.noBackupFilesDir
    private val keyFile get() = File(dir, "db.key")
    private val passphraseFile get() = File(dir, "backup.pass")

    @Synchronized
    fun databaseKey(): ByteArray {
        val f = keyFile
        if (f.exists()) return KeyWrapper.unwrap(f.readBytes())
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        writeSafely(f, KeyWrapper.wrap(key))
        return key
    }

    /**
     * The key for lists and files. Only this key goes through the (slow) hardware Keystore, once per start; the data
     * itself is encrypted in software with it.
     */
    private val dataKey: SecretKey by lazy {
        val f = File(dir, "data.key")
        val raw = if (f.exists()) KeyWrapper.unwrap(f.readBytes())
        else ByteArray(32).also { SecureRandom().nextBytes(it); writeSafely(f, KeyWrapper.wrap(it)) }
        SecretKeySpec(raw, "AES")
    }

    /** The backup passphrase is kept wrapped so nightly backups can run without asking for it. */
    fun saveBackupPassphrase(passphrase: CharArray) =
        writeSafely(passphraseFile, KeyWrapper.wrap(String(passphrase).toByteArray(Charsets.UTF_8)))

    fun backupPassphrase(): CharArray? =
        passphraseFile.takeIf { it.exists() }?.let { String(KeyWrapper.unwrap(it.readBytes()), Charsets.UTF_8).toCharArray() }

    fun hasBackupPassphrase(): Boolean = passphraseFile.exists()

    private fun file(name: String) = File(dir, "secret_$name")
    private fun previous(name: String) = File(dir, "secret_$name.prev")

    /** Other secrets (SmartThings token) and encrypted lists. */
    @Synchronized
    fun saveSecret(name: String, value: String?) {
        val f = file(name)
        if (value.isNullOrEmpty()) { f.delete(); previous(name).delete(); return }
        // Keep the last readable version; a damaged file was already set aside by [secret].
        if (f.exists()) runCatching { f.copyTo(previous(name), overwrite = true) }
        writeSafely(f, encrypt(value.toByteArray(Charsets.UTF_8)))
    }

    fun secret(name: String): String? = readable(name) { it }

    /**
     * Reads a secret and turns it into a value with [parse]. If the file can't be decrypted or parsed, it is kept as
     * "<name>.damaged" and the version before it is used. Null when there is nothing (readable) saved.
     */
    @Synchronized
    fun <T : Any> readable(name: String, parse: (String) -> T): T? {
        val f = file(name)
        if (!f.exists()) return null
        fun attempt(from: File) = runCatching { parse(String(decrypt(from.readBytes()), Charsets.UTF_8)) }
        // The Keystore sometimes fails once under load, so try twice before giving up on a file.
        val first = attempt(f).let { if (it.isFailure) attempt(f) else it }
        first.onSuccess { return it }
        Log.w("DatabaseKeyStore", "$name couldn't be read: ${first.exceptionOrNull()?.javaClass?.simpleName}")
        runCatching { f.copyTo(File(dir, "secret_$name.damaged"), overwrite = true) }
        val prev = previous(name)
        if (prev.exists()) attempt(prev).onSuccess { prev.copyTo(f, overwrite = true); return it }
        return null
    }

    /** Encrypts bytes for storage (document photos and lists). */
    fun encrypt(plain: ByteArray): ByteArray = MAGIC + KeyWrapper.encrypt(dataKey, plain)

    /** Opens anything saved by [encrypt], and files from before 0.26 that used the Keystore key directly. */
    fun decrypt(blob: ByteArray): ByteArray =
        if (blob.size > MAGIC.size + 12 && MAGIC.indices.all { blob[it] == MAGIC[it] }) KeyWrapper.decrypt(dataKey, blob, MAGIC.size)
        else KeyWrapper.unwrap(blob)

    companion object {
        private val MAGIC = "OFD2".toByteArray()

        /** Writes to a temporary file, flushes it to storage and renames it over [f]. */
        fun writeSafely(f: File, bytes: ByteArray) {
            val tmp = File(f.parentFile, f.name + ".tmp")
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            if (!tmp.renameTo(f)) { tmp.delete(); throw IOException("Couldn't save ${f.name}") }
        }
    }
}
