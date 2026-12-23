package app.openfriday.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.cos
import kotlin.math.sin

/** Full-screen voice conversation: a living orb, a caption and three buttons. Keeps listening after each answer. */
@Composable
fun VoiceModeScreen(vm: AssistantViewModel, name: String, onKeyboard: () -> Unit, onClose: () -> Unit) {
    val listening by vm.voice.state.collectAsState()
    val level by vm.voice.level.collectAsState()
    val speaking by vm.voice.speaking.collectAsState()
    val outSystem by vm.voice.outLevel.collectAsState()
    val outNatural by vm.voice.natural.outLevel.collectAsState()
    val thinking by vm.thinking.collectAsState()
    val muted by vm.muted.collectAsState()
    val partial by vm.voice.partial.collectAsState()
    val caption by vm.caption.collectAsState()
    val isListening = listening == Voice.State.LISTENING
    val isError = listening == Voice.State.ERROR && !thinking && !speaking
    var screen by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var orbFrame by remember { mutableStateOf("0.42,0.92") }
    val working by FridayStatus.working.collectAsState()
    val agentMode by vm.agentMode.collectAsState()
    val stateName = when { isError -> "error"; working -> "working"; thinking -> "thinking"; isListening -> "listening"; speaking -> "speaking"; else -> "idle" }
    // Read from the WebView's JS thread every frame, so plain volatile-style holders rather than Compose state reads.
    val levelsNow = "%s,%.3f,%.3f".format(java.util.Locale.US, stateName, if (isListening) level else 0f, if (speaking) maxOf(outSystem, outNatural) else 0f)
    val holder = remember { java.util.concurrent.atomic.AtomicReference("idle,0,0") }
    holder.set(levelsNow)
    val frameHolder = remember { java.util.concurrent.atomic.AtomicReference("0.42,0.92") }
    // The 3D orb tells us when it has drawn; if it hasn't within 3 s (or WebGL fails), the built-in orb takes over.
    var glReady by remember { mutableStateOf(false) }
    var glFailed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(3000); if (!glReady) { glFailed = true; android.util.Log.w("HoloOrb", "no frame after 3 s, using the built-in orb") } }
    frameHolder.set(orbFrame)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF050B16)).onGloballyPositioned { screen = it.size }) {
            if (!glFailed) HoloOrb(state = { holder.get() }, frame = { frameHolder.get() },
                onReady = { glReady = true }, onFailed = { glFailed = true }, modifier = Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when {
                        muted -> "Mic off"
                        isError -> "Can't listen right now · tap to retry"
                        isListening && agentMode -> "Phone control · say what to do"
                        isListening -> "Listening"
                        working -> "Working"
                        thinking -> "Thinking"
                        speaking -> "Speaking · tap to interrupt"
                        else -> "Tap the orb to talk"
                    },
                    style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 28.dp),
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.fillMaxWidth(0.92f).aspectRatio(1f)
                        .onGloballyPositioned { c ->
                            val b = c.boundsInRoot()
                            if (screen.width > 0 && screen.height > 0)
                                orbFrame = "%.4f,%.4f".format(java.util.Locale.US, b.center.y / screen.height, b.width / screen.width)
                        }
                        .clickable(remember { MutableInteractionSource() }, indication = null) { vm.tapOrb() }
                        .semantics { contentDescription = "$name. Tap to talk or interrupt" },
                ) {
                    if (glFailed) VoiceOrb(
                        listening = isListening, level = level, speaking = speaking, outLevel = maxOf(outSystem, outNatural),
                        thinking = thinking || working, error = isError, modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.height(36.dp))
                val shown = when {
                    isListening && partial.isNotBlank() -> partial
                    thinking -> ""
                    else -> caption
                }
                Text(
                    shown, color = Color.White.copy(alpha = if (isListening) 0.95f else 0.8f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge, maxLines = 5, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).height(120.dp),
                )
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(Icons.Outlined.Keyboard, "Type instead", Color(0xFF1E2430), Color.White) { onKeyboard() }
                    RoundButton(if (muted) Icons.Outlined.MicOff else Icons.Outlined.Mic, if (muted) "Turn mic on" else "Turn mic off",
                        if (muted) Color(0xFFEF5350) else Color(0xFF1E2430), Color.White) { vm.toggleMute() }
                    if (app.openfriday.core.Edition.FULL) RoundButton(Icons.Outlined.TouchApp, if (agentMode) "Turn phone control off" else "Phone control: let Friday use your apps",
                        if (agentMode) Color(0xFFFF9D32) else Color(0xFF1E2430), if (agentMode) Color.Black else Color.White) { vm.toggleAgentMode() }
                    RoundButton(Icons.Outlined.Close, "End voice chat", Color.White, Color.Black) { onClose() }
                }
            }
        }
    }
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = bg, modifier = Modifier.size(64.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, tint = fg, modifier = Modifier.size(28.dp)) }
    }
}

