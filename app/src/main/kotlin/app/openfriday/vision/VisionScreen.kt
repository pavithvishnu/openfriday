package app.openfriday.vision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.LocalModels
import app.openfriday.assistant.Voice
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.HealthLogEntity
import app.openfriday.core.TimeRange
import app.openfriday.core.db.RenewalEntity
import app.openfriday.life.Renewals
import app.openfriday.parsing.ScanSorter
import app.openfriday.ui.common.GlassChip
import app.openfriday.ui.common.Undo
import app.openfriday.ui.common.money
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.GlassButton
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.channels.FileChannel
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.atan2

/** Small MediaPipe vision models, downloaded from Google's model storage on first use (a few MB each). */
@Singleton
class VisionModels @Inject constructor(@ApplicationContext private val context: Context) {
    enum class M(val file: String, val url: String, val label: String) {
        DETECT("efficientdet_lite0.tflite", "object_detector/efficientdet_lite0/int8/latest/efficientdet_lite0.tflite", "EfficientDet-Lite0 object detector"),
        CLASSIFY("efficientnet_lite0.tflite", "image_classifier/efficientnet_lite0/int8/latest/efficientnet_lite0.tflite", "EfficientNet-Lite0 classifier"),
        POSE("pose_landmarker_lite.task", "pose_landmarker/pose_landmarker_lite/float16/latest/pose_landmarker_lite.task", "Pose landmarker (lite)"),
    }

    private val dir get() = File(context.filesDir, "vision").apply { mkdirs() }
    // The face reading is gone, so its model needn't take up space any more.
    init { File(context.filesDir, "vision/face_landmarker.task").delete() }
    fun file(m: M) = File(dir, m.file)
    fun has(m: M) = file(m).length() > 100_000

    /** Downloads [m] if missing. Returns false when it couldn't. */
    suspend fun ensure(m: M, onProgress: (Float) -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        if (has(m)) return@withContext true
        runCatching {
            val c = java.net.URL("https://storage.googleapis.com/mediapipe-models/${m.url}").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            val total = c.contentLengthLong.coerceAtLeast(1)
            val tmp = File(dir, m.file + ".part")
            c.inputStream.use { input -> tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; onProgress(done.toFloat() / total) }
            } }
            tmp.renameTo(file(m))
        }.onFailure { android.util.Log.w("Vision", "download failed for ${m.file}", it) }.isSuccess && has(m)
    }

    fun buffer(m: M) = FileChannel.open(file(m).toPath()).use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }
}

enum class VisionMode(val title: String) { ADD("Point and add"), REPS("Rep counter"), OBJECTS("What's this") }
enum class Exercise(val label: String) { SQUAT("Squats"), PUSHUP("Push-ups") }

data class Box(val rect: RectF, val label: String, val score: Float)

