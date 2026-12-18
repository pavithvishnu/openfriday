package app.openfriday.vision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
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
import app.openfriday.ui.common.GlassChip
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.GlassButton
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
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
        SSD("ssd_mobilenet_v2.tflite", "object_detector/ssd_mobilenet_v2/float32/latest/ssd_mobilenet_v2.tflite", "SSD MobileNet v2 object detector"),
        CLASSIFY("efficientnet_lite0.tflite", "image_classifier/efficientnet_lite0/int8/latest/efficientnet_lite0.tflite", "EfficientNet-Lite0 classifier"),
        POSE("pose_landmarker_lite.task", "pose_landmarker/pose_landmarker_lite/float16/latest/pose_landmarker_lite.task", "Pose landmarker (lite)"),
        FACE("face_landmarker.task", "face_landmarker/face_landmarker/float16/latest/face_landmarker.task", "Face landmarker"),
    }

    private val dir get() = File(context.filesDir, "vision").apply { mkdirs() }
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

enum class VisionMode(val title: String) { OBJECTS("What's this"), REPS("Rep counter"), MOOD("Mood from face") }
enum class Exercise(val label: String) { SQUAT("Squats"), PUSHUP("Push-ups") }

data class Box(val rect: RectF, val label: String, val score: Float)

@HiltViewModel
class VisionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val models: VisionModels,
    private val local: LocalModels,
    private val voice: Voice,
    private val healthDao: HealthDao,
) : ViewModel() {
    val mode = MutableStateFlow(VisionMode.OBJECTS)
    val exercise = MutableStateFlow(Exercise.SQUAT)
    val preparing = MutableStateFlow<Float?>(null)
    val error = MutableStateFlow<String?>(null)
    val boxes = MutableStateFlow<List<Box>>(emptyList())
    val frameSize = MutableStateFlow(1 to 1)
    val label = MutableStateFlow("")
    val reps = MutableStateFlow(0)
    val pose = MutableStateFlow<List<Offset>>(emptyList())
    val mood = MutableStateFlow<Pair<Int, String>?>(null)
    val answer = MutableStateFlow<String?>(null)
    val asking = MutableStateFlow(false)
    val saved = MutableStateFlow<String?>(null)

    private var detector: ObjectDetector? = null
    private var classifier: ImageClassifier? = null
    private var poser: PoseLandmarker? = null
    private var face: FaceLandmarker? = null
    @Volatile private var last: Bitmap? = null
    @Volatile private var busy = false
    private var down = false
    private var startedAt = 0L
    val worker = Executors.newSingleThreadExecutor()

    fun setMode(m: VisionMode) { mode.value = m; boxes.value = emptyList(); pose.value = emptyList(); mood.value = null; answer.value = null; prepare() }
    fun setExercise(e: Exercise) { exercise.value = e; reps.value = 0; down = false }

    fun prepare() = viewModelScope.launch {
        error.value = null
        val need = when (mode.value) {
            VisionMode.OBJECTS -> listOf(VisionModels.M.DETECT, VisionModels.M.CLASSIFY)
            VisionMode.REPS -> listOf(VisionModels.M.POSE)
            VisionMode.MOOD -> listOf(VisionModels.M.FACE)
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
                    VisionMode.MOOD -> if (face == null) face = FaceLandmarker.createFromOptions(context, FaceLandmarker.FaceLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(models.buffer(VisionModels.M.FACE)).build())
                        .setOutputFaceBlendshapes(true).setNumFaces(1).build())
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
                VisionMode.MOOD -> face?.detect(img)?.faceBlendshapes()?.orElse(null)?.firstOrNull()?.let { cats ->
                    val s = cats.associate { it.categoryName() to it.score() }
                    val smile = ((s["mouthSmileLeft"] ?: 0f) + (s["mouthSmileRight"] ?: 0f)) / 2
                    val frown = ((s["mouthFrownLeft"] ?: 0f) + (s["mouthFrownRight"] ?: 0f)) / 2 + ((s["browDownLeft"] ?: 0f) + (s["browDownRight"] ?: 0f)) / 4
                    mood.value = when {
                        smile > 0.55f -> 5 to "Big smile, looks great"
                        smile > 0.25f -> 4 to "Looks good"
                        frown > 0.35f -> 2 to "Looks a bit low"
                        else -> 3 to "Looks calm"
                    }
                }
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
        else if (down && ang > high) { down = false; reps.value += 1 }
    }

    fun saveWorkout() = viewModelScope.launch {
        val n = reps.value
        if (n == 0) return@launch
        val minutes = ((System.currentTimeMillis() - startedAt) / 60_000).coerceAtLeast(1)
        healthDao.insertLog(HealthLogEntity(type = "WORKOUT", value = minutes.toDouble(), note = "${exercise.value.label} × $n"))
        saved.value = "Saved ${exercise.value.label.lowercase()} × $n to Fitness."
        reps.value = 0; startedAt = 0
    }

    fun logMood() = viewModelScope.launch {
        val m = mood.value ?: return@launch
        healthDao.insertLog(HealthLogEntity(type = "MOOD", value = m.first.toDouble(), note = "From face check"))
        saved.value = "Mood ${m.first}/5 saved."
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
        worker.shutdown()
        runCatching { detector?.close(); classifier?.close(); poser?.close(); face?.close() }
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
    val mood by vm.mood.collectAsState()
    val answer by vm.answer.collectAsState()
    val asking by vm.asking.collectAsState()
    val saved by vm.saved.collectAsState()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        start?.let { s -> VisionMode.entries.firstOrNull { it.name.equals(s, true) }?.let { vm.setMode(it) } } ?: vm.prepare()
        if (!granted) perm.launch(Manifest.permission.CAMERA)
    }
    val front = mode == VisionMode.MOOD

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
            AndroidView({ previewView }, Modifier.fillMaxSize())
            DisposableEffect(front) {
                val future = ProcessCameraProvider.getInstance(context)
                var provider: ProcessCameraProvider? = null
                future.addListener({
                    provider = future.get()
                    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                    val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
                    analysis.setAnalyzer(vm.worker) { proxy ->
                        val raw = proxy.toBitmap()
                        val m = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()); if (front) postScale(-1f, 1f) }
                        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                        proxy.close()
                        vm.frame(upright)
                    }
                    runCatching {
                        provider?.unbindAll()
                        provider?.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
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
                    Button(onClick = { vm.saveWorkout() }, enabled = reps > 0) { Text("Save to Fitness") }
                }
                VisionMode.MOOD -> {
                    Text(mood?.let { "${it.second} · ${it.first}/5" } ?: "Look at the front camera.", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text("Only a guess from your expression, worked out on the phone. Nothing is saved unless you tap below.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { vm.logMood() }, enabled = mood != null) { Text("Log this mood") }
                }
            }
        }
    }
}

