package app.openfriday.core.backup

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup file format (all encryption happens on the phone, so Google cannot read it):
 *
 *   "OFBK" | version (1 byte) | argon2 memory KiB (4) | iterations (4) | salt (16) | iv (12) | AES-256-GCM(gzip(json))
 *
 * The key comes from the backup passphrase through Argon2id.
 */
object BackupCrypto {
    private val MAGIC = "OFBK".toByteArray()
    private const val VERSION: Byte = 1
    const val DEFAULT_MEMORY_KIB = 65_536
    const val DEFAULT_ITERATIONS = 3

    class WrongPassphraseException : Exception("Wrong passphrase or damaged backup")

    fun deriveKey(passphrase: CharArray, salt: ByteArray, memoryKib: Int, iterations: Int): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withSalt(salt)
            .withMemoryAsKB(memoryKib)
            .withIterations(iterations)
            .withParallelism(1)
            .build()
        val gen = Argon2BytesGenerator().apply { init(params) }
        val out = ByteArray(32)
        gen.generateBytes(passphrase, out)
        return out
    }

    fun encrypt(
        plain: ByteArray,
        passphrase: CharArray,
        memoryKib: Int = DEFAULT_MEMORY_KIB,
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val key = deriveKey(passphrase, salt, memoryKib, iterations)
        val header = ByteBuffer.allocate(4 + 1 + 4 + 4 + 16 + 12)
            .put(MAGIC).put(VERSION).putInt(memoryKib).putInt(iterations).put(salt).put(iv).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(gzip(plain))
    }

    fun decrypt(blob: ByteArray, passphrase: CharArray): ByteArray {
        require(blob.size > 41 && blob.copyOfRange(0, 4).contentEquals(MAGIC)) { "Not an Openfriday backup" }
        val buf = ByteBuffer.wrap(blob)
        buf.position(4)
        val version = buf.get()
        require(version == VERSION) { "Unsupported backup version $version" }
        val memory = buf.int
        val iterations = buf.int
        val salt = ByteArray(16).also { buf.get(it) }
        val iv = ByteArray(12).also { buf.get(it) }
        val headerLen = buf.position()
        val key = deriveKey(passphrase, salt, memory, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(blob, 0, headerLen)
        val plain = try {
            cipher.doFinal(blob, headerLen, blob.size - headerLen)
        } catch (e: AEADBadTagException) {
            throw WrongPassphraseException()
        }
        return gunzip(plain)
    }

    private fun gzip(data: ByteArray): ByteArray =
        ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(data) } }.toByteArray()

    private fun gunzip(data: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
}
