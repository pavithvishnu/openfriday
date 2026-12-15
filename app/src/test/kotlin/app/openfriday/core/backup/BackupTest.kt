package app.openfriday.core.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BackupCryptoTest {
    private val small = 1024 // KiB, keeps the test fast; the app uses 64 MiB

    @Test fun roundTrip() {
        val data = "{\"hello\":\"world\"}".repeat(100).toByteArray()
        val blob = BackupCrypto.encrypt(data, "correct horse".toCharArray(), small, 2)
        assertNotEquals(data.toList(), blob.toList())
        assertArrayEquals(data, BackupCrypto.decrypt(blob, "correct horse".toCharArray()))
    }

    @Test(expected = BackupCrypto.WrongPassphraseException::class)
    fun wrongPassphrase() {
        val blob = BackupCrypto.encrypt("x".toByteArray(), "one passphrase".toCharArray(), small, 2)
        BackupCrypto.decrypt(blob, "another one".toCharArray())
    }

    @Test(expected = BackupCrypto.WrongPassphraseException::class)
    fun tamperedHeaderIsRejected() {
        val blob = BackupCrypto.encrypt("x".toByteArray(), "pass".toCharArray(), small, 2)
        blob[20] = (blob[20] + 1).toByte() // inside the salt
        BackupCrypto.decrypt(blob, "pass".toCharArray())
    }
}

class BackupRetentionTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(date: LocalDate, hour: Int = 2) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun keepsSevenDailyAndFourWeekly() {
        val today = LocalDate.of(2026, 12, 15)
        val items = (0 until 60).map { BackupRetention.Item("d$it", at(today.minusDays(it.toLong()))) } +
            BackupRetention.Item("extra-today", at(today, 1))
        val deleted = BackupRetention.toDelete(items, zone).map { it.id }.toSet()
        val kept = items.map { it.id }.filterNot { it in deleted }
        assertEquals(11, kept.size)
        (0 until 7).forEach { assert("d$it" in kept) }
        assert("extra-today" in deleted)
    }
}
