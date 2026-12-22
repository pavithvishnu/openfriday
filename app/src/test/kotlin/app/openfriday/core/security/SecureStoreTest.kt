package app.openfriday.core.security

import android.content.Context
import android.content.ContextWrapper
import app.openfriday.core.backup.PrefValue
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

class SecureStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var dir: File
    private lateinit var context: Context
    private val text = String.serializer()

    @Before fun setUp() {
        dir = tmp.newFolder()
        context = object : ContextWrapper(null) { override fun getNoBackupFilesDir() = dir }
        KeyWrapper.keySource = { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
    }

    private fun keys() = DatabaseKeyStore(context)

    @Test fun savesAndReadsAfterARestart() {
        SecureStore(keys()).save("habits", text, listOf("walk", "read"))
        assertEquals(listOf("walk", "read"), SecureStore(keys()).list("habits", text))
        assertTrue("walk" !in File(dir, "secret_habits").readBytes().decodeToString())
    }

    @Test fun readsListsFromBeforeTheDataKey() {
        File(dir, "secret_habits").writeBytes(KeyWrapper.wrap("""["old"]""".toByteArray()))
        assertEquals(listOf("old"), SecureStore(keys()).list("habits", text))
    }

    @Test fun aDamagedListIsSetAsideAndThePreviousOneUsed() {
        val s = SecureStore(keys())
        s.save("journal", text, listOf("a"))
        s.save("journal", text, listOf("a", "b"))
        File(dir, "secret_journal").writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(listOf("a", "c"), s.update("journal", text) { it + "c" })
        assertArrayEquals(byteArrayOf(1, 2, 3), File(dir, "secret_journal.damaged").readBytes())
        assertEquals(listOf("a", "c"), s.list("journal", text))
    }

    @Test fun changesAtTheSameTimeAreAllKept() {
        val s = SecureStore(keys())
        (1..8).map { n -> thread { repeat(10) { i -> s.update("shopping", text) { it + "$n-$i" } } } }.forEach { it.join() }
        assertEquals(80, s.list("shopping", text).toSet().size)
    }

    @Test fun settingsKeepTheirTypes() {
        listOf(true, 5, 6L, 1.5f, 2.5, "x", setOf("a", "b")).forEach { assertEquals(it, PrefValue.of(it)!!.toAny()) }
    }
}