/**
 * Friday's holographic orb: a three.js (WebGL) scene bundled in assets/orb, drawn on the GPU behind the voice screen.
 * One engine, five behaviours; the page asks [levels] for the state and the mic / voice loudness every frame.
 */
@Composable
private fun HoloOrb(state: () -> String, frame: () -> String, onReady: () -> Unit, onFailed: (String) -> Unit, modifier: Modifier) {
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val bridge = remember { OrbBridge(state, frame, { main.post(onReady) }, { msg -> main.post { onFailed(msg) } }) }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { ctx ->
            // Lets the PC inspect the orb page over adb (chrome://inspect) when something looks wrong. It only shows bundled pages.
            android.webkit.WebView.setWebContentsDebuggingEnabled(true)
            android.webkit.WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.rgb(5, 11, 22))
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                settings.allowContentAccess = false
                settings.allowFileAccess = false
                isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
                isFocusable = false; isClickable = false
                setOnTouchListener { _, _ -> false }
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                        android.util.Log.w("HoloOrb", "${m.messageLevel()} ${m.message()} (${m.sourceId()?.substringAfterLast('/')}:${m.lineNumber()})")
                        return true
                    }
                }
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onRenderProcessGone(view: android.webkit.WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        android.util.Log.w("HoloOrb", "renderer gone, crashed=${detail.didCrash()}")
                        main.post { onFailed("renderer gone") }
                        return true
                    }
                }
                addJavascriptInterface(bridge, "Friday")
                loadUrl("file:///android_asset/orb/index.html")
                // Inside a dialog the WebView can start out thinking it's hidden (no animation frames); wake it once it's attached.
                addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: android.view.View) { onResume(); resumeTimers(); post { requestLayout(); invalidate() } }
                    override fun onViewDetachedFromWindow(v: android.view.View) {}
                })
            }
        },
        update = { it.visibility = android.view.View.VISIBLE; it.onResume() },
        onRelease = { it.stopLoading(); it.removeJavascriptInterface("Friday"); it.destroy() },
    )
}

/** What the orb page can call: its levels every frame, and whether WebGL started. A named class so R8 keeps the methods. */
@androidx.annotation.Keep
class OrbBridge(
    private val state: () -> String,
    private val frame: () -> String,
    private val ready: () -> Unit,
    private val failed: (String) -> Unit,
) {
    @android.webkit.JavascriptInterface fun levels(): String = state() + "," + frame()
    @android.webkit.JavascriptInterface fun ready() = ready.invoke()
    @android.webkit.JavascriptInterface fun failed(message: String) { android.util.Log.w("HoloOrb", "failed: $message"); failed.invoke(message) }
}
/**
 * Fallback orb (drawn with Compose, no WebGL), used if the 3D orb can't start: an amber energy sphere. Two wireframe shells turn against each other and are
 * wired together, three orbital rings circle on their own axes, particles drift around a bright core, and short
 * sparks jump from the core to the shell. Every state blends into the next; nothing resets.
 *
 * idle: slow, dim, few particles · listening: brighter, particles fall into the core, moves with the mic ·
 * thinking: faster, particles circulate, core brightens · speaking: core and shell pulse with Friday's own voice ·
 * error: dim, slow, the outer ring broken.
 */