@HiltViewModel
class VisionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val models: VisionModels,
    private val local: LocalModels,
    private val voice: Voice,
    private val healthDao: HealthDao,
    private val renewals: Renewals,
) : ViewModel() {
    val mode = MutableStateFlow(VisionMode.ADD)
    val exercise = MutableStateFlow(Exercise.SQUAT)
    val preparing = MutableStateFlow<Float?>(null)
    val error = MutableStateFlow<String?>(null)
    val boxes = MutableStateFlow<List<Box>>(emptyList())
    val frameSize = MutableStateFlow(1 to 1)
    val label = MutableStateFlow("")
    val reps = MutableStateFlow(0)
    val pose = MutableStateFlow<List<Offset>>(emptyList())
    /** What Point and add has read; [steady] once two looks in a row agree, and then it stops looking. */
    val scan = MutableStateFlow<ScanSorter.Scan?>(null)
    val steady = MutableStateFlow(false)
    /** Set when the person says what they're pointing at instead of leaving it to the guess. */
    val scanAs = MutableStateFlow<ScanSorter.Kind?>(null)
    private var scannedText = ""
    private var scannedFrame: Bitmap? = null
    private var lastLook = 0L
    private val reader by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    val answer = MutableStateFlow<String?>(null)
    val asking = MutableStateFlow(false)
    val saved = MutableStateFlow<String?>(null)

    private var detector: ObjectDetector? = null
    private var classifier: ImageClassifier? = null
    private var poser: PoseLandmarker? = null
    @Volatile private var last: Bitmap? = null
    @Volatile private var busy = false
    private var down = false
    private var startedAt = 0L
    val worker = Executors.newSingleThreadExecutor()

    fun setMode(m: VisionMode) {
        if (mode.value == VisionMode.REPS && m != VisionMode.REPS) saveWorkout()
        mode.value = m; boxes.value = emptyList(); pose.value = emptyList(); answer.value = null
        scanAgain(); prepare()
    }
    fun setExercise(e: Exercise) { if (e == exercise.value) return; saveWorkout(); exercise.value = e; reps.value = 0; down = false }

    fun scanAgain() { scan.value = null; steady.value = false; scannedFrame = null; scannedText = ""; saved.value = null }

    fun setScanAs(k: ScanSorter.Kind?) {
        scanAs.value = k
        // Read what's already on screen again as the new kind, so there's no need to aim twice.
        if (scannedText.isNotBlank() && k != null) { scan.value = ScanSorter.read(scannedText, k); steady.value = true } else scanAgain()
    }

    /** Hands the reading to the form that saves it. A warranty takes its photo along. */
    fun handOver(s: ScanSorter.Scan) {
        val photo = if (s.kind != ScanSorter.Kind.WARRANTY) null else scannedFrame?.let { bmp ->
            runCatching {
                val f = File(File(context.cacheDir, "receipts").apply { mkdirs() }, "warranty.jpg")
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                android.net.Uri.fromFile(f)
            }.getOrNull()
        }
        ScanHandoff.offer(ScanHandoff.Pending(s, photo))
    }

    /** A dated reminder for a medicine's expiry; the strip only prints the month, so it's good to that month's last day. */
    fun remindExpiry(name: String, month: YearMonth) = viewModelScope.launch {
        renewals.save(RenewalEntity(title = "$name expires", kind = "OTHER", dueDate = month.atEndOfMonth().toString(), remindDaysBefore = 15))
        saved.value = "I'll remind you 15 days before $name expires."
    }

    private fun lookForText(bmp: Bitmap) {
        val now = System.currentTimeMillis()
        if (steady.value || now - lastLook < 500) return
        lastLook = now
        val text = Tasks.await(reader.process(InputImage.fromBitmap(bmp, 0))).text
        val s = ScanSorter.read(text, scanAs.value)
        if (!s.useful) return
        val before = scan.value
        scan.value = s; scannedText = text; scannedFrame = bmp
        if (before != null && before.kind == s.kind && before.name == s.name && before.totalPaise == s.totalPaise && before.months == s.months) steady.value = true
    }

    fun prepare() = viewModelScope.launch {
        error.value = null
        val need = when (mode.value) {
            VisionMode.OBJECTS -> listOf(VisionModels.M.DETECT, VisionModels.M.CLASSIFY)
            VisionMode.REPS -> listOf(VisionModels.M.POSE)
            VisionMode.ADD -> emptyList()
        }
        for (m in need) if (!models.has(m)) {
            preparing.value = 0f
            if (!models.ensure(m) { preparing.value = it }) { error.value = "Couldn't download the ${m.label}. Check your connection and try again."; preparing.value = null; return@launch }
        }
        preparing.value = null
        withContext(Dispatchers.Default) {
            runCatching {
                when (mode.value) {
                    VisionMode.OBJECTS -> {
                        if (detector == null) detector = ObjectDetector.createFromOptions(context, ObjectDetector.ObjectDetectorOptions.builder()
                            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(models.buffer(VisionModels.M.DETECT)).build())
                            .setScoreThreshold(0.45f).setMaxResults(6).build())
                        if (classifier == null) classifier = ImageClassifier.createFromOptions(context, ImageClassifier.ImageClassifierOptions.builder()
                            .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(models.buffer(VisionModels.M.CLASSIFY)).build())
                            .setMaxResults(1).build())
                    }
                    VisionMode.REPS -> if (poser == null) poser = PoseLandmarker.createFromOptions(context, PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(models.buffer(VisionModels.M.POSE)).build()).build())
                    VisionMode.ADD -> Unit
                }
            }.onFailure { error.value = "The vision model didn't load: ${it.message}" }
        }
    }

    /** One camera frame (already upright). Runs on [worker]. */
    fun frame(bmp: Bitmap) {
        last = bmp
        if (busy) return
        busy = true
        try {
            frameSize.value = bmp.width to bmp.height
            val img = BitmapImageBuilder(bmp).build()
            when (mode.value) {
                VisionMode.OBJECTS -> {
                    detector?.detect(img)?.detections()?.let { d ->
                        boxes.value = d.mapNotNull { det -> det.categories().firstOrNull()?.let { c -> Box(det.boundingBox(), c.categoryName(), c.score()) } }
                    }
                    classifier?.classify(img)?.classificationResult()?.classifications()?.firstOrNull()?.categories()?.firstOrNull()?.let { c ->
                        label.value = if (c.score() > 0.3f) c.displayName().ifBlank { c.categoryName() } else ""
                    }
                }
                VisionMode.REPS -> poser?.detect(img)?.landmarks()?.firstOrNull()?.let { lm ->
                    pose.value = lm.map { Offset(it.x(), it.y()) }
                    countRep(lm.map { Triple(it.x(), it.y(), it.visibility().orElse(1f)) })
                }
                VisionMode.ADD -> lookForText(bmp)
            }
        } catch (t: Throwable) { android.util.Log.w("Vision", "frame failed", t) } finally { busy = false }
    }

    private fun angle(a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>, c: Triple<Float, Float, Float>): Double {
        val r = Math.toDegrees((atan2((c.second - b.second).toDouble(), (c.first - b.first).toDouble()) - atan2((a.second - b.second).toDouble(), (a.first - b.first).toDouble())))
        val d = abs(r) % 360; return if (d > 180) 360 - d else d
    }

    /** Squats: knee angle; push-ups: elbow angle. Uses the side the camera sees better. */
    private fun countRep(p: List<Triple<Float, Float, Float>>) {
        if (p.size < 29) return
        val (a, b, c) = if (exercise.value == Exercise.SQUAT) {
            if (p[23].third + p[25].third + p[27].third >= p[24].third + p[26].third + p[28].third) Triple(23, 25, 27) else Triple(24, 26, 28)
        } else {
            if (p[11].third + p[13].third + p[15].third >= p[12].third + p[14].third + p[16].third) Triple(11, 13, 15) else Triple(12, 14, 16)
        }
        if (minOf(p[a].third, p[b].third, p[c].third) < 0.5f) return
        val ang = angle(p[a], p[b], p[c])
        val (low, high) = if (exercise.value == Exercise.SQUAT) 100.0 to 160.0 else 90.0 to 155.0
        if (!down && ang < low) { down = true; if (startedAt == 0L) startedAt = System.currentTimeMillis() }
        else if (down && ang > high) { down = false; reps.value += 1; beep(reps.value) }
    }

    /** A short tone per rep (a longer one every tenth), so there's no need to look at the screen. */
    private val tone by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    private fun beep(n: Int) { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, if (n % 10 == 0) 350 else 90) }

    /**
     * Puts the counted set in the workout log, with an Undo. Also called on leaving the screen or changing exercise, so a
     * set is never lost; under three reps there is usually just someone getting into position.
     */
    fun saveWorkout() {
        val n = reps.value
        val name = "${exercise.value.label} × $n"
        val minutes = if (startedAt == 0L) 1 else ((System.currentTimeMillis() - startedAt) / 60_000).coerceAtLeast(1)
        reps.value = 0; startedAt = 0; down = false
        if (n < 3) return
        Undo.scope.launch {
            val id = healthDao.insertLog(HealthLogEntity(type = "WORKOUT", value = minutes.toDouble(), note = name))
            Undo.offer("Saved $name to your workouts") { healthDao.deleteLog(id) }
        }
        saved.value = "Saved $name to your workouts."
    }

    /** Asks an offline Gemma that can see photos about the current frame. Nothing leaves the phone. */
    fun ask(question: String) = viewModelScope.launch {
        val bmp = last ?: return@launch
        val p = voice.prefs.first()
        val id = local.visionModel(p.brainModel)
        if (id == null) {
            answer.value = (if (label.value.isNotBlank()) "Looks like: ${label.value}. " else "") +
                "For real answers about photos, download Gemma 4 E2B in Settings → Connections."
            return@launch
        }
        asking.value = true
        val bytes = withContext(Dispatchers.Default) {
            val scale = 768f / maxOf(bmp.width, bmp.height)
            val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }
        answer.value = local.askImage(id, bytes, question.ifBlank { "What is this? Answer in two short sentences." }) ?: "${local.label(id)} couldn't answer that."
        asking.value = false
    }

    override fun onCleared() {
        if (mode.value == VisionMode.REPS) saveWorkout()
        worker.shutdown()
        runCatching { detector?.close(); classifier?.close(); poser?.close(); tone?.release(); if (mode.value == VisionMode.ADD) reader.close() }
    }
}

