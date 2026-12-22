package app.openfriday.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets (the database key, the backup passphrase) with an AES key that lives in the
 * Android Keystore (hardware backed on Samsung phones) and never leaves it.
 */
object KeyWrapper {
    private const val ALIAS = "openfriday_wrap_v1"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    /** Replaced in unit tests, where there is no Android Keystore. */
    internal var keySource: () -> SecretKey = ::keystoreKey

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** Returns iv (12 bytes) followed by ciphertext. */
    fun wrap(plain: ByteArray): ByteArray = encrypt(keySource(), plain)

    fun unwrap(blob: ByteArray): ByteArray = decrypt(keySource(), blob)

    /** AES-GCM with any key: iv (12 bytes) followed by ciphertext. */
    fun encrypt(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    fun decrypt(key: SecretKey, blob: ByteArray, offset: Int = 0): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, offset, 12))
        return cipher.doFinal(blob, offset + 12, blob.size - offset - 12)
    }
}