@Composable
private fun VoiceOrb(listening: Boolean, level: Float, speaking: Boolean, outLevel: Float, thinking: Boolean, error: Boolean, modifier: Modifier) {
    val ease = tween<Float>(700)
    val speed by animateFloatAsState(when { error -> 0.15f; thinking -> 1.9f; listening -> 0.75f; speaking -> 0.8f; else -> 0.35f }, ease, label = "speed")
    val glow by animateFloatAsState(when { error -> 0.32f; thinking -> 1f; listening || speaking -> 0.9f; else -> 0.66f }, ease, label = "glow")
    val attract by animateFloatAsState(if (listening && !error) 1f else 0f, ease, label = "attract")
    val swirl by animateFloatAsState(if (thinking && !error) 1f else 0f, ease, label = "swirl")
    val density by animateFloatAsState(when { error -> 0.25f; listening || thinking || speaking -> 1f; else -> 0.45f }, ease, label = "density")
    val core by animateFloatAsState(when { error -> 0.6f; thinking -> 1.12f; listening || speaking -> 0.95f; else -> 0.85f }, ease, label = "core")
    val broken by animateFloatAsState(if (error) 1f else 0f, ease, label = "broken")
    val mic by rememberUpdatedState(if (listening) level else 0f)
    val out by rememberUpdatedState(if (speaking) outLevel else 0f)

    val sim = remember { OrbSim() }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(sim) {
        var last = 0L
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            sim.step(dt, speed, attract, swirl, mic, out, thinking = swirl, error = broken)
            frame = now
        }
    }

    val primary = Color(0xFFFF9D32); val secondary = Color(0xFFFFB347); val highlight = Color(0xFFFFD18A); val deep = Color(0xFFE87516)

    fun pass(glowPass: Boolean): androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
        frame // redraw every frame
        val c = center
        val r = size.minDimension / 2f * 0.55f
        val g = glow
        fun a(x: Float) = (x * g).coerceIn(0f, 1f)
        val w = (if (glowPass) 2.2f else 1f) * (r / 160f).coerceAtLeast(1f) // line widths follow the screen density
        val energy = sim.energy
        val wave = sim.out * 0.07f + sim.mic * 0.05f

        // Background field
        if (glowPass) drawCircle(Brush.radialGradient(listOf(deep.copy(alpha = a(0.30f)), deep.copy(alpha = a(0.08f)), Color.Transparent), c, r * 1.9f), r * 1.9f, c)

        // Flat outer rings: fine ticks and a segmented ring, turning slowly (broken in the error state)
        if (!glowPass) {
            drawCircle(secondary.copy(alpha = a(0.28f)), r * 1.62f, c, style = Stroke(r * 0.035f,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(1.6f, r * 0.05f), sim.time * 9f)))
        }
        val seg = 12
        for (i in 0 until seg) {
            val gap = if (broken > 0f && i % 3 == 0) broken else 0f
            val sweep = (360f / seg) * (0.62f - 0.45f * gap)
            drawArc(primary.copy(alpha = a(0.45f * (1f - gap * 0.7f))), i * 360f / seg - sim.time * 6f, sweep, false,
                topLeft = c - Offset(r * 1.5f, r * 1.5f), size = Size(r * 3f, r * 3f), style = Stroke(1.6f * w))
        }

        // Shells: project once
        sim.project()
        val px = sim.px; val py = sim.py; val pz = sim.pz
        fun sx(i: Int) = c.x + px[i] * r
        fun sy(i: Int) = c.y + py[i] * r
        // Wires from inner to outer shell (they slide as the shells turn against each other)
        for ((k, o) in OrbSim.SPOKES.withIndex()) {
            val i = OrbSim.OUTER_N + k
            val d = ((pz[i] + pz[o]) / 2f + 1.2f) / 2.4f
            drawLine(deep.copy(alpha = a(0.10f + 0.30f * d)), Offset(sx(i), sy(i)), Offset(sx(o), sy(o)), 1f * w)
        }
        // Outer shell edges
        val e = OrbSim.OUTER_EDGES
        var k = 0
        while (k < e.size) {
            val i = e[k]; val j = e[k + 1]; k += 2
            val d = ((pz[i] + pz[j]) / 2f + 1.2f) / 2.4f
            drawLine(secondary.copy(alpha = a(0.12f + 0.6f * d * d)), Offset(sx(i), sy(i)), Offset(sx(j), sy(j)), (0.8f + 0.9f * d) * w)
        }
        // Inner shell edges
        val ie = OrbSim.INNER_EDGES
        k = 0
        while (k < ie.size) {
            val i = OrbSim.OUTER_N + ie[k]; val j = OrbSim.OUTER_N + ie[k + 1]; k += 2
            val d = ((pz[i] + pz[j]) / 2f + 1f) / 2f
            drawLine(primary.copy(alpha = a(0.15f + 0.5f * d)), Offset(sx(i), sy(i)), Offset(sx(j), sy(j)), (0.9f + 0.8f * d) * w)
        }
        // Nodes, some lighting up as if computing
        if (!glowPass) for (i in 0 until OrbSim.OUTER_N + OrbSim.INNER_N) {
            val d = (pz[i] + 1.2f) / 2.4f
            val blink = sim.blink(i)
            drawCircle(highlight.copy(alpha = a((0.2f + 0.7f * d) * (0.45f + 0.55f * blink))), r * (0.012f + 0.02f * blink) * (0.7f + 0.5f * d), Offset(sx(i), sy(i)))
        }

        // Orbital rings with travelling nodes; the near half is brighter
        for (o in 0 until OrbSim.RINGS) {
            val pts = sim.ring(o)
            val n = pts.size / 3
            val head = sim.ringHead(o)
            for (s in 0 until n) {
                val s2 = (s + 1) % n
                if (o == 1 && s % 4 >= 2) continue // dashed ring
                val z = (pts[s * 3 + 2] + pts[s2 * 3 + 2]) / 2f
                val d = (z / OrbSim.RING_R[o] + 1f) / 2f
                val trail = ((head - s + n) % n).let { if (it < 10) 1f - it / 10f else 0f }
                val col = if (trail > 0f) highlight else primary
                drawLine(col.copy(alpha = a(0.12f + 0.45f * d + 0.4f * trail)),
                    Offset(c.x + pts[s * 3] * r, c.y + pts[s * 3 + 1] * r), Offset(c.x + pts[s2 * 3] * r, c.y + pts[s2 * 3 + 1] * r),
                    (1f + 0.8f * d + 1.6f * trail) * w)
            }
            val hx = c.x + pts[head * 3] * r; val hy = c.y + pts[head * 3 + 1] * r
            drawCircle(Color.White.copy(alpha = a(0.9f)), r * 0.028f * w, Offset(hx, hy))
        }

        // Inner layered rings around the core
        val coreR = r * 0.30f * core * (1f + energy * 0.35f + wave)
        drawCircle(highlight.copy(alpha = a(0.35f)), r * 0.44f * (1f + wave), c, style = Stroke(1.2f * w,
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(r * 0.10f, r * 0.05f), -sim.time * 30f)))
        drawArc(primary.copy(alpha = a(0.6f)), sim.time * 50f, 220f, false, topLeft = c - Offset(r * 0.52f, r * 0.52f), size = Size(r * 1.04f, r * 1.04f), style = Stroke(1.4f * w))

        // Sparks from the core to the shell
        for (s in sim.sparks) if (s.life > 0f) {
            val o = s.target
            val tx = sx(o); val ty = sy(o)
            val path = androidx.compose.ui.graphics.Path()
            path.moveTo(c.x, c.y)
            for (q in 1..6) {
                val f = q / 6f
                val jx = if (q == 6) 0f else (sim.rand() - 0.5f) * r * 0.12f
                val jy = if (q == 6) 0f else (sim.rand() - 0.5f) * r * 0.12f
                path.lineTo(c.x + (tx - c.x) * f + jx, c.y + (ty - c.y) * f + jy)
            }
            drawPath(path, highlight.copy(alpha = a(s.life * 0.9f)), style = Stroke(1.3f * w))
        }

        // Core: soft halo, hot centre
        drawCircle(Brush.radialGradient(listOf(primary.copy(alpha = a(0.55f)), deep.copy(alpha = a(0.18f)), Color.Transparent), c, coreR * 2.4f), coreR * 2.4f, c)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = a(1f)), highlight.copy(alpha = a(0.9f)), primary.copy(alpha = a(0.55f)), Color.Transparent), c, coreR), coreR, c)

        // Particles
        if (!glowPass) {
            val shown = (OrbSim.PARTICLES * density).toInt()
            for (i in 0 until shown) {
                val x = sim.qx[i]; val y = sim.qy[i]; val z = sim.qz[i]
                val sc = 7f / (7f - z)
                val d = (z / 1.7f + 1f) / 2f
                val fade = sim.qLife[i].coerceAtMost(1f)
                drawCircle((if (i % 3 == 0) highlight else secondary).copy(alpha = a((0.25f + 0.7f * d) * fade)), r * (0.008f + 0.012f * d) * sc, Offset(c.x + x * r * sc, c.y + y * r * sc))
            }
        }
    }
    val glowDraw = remember { pass(true) }
    val sharpDraw = remember { pass(false) }
    // A blurred copy underneath makes the lines glow.
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            renderEffect = android.graphics.RenderEffect.createBlurEffect(18f, 18f, android.graphics.Shader.TileMode.DECAL).asComposeRenderEffect()
        }, onDraw = glowDraw)
        Canvas(Modifier.fillMaxSize(), onDraw = sharpDraw)
    }
}

