package app.openfriday.life

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.openfriday.assistant.DocFacts
import app.openfriday.core.security.DatabaseKeyStore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Photos of PAN, Aadhaar, RC, insurance and the like. Images and the text read from them stay on the phone,
 * encrypted, and are never sent to any AI. They leave it only inside your own encrypted Drive backup.
 */
@Singleton
class DocumentVault @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
) {
    @Serializable
    data class Doc(val id: Long, val title: String, val text: String, val added: Long = System.currentTimeMillis())

    private val json = Json { ignoreUnknownKeys = true }
    private val dir get() = File(context.noBackupFilesDir, "vault").apply { mkdirs() }

    /** Goes up when a deleted document is brought back, so an open screen can reload. */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun all(): List<Doc> = secrets.readable(INDEX) { json.decodeFromString<List<Doc>>(it) } ?: emptyList()
    private fun saveIndex(l: List<Doc>) = secrets.saveSecret(INDEX, json.encodeToString(l))

    suspend fun add(title: String, uri: Uri): Doc = withContext(Dispatchers.IO) {
        val bmp = decodeScaled(uri) ?: error("Couldn't open that photo")
        val text = runCatching {
            val r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try { r.process(InputImage.fromBitmap(bmp, 0)).await().text } finally { r.close() }
        }.getOrDefault("")
        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val doc = Doc(System.currentTimeMillis(), title.ifBlank { "Document" }, text)
        DatabaseKeyStore.writeSafely(File(dir, "${doc.id}.bin"), secrets.encrypt(bytes))
        saveIndex(all() + doc)
        doc
    }

    fun image(d: Doc): Bitmap? = runCatching {
        val b = secrets.decrypt(File(dir, "${d.id}.bin").readBytes())
        BitmapFactory.decodeByteArray(b, 0, b.size)
    }.getOrNull()

    fun rename(d: Doc, title: String) = saveIndex(all().map { if (it.id == d.id) it.copy(title = title) else it })

    fun delete(d: Doc) {
        val f = File(dir, "${d.id}.bin")
        val bytes = runCatching { f.readBytes() }.getOrNull()
        f.delete()
        saveIndex(all().filter { it.id != d.id })
        if (bytes != null) app.openfriday.ui.common.Undo.offer("Deleted ${d.title}") { DatabaseKeyStore.writeSafely(f, bytes); saveIndex(all() + d); changes.value++ }
    }

    fun answer(question: String): DocFacts.Answer = DocFacts.answer(question, all().map { DocFacts.Doc(it.title, it.text) })
    fun find(title: String): Doc? = all().firstOrNull { it.title == title }

    private fun decodeScaled(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    private companion object { const val INDEX = "document_vault_index" }
}
