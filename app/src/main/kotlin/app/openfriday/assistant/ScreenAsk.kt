package app.openfriday.assistant

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import app.openfriday.parsing.Money
import app.openfriday.parsing.ReceiptParser
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "What's this?": reads the text on the latest screenshot (or something shared to Friday) on the phone, and
 * explains it with the on-device model. The screen's text is never sent to a cloud AI.
 */
@Singleton
class ScreenAsk @Inject constructor(@ApplicationContext private val context: Context, private val nano: GeminiNano, private val onDevice: OnDevice) {
    fun canReadScreenshots() = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The newest screenshot from the last 15 minutes. */
    fun latestScreenshot(): Uri? = runCatching {
        val since = System.currentTimeMillis() / 1000 - 15 * 60
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DATE_ADDED} >= ?",
            arrayOf("%Screenshots%", since.toString()),
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
    }.getOrNull()

    suspend fun textOf(uri: Uri): String = textOf(ImageDecoder.createSource(context.contentResolver, uri))
    suspend fun textOf(file: java.io.File): String = textOf(ImageDecoder.createSource(file)).also { file.delete() }

    private suspend fun textOf(src: ImageDecoder.Source): String = withContext(Dispatchers.IO) {
        val bmp = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = info.size
            val scale = minOf(1f, 2000f / maxOf(s.width, s.height))
            d.setTargetSize((s.width * scale).toInt(), (s.height * scale).toInt())
        }.copy(Bitmap.Config.ARGB_8888, false)
        val r = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try { r.process(InputImage.fromBitmap(bmp, 0)).await().text } finally { r.close() }
    }

    /** A short explanation of [text], or what was found in it when the on-device model isn't ready. */
    suspend fun explain(text: String, question: String = "What is this?"): String {
        val t = text.trim()
        if (t.length < 4) return "I couldn't find any text on that screen."
        val receipt = ReceiptParser.parse(t)
        val bill = receipt.totalPaise?.takeIf { Regex("(?i)total|amount|bill|invoice|paid|due|₹|rs\\.?").containsMatchIn(t) }?.let {
            "It looks like a bill" + (receipt.merchant?.let { m -> " from $m" } ?: "") + " for ${Money.formatInr(it, false)}. Say \"add it as an expense\" or use Scan receipt to save it."
        }
        val answer = onDevice.generate(
            """
            The person took a screenshot of their phone and asked: "$question"
            Here is the text on the screen:
            ${t.take(3000)}
            In two or three short sentences, say what this screen is and what matters on it (dates, amounts, what to do next). Don't repeat everything.
            """.trimIndent(), temperature = 0.2f, maxTokens = 180,
        )
        return listOfNotNull(answer, bill).joinToString(" ").ifBlank {
            "Here's what it says: " + t.lines().filter { it.isNotBlank() }.take(6).joinToString("; ").take(300)
        }
    }

    companion object {
        val PERMISSION = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        /** Text shared to Friday, picked up by the assistant sheet. */
        @Volatile var shared: String? = null
    }
}

/** "Share → Ask Friday" for text and images from any app. Opens the quick assistant with the shared content. */
@dagger.hilt.android.AndroidEntryPoint
class ShareToFridayActivity : ComponentActivity() {
    @Inject lateinit var screen: ScreenAsk

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        val text = i.getStringExtra(Intent.EXTRA_TEXT)
        @Suppress("DEPRECATION") val image = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        // Copy a shared picture now, while the read grant lasts. It stays in the app's private cache.
        val copied = image?.let { uri -> runCatching {
            val f = java.io.File(cacheDir, "shared_screen").apply { delete() }
            contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
            f.takeIf { it.length() > 0 }
        }.getOrNull() }
        ScreenAsk.shared = when {
            copied != null -> "file:${copied.absolutePath}"
            !text.isNullOrBlank() -> "text:$text"
            else -> null
        }
        startActivity(Intent(this, AssistActivity::class.java).putExtra(AssistActivity.EXTRA_SHARED, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