/** The orb's moving parts, stepped once per frame. Plain arrays so a frame allocates almost nothing. */
private class OrbSim {
    var time = 0f; private set
    var mic = 0f; private set
    var out = 0f; private set
    /** Pulse of the core: breathing when idle, the voice while listening or speaking. */
    var energy = 0f; private set
    private var yaw = 0f
    private var innerYaw = 0f
    private var tiltWobble = 0f
    private var rnd = 0x2545F491
    private var waveAmp = 0f

    val px = FloatArray(OUTER_N + INNER_N); val py = FloatArray(OUTER_N + INNER_N); val pz = FloatArray(OUTER_N + INNER_N)
    val qx = FloatArray(PARTICLES); val qy = FloatArray(PARTICLES); val qz = FloatArray(PARTICLES); val qLife = FloatArray(PARTICLES)
    private val ringPts = Array(RINGS) { FloatArray(RING_SEG * 3) }
    private val ringPhase = FloatArray(RINGS)
    class Spark { var life = 0f; var target = 0 }
    val sparks = List(4) { Spark() }
    private var sparkDue = 1f

    init { for (i in 0 until PARTICLES) spawn(i, 0.6f + rand() * 1.1f).also { qLife[i] = rand() } }

    fun rand(): Float { rnd = rnd xor (rnd shl 13); rnd = rnd xor (rnd ushr 17); rnd = rnd xor (rnd shl 5); return (rnd ushr 8) / 16777216f }