@Composable
fun VisionScreen(nav: NavController, start: String?, vm: VisionViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val mode by vm.mode.collectAsState()
    val preparing by vm.preparing.collectAsState()
    val error by vm.error.collectAsState()
    val boxes by vm.boxes.collectAsState()
    val frame by vm.frameSize.collectAsState()
    val label by vm.label.collectAsState()
    val reps by vm.reps.collectAsState()
    val pose by vm.pose.collectAsState()
    val exercise by vm.exercise.collectAsState()
    val scan by vm.scan.collectAsState()
    val steady by vm.steady.collectAsState()
    val scanAs by vm.scanAs.collectAsState()
    val answer by vm.answer.collectAsState()
    val asking by vm.asking.collectAsState()
    val saved by vm.saved.collectAsState()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        start?.let { s -> VisionMode.entries.firstOrNull { it.name.equals(s, true) }?.let { vm.setMode(it) } } ?: vm.prepare()
        if (!granted) perm.launch(Manifest.permission.CAMERA)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
            AndroidView({ previewView }, Modifier.fillMaxSize())
            DisposableEffect(mode == VisionMode.ADD) {
                val future = ProcessCameraProvider.getInstance(context)
                var provider: ProcessCameraProvider? = null
                future.addListener({
                    provider = future.get()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    // Small print needs more pixels than spotting a pose or an object does.
                    val size = if (mode == VisionMode.ADD) android.util.Size(1920, 1080) else android.util.Size(640, 480)
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                            ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
                    analysis.setAnalyzer(vm.worker) { proxy ->
                        val raw = proxy.toBitmap()
                        val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
                        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                        proxy.close()
                        vm.frame(upright)
                    }
                    runCatching {
                        provider?.unbindAll()
                        provider?.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    }
                }, ContextCompat.getMainExecutor(context))
                onDispose { provider?.unbindAll() }
            }
            val labelPaint = remember { android.graphics.Paint().apply { color = android.graphics.Color.rgb(34, 211, 238); textSize = 42f; isAntiAlias = true; isFakeBoldText = true } }
            // Boxes and pose points, drawn over the FIT_CENTER preview.
            Canvas(Modifier.fillMaxSize()) {
                val (fw, fh) = frame
                val s = minOf(size.width / fw, size.height / fh)
                val ox = (size.width - fw * s) / 2; val oy = (size.height - fh * s) / 2
                if (mode == VisionMode.OBJECTS) boxes.forEach { b ->
                    drawRoundRect(Color(0xFF22D3EE), Offset(ox + b.rect.left * s, oy + b.rect.top * s), Size(b.rect.width() * s, b.rect.height() * s),
                        androidx.compose.ui.geometry.CornerRadius(16f), style = Stroke(5f))
                    drawContext.canvas.nativeCanvas.drawText("${b.label} ${(b.score * 100).toInt()}%", ox + b.rect.left * s + 10f, oy + b.rect.top * s - 12f, labelPaint)
                }
                if (mode == VisionMode.REPS) pose.forEach { p -> drawCircle(Color(0xFFFFB347), 7f, Offset(ox + p.x * fw * s, oy + p.y * fh * s)) }
            }
        } else {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Friday needs the camera for this. Frames are looked at on the phone and never saved or sent.", color = Color.White)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { perm.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }

        // Top bar
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VisionMode.entries.forEach { m ->
                    GlassChip(onClick = { vm.setMode(m) }, label = { Text(m.title, color = if (m == mode) Color(0xFFFFD36B) else Color.White) }, shape = RoundedCornerShape(50))
                }
            }
        }

        // Bottom panel
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)
                .clip(RoundedCornerShape(24.dp)).background(Color(0xCC0B1424)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            preparing?.let { p ->
                Text("Getting the model ready (first time only)…", color = Color.White)
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = Color(0xFFEF5350)); GlassButton(onClick = { vm.prepare() }) { Text("Try again") } }
            saved?.let { Text(it, color = Color(0xFF66BB6A)) }
            when (mode) {
                VisionMode.ADD -> AddPanel(nav, vm, scan, steady, scanAs)
                VisionMode.OBJECTS -> {
                    val seen = boxes.map { it.label }.distinct()
                    Text(
                        when {
                            seen.isNotEmpty() -> "I can see: " + seen.joinToString()
                            label.isNotBlank() -> "Looks like: $label"
                            else -> "Point the camera at something."
                        }, color = Color.White, style = MaterialTheme.typography.titleMedium,
                    )
                    answer?.let { Text(it, color = Color.White.copy(alpha = 0.9f)) }
                    Button(onClick = { vm.ask("") }, enabled = !asking) { Text(if (asking) "Looking…" else "Ask Friday about this") }
                }
                VisionMode.REPS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Exercise.entries.forEach { e -> GlassChip(onClick = { vm.setExercise(e) }, label = { Text(e.label, color = if (e == exercise) Color(0xFFFFD36B) else Color.White) }, shape = RoundedCornerShape(50)) }
                    }
                    Text("$reps", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold)
                    Text("Stand side-on, about 2 m from the phone, so your whole body is in view.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { vm.saveWorkout() }, enabled = reps >= 3) { Text("Finish set") }
                    Text("Saved to your workouts when you finish, or by itself when you leave.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}


private val scanDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val scanMonth = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/** What was read, a way to correct the kind, and the button that opens the filled-in form. */
@Composable
private fun AddPanel(nav: NavController, vm: VisionViewModel, scan: ScanSorter.Scan?, steady: Boolean, scanAs: ScanSorter.Kind?) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ScanSorter.Kind.entries.forEach { k ->
            val on = (scan?.kind ?: scanAs) == k
            GlassChip(onClick = { vm.setScanAs(if (scanAs == k) null else k) }, label = { Text(k.label, color = if (on) Color(0xFFFFD36B) else Color.White) }, shape = RoundedCornerShape(50))
        }
    }
    if (scan == null) {
        Text("Hold a bill, warranty card or medicine strip in view.", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text("Read on the phone. Nothing is saved until you check it.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
        return
    }
    val title = when (scan.kind) {
        ScanSorter.Kind.BILL -> listOfNotNull(scan.totalPaise?.let { money(it) }, scan.name).joinToString(" · ").ifEmpty { "No total found" }
        ScanSorter.Kind.WARRANTY -> scan.name ?: "Product not found"
        ScanSorter.Kind.MEDICINE -> scan.name ?: "Name not found"
    }
    val detail = when (scan.kind) {
        ScanSorter.Kind.BILL -> scan.date?.format(scanDay)
        ScanSorter.Kind.WARRANTY -> listOfNotNull(scan.months?.let { "$it months" }, scan.date?.let { "bought " + it.format(scanDay) }, scan.shop).joinToString(" · ")
        ScanSorter.Kind.MEDICINE -> scan.expires?.let { "Expires " + it.format(scanMonth) }
    }
    Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge)
    if (!detail.isNullOrBlank()) Text(detail, color = Color.White.copy(alpha = 0.85f))
    if (!steady) Text("Hold still…", color = Color(0xFFFFD36B), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = {
            vm.handOver(scan)
            nav.navigate(when (scan.kind) {
                ScanSorter.Kind.BILL -> {
                    val at = scan.date?.atTime(12, 0)?.atZone(TimeRange.zone)?.toInstant()?.toEpochMilli() ?: 0L
                    "add?amount=${scan.totalPaise ?: 0}&at=$at&note=Scanned%20bill" + (scan.name?.let { "&merchant=" + android.net.Uri.encode(it) } ?: "")
                }
                ScanSorter.Kind.WARRANTY -> "warranties"
                ScanSorter.Kind.MEDICINE -> "reminders"
            }) { popUpTo("vision?mode={mode}") { inclusive = true } }
        }) { Text(when (scan.kind) { ScanSorter.Kind.BILL -> "Check and add"; ScanSorter.Kind.WARRANTY -> "Check and save"; ScanSorter.Kind.MEDICINE -> "Set a reminder" }) }
        if (steady) GlassButton(onClick = { vm.setScanAs(null) }) { Text("Scan again") }
    }
    val expires = scan.expires
    if (scan.kind == ScanSorter.Kind.MEDICINE && scan.name != null && expires != null)
        GlassButton(onClick = { vm.remindExpiry(scan.name!!, expires) }) { Text("Remind me before it expires") }
}