    private fun spawn(i: Int, radius: Float) {
        val u = rand() * 2f - 1f; val th = rand() * 6.2832f; val s = kotlin.math.sqrt(1f - u * u)
        qx[i] = s * cos(th) * radius; qy[i] = u * radius; qz[i] = s * sin(th) * radius; qLife[i] = 0f
    }

    fun step(dt: Float, speed: Float, attract: Float, swirl: Float, micIn: Float, outIn: Float, thinking: Float, error: Float) {
        time += dt
        // Smooth the levels: quick rise, slower fall, so the orb reacts without flicker.
        mic += (micIn - mic) * (if (micIn > mic) 0.45f else 0.12f)
        out += (outIn - out) * (if (outIn > out) 0.5f else 0.15f)
        val breath = 0.5f + 0.5f * sin(time * 1.6f)
        val target = maxOf(mic, out, 0.12f * breath + thinking * 0.25f * (0.5f + 0.5f * sin(time * 6f)))
        energy += (target - energy) * 0.25f
        waveAmp = out * 0.07f + mic * 0.05f
        yaw += dt * speed * 0.55f
        innerYaw -= dt * speed * 0.9f
        tiltWobble = sin(time * 0.23f) * 0.12f
        for (o in 0 until RINGS) ringPhase[o] += dt * speed * RING_SPEED[o]

        // Particles
        val spin = 0.18f + swirl * 1.7f + mic * 0.3f
        for (i in 0 until PARTICLES) {
            var x = qx[i]; var y = qy[i]; var z = qz[i]
            val len = kotlin.math.sqrt(x * x + y * y + z * z).coerceAtLeast(0.01f)
            // turn around the vertical axis (circulate while thinking)
            val ang = spin * dt * (0.6f + (i % 5) * 0.12f)
            val ca = cos(ang); val sa = sin(ang)
            val nx = x * ca - z * sa; val nz = x * sa + z * ca; x = nx; z = nz
            // fall toward the core while listening, faster when you speak louder
            val pull = attract * (0.35f + mic * 1.4f) * dt
            // spread out a little with each syllable while speaking
            val push = out * 0.9f * dt
            // drift
            val f = 1f - pull / len + push / len
            x *= f; y = y * f + sin(time * 0.7f + i) * 0.02f * dt; z *= f
            qx[i] = x; qy[i] = y; qz[i] = z
            qLife[i] += dt * 1.5f
            val nl = kotlin.math.sqrt(x * x + y * y + z * z)
            if (nl < 0.16f || nl > 1.85f) spawn(i, if (attract > 0.5f) 1.4f + rand() * 0.4f else if (out > 0.2f) 0.35f + rand() * 0.2f else 0.7f + rand() * 1.0f)
        }

        // Sparks
        for (s in sparks) if (s.life > 0f) s.life -= dt * 5.5f
        val rate = (0.25f + thinking * 2.8f + mic * 1.5f + out * 2.5f) * (1f - error * 0.9f)
        sparkDue -= dt * rate
        if (sparkDue <= 0f) {
            sparkDue = 0.6f + rand()
            sparks.firstOrNull { it.life <= 0f }?.let { it.life = 1f; it.target = (rand() * OUTER_N).toInt().coerceAtMost(OUTER_N - 1) }
        }
    }

    /** How lit a node is right now (0..1): a slow travelling pattern, like data moving over the mesh. */
    fun blink(i: Int): Float {
        val v = sin(time * 2.2f + i * 2.399f) * sin(time * 0.9f + i * 0.7f)
        return if (v > 0.55f) (v - 0.55f) / 0.45f else 0f
    }

    /** Rotates and projects both shells into px/py/pz (in units of the sphere radius). */
    fun project() {
        val tilt = 0.42f + tiltWobble
        val ct = cos(tilt); val st = sin(tilt)
        fun put(i: Int, x0: Float, y0: Float, z0: Float, yawA: Float, scale: Float) {
            val disp = 1f + waveAmp * sin(y0 * 7f + time * 8f) * (if (i < OUTER_N) 1f else 0.5f)
            val cy = cos(yawA); val sy = sin(yawA)
            val x1 = x0 * cy + z0 * sy; val z1 = -x0 * sy + z0 * cy
            val y2 = y0 * ct - z1 * st; val z2 = y0 * st + z1 * ct
            val s = 7f / (7f - z2 * scale * disp)
            px[i] = x1 * scale * disp * s; py[i] = y2 * scale * disp * s; pz[i] = z2 * scale * disp
        }
        for (i in 0 until OUTER_N) put(i, OUTER[i * 3], OUTER[i * 3 + 1], OUTER[i * 3 + 2], yaw, 1f)
        for (i in 0 until INNER_N) put(OUTER_N + i, INNER[i * 3], INNER[i * 3 + 1], INNER[i * 3 + 2], innerYaw, 0.56f)
    }

    /** Points of orbital ring [o], projected (x, y, z) in units of the sphere radius. */
    fun ring(o: Int): FloatArray {
        val p = ringPts[o]
        val rad = RING_R[o]
        val a = RING_TILT[o]; val b = RING_ROLL[o] + time * 0.05f * (o - 1)
        val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b)
        for (s in 0 until RING_SEG) {
            val th = s * 6.2832f / RING_SEG
            val x0 = cos(th) * rad; val y0 = sin(th) * rad
            val y1 = y0 * ca; val z1 = y0 * sa
            val x2 = x0 * cb - y1 * sb; val y2 = x0 * sb + y1 * cb
            val sc = 7f / (7f - z1)
            p[s * 3] = x2 * sc; p[s * 3 + 1] = y2 * sc; p[s * 3 + 2] = z1
        }
        return p
    }

    fun ringHead(o: Int): Int = (((ringPhase[o] / 6.2832f) % 1f + 1f) % 1f * RING_SEG).toInt().coerceIn(0, RING_SEG - 1)

    companion object {
        const val PARTICLES = 64
        const val RINGS = 3
        const val RING_SEG = 72
        val RING_R = floatArrayOf(1.14f, 1.24f, 1.34f)
        private val RING_TILT = floatArrayOf(1.15f, 1.32f, 0.95f)
        private val RING_ROLL = floatArrayOf(0.35f, -0.6f, 1.4f)
        private val RING_SPEED = floatArrayOf(0.9f, -0.6f, 0.45f)

        val OUTER: FloatArray; val OUTER_EDGES: IntArray; val OUTER_N: Int
        val INNER: FloatArray; val INNER_EDGES: IntArray; val INNER_N: Int
        /** For each inner node, the outer node it is wired to. */
        val SPOKES: IntArray

        init {
            val (iv, ifc) = icosahedron()
            INNER = iv; INNER_N = iv.size / 3; INNER_EDGES = edges(ifc)
            val (ov, ofc) = subdivide(iv, ifc)
            OUTER = ov; OUTER_N = ov.size / 3; OUTER_EDGES = edges(ofc)
            SPOKES = IntArray(INNER_N) { (it * 7 + 3) % OUTER_N }
        }

        private fun icosahedron(): Pair<FloatArray, IntArray> {
            val t = (1f + kotlin.math.sqrt(5f)) / 2f
            val raw = floatArrayOf(-1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t, 0f, 0f, -1f, t, 0f, 1f, t, 0f, -1f, -t, 0f, 1f, -t,
                t, 0f, -1f, t, 0f, 1f, -t, 0f, -1f, -t, 0f, 1f)
            normalize(raw)
            val f = intArrayOf(0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11, 1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
                3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9, 4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1)
            return raw to f
        }

        private fun normalize(v: FloatArray) {
            for (i in 0 until v.size / 3) {
                val l = kotlin.math.sqrt(v[i * 3] * v[i * 3] + v[i * 3 + 1] * v[i * 3 + 1] + v[i * 3 + 2] * v[i * 3 + 2])
                v[i * 3] /= l; v[i * 3 + 1] /= l; v[i * 3 + 2] /= l
            }
        }

        private fun subdivide(v: FloatArray, f: IntArray): Pair<FloatArray, IntArray> {
            val verts = v.toMutableList()
            val mid = HashMap<Long, Int>()
            fun m(a: Int, b: Int): Int {
                val key = minOf(a, b).toLong() * 100000 + maxOf(a, b)
                return mid.getOrPut(key) {
                    for (k in 0..2) verts.add((verts[a * 3 + k] + verts[b * 3 + k]) / 2f)
                    verts.size / 3 - 1
                }
            }
            val out = ArrayList<Int>()
            for (i in 0 until f.size / 3) {
                val a = f[i * 3]; val b = f[i * 3 + 1]; val c = f[i * 3 + 2]
                val ab = m(a, b); val bc = m(b, c); val ca = m(c, a)
                out += listOf(a, ab, ca, b, bc, ab, c, ca, bc, ab, bc, ca)
            }
            val arr = verts.toFloatArray(); normalize(arr)
            return arr to out.toIntArray()
        }

        private fun edges(f: IntArray): IntArray {
            val set = LinkedHashSet<Long>()
            for (i in 0 until f.size / 3) for (k in 0..2) {
                val a = f[i * 3 + k]; val b = f[i * 3 + (k + 1) % 3]
                set.add(minOf(a, b).toLong() * 100000 + maxOf(a, b))
            }
            val e = IntArray(set.size * 2)
            set.forEachIndexed { i, key -> e[i * 2] = (key / 100000).toInt(); e[i * 2 + 1] = (key % 100000).toInt() }
            return e
        }
    }
}
