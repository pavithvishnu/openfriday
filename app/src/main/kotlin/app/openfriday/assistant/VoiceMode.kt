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
    val thinking by vm.thinking.collectAsState()
    val muted by vm.muted.collectAsState()
    val partial by vm.voice.partial.collectAsState()
    val caption by vm.caption.collectAsState()
    val isListening = listening == Voice.State.LISTENING

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when {
                        muted -> "Mic off"
                        isListening -> "Listening"
                        thinking -> "Thinking"
                        speaking -> "Speaking · tap to interrupt"
                        else -> "Tap the orb to talk"
                    },
                    style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 28.dp),
                )
                Spacer(Modifier.weight(1f))
                VoiceOrb(
                    listening = isListening, level = level, speaking = speaking, thinking = thinking,
                    modifier = Modifier.size(320.dp)
                        .clickable(remember { MutableInteractionSource() }, indication = null) { vm.tapOrb() }
                        .semantics { contentDescription = "$name. Tap to talk or interrupt" },
                )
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
 * Openfriday's own orb: rings of golden glyphs turning against each other, an eight-point star at the centre and
 * sparks thrown off the rim. Turns faster while thinking, swells with your voice and pulses while Friday speaks.
 */
@Composable
private fun VoiceOrb(listening: Boolean, level: Float, speaking: Boolean, thinking: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "orb")
    val clock by t.animateFloat(0f, 1000f, infiniteRepeatable(tween(1_000_000, easing = LinearEasing)), label = "clock")
    val talk by t.animateFloat(0f, 1f, infiniteRepeatable(tween(240), RepeatMode.Reverse), label = "talk")
    val breathe by t.animateFloat(0.97f, 1.02f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "breathe")
    val target = when {
        listening -> 1f + level * 0.12f
        speaking -> 1.0f + talk * 0.05f
        else -> breathe
    }
    val scale by animateFloatAsState(target, spring(dampingRatio = 0.55f, stiffness = 300f), label = "scale")
    val speed by animateFloatAsState(if (thinking) 3.2f else if (listening || speaking) 1.6f else 1f, tween(600), label = "speed")
    val heat by animateFloatAsState(if (listening) 0.8f + level * 0.2f else if (speaking) 0.85f + talk * 0.15f else 0.75f, tween(150), label = "heat")
    // Seconds that run faster while thinking.
    val phase = remember { floatArrayOf(0f, 0f) }
    val dt = (clock - phase[1]).let { if (it < 0f || it > 1f) 0.016f else it }
    phase[1] = clock; phase[0] += dt * speed
    val sec = phase[0]

    val gold = Color(0xFFFFB13B); val hot = Color(0xFFFFE08A); val deep = Color(0xFFFF7A1A)
    val sparks = remember { List(150) { i -> floatArrayOf((i * 137.5f) % 360f, (i * 0.618f) % 1f, 0.6f + (i % 7) / 10f) } }

    val draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
        val c = center
        val r = size.minDimension / 2f * 0.80f * scale
        fun ring(radius: Float, width: Float, alpha: Float) = drawCircle(gold.copy(alpha = alpha * heat), radius, c, style = Stroke(width))
        fun ticks(radius: Float, count: Int, len: Float, width: Float, rot: Float, alpha: Float, every: Int = 1) = rotate(rot, c) {
            for (i in 0 until count) {
                if (i % every != 0) continue
                val a = Math.toRadians(i * 360.0 / count).toFloat()
                val o = Offset(cos(a), sin(a))
                drawLine(hot.copy(alpha = alpha * heat), c + o * radius, c + o * (radius - len), width)
            }
        }
        fun arcs(radius: Float, count: Int, sweep: Float, width: Float, rot: Float, alpha: Float) = rotate(rot, c) {
            for (i in 0 until count) drawArc(gold.copy(alpha = alpha * heat), i * 360f / count, sweep, false,
                topLeft = c - Offset(radius, radius), size = Size(radius * 2, radius * 2), style = Stroke(width))
        }

        // Glow
        drawCircle(Brush.radialGradient(listOf(deep.copy(alpha = 0.45f * heat), deep.copy(alpha = 0.12f * heat), Color.Transparent), c, r * 1.35f), r * 1.35f, c)
        // Outer rim: double ring with glyph boxes
        ring(r, 5f, 0.95f); ring(r * 0.94f, 2f, 0.7f)
        rotate(sec * 18f, c) {
            for (i in 0 until 24) {
                val a = Math.toRadians(i * 15.0).toFloat()
                val p = c + Offset(cos(a), sin(a)) * (r * 0.97f)
                if (i % 3 == 0) drawRect(hot.copy(alpha = 0.9f * heat), p - Offset(5f, 5f), Size(10f, 10f))
            }
        }
        ticks(r * 0.92f, 120, r * 0.05f, 2f, -sec * 10f, 0.8f)
        // Middle band: arcs turning the other way, with runes as short bars
        arcs(r * 0.80f, 6, 38f, 6f, -sec * 26f, 0.9f)
        arcs(r * 0.74f, 3, 80f, 2f, sec * 40f, 0.7f)
        ticks(r * 0.70f, 36, r * 0.08f, 4f, sec * 22f, 0.75f, every = 2)
        ring(r * 0.62f, 3f, 0.8f)
        // Inner: two squares make an eight-point star, turning slowly
        for (k in 0..1) rotate(sec * 14f * (if (k == 0) 1 else -1) + k * 45f, c) {
            val h = r * 0.46f
            drawRect(gold.copy(alpha = 0.85f * heat), c - Offset(h, h), Size(h * 2, h * 2), style = Stroke(3f))
        }
        ring(r * 0.33f, 2.5f, 0.8f)
        ticks(r * 0.31f, 24, r * 0.06f, 2f, -sec * 50f, 0.8f)
        drawCircle(Brush.radialGradient(listOf(hot.copy(alpha = 0.95f * heat), gold.copy(alpha = 0.35f * heat), Color.Transparent), c, r * 0.24f), r * 0.24f, c)
        // Sparks flung off the rim, faster and brighter when active
        sparks.forEach { sp ->
            val life = ((sec * 0.55f * sp[2] + sp[1]) % 1f)
            val ang = Math.toRadians((sp[0] + sec * 18f).toDouble()).toFloat()
            val dir = Offset(cos(ang), sin(ang))
            val tangent = Offset(-dir.y, dir.x)
            val start = c + dir * r
            val p = start + tangent * (life * r * 0.45f) + dir * (life * r * (0.1f + 0.3f * sp[1]))
            val a = (1f - life) * heat
            drawLine(hot.copy(alpha = a), p, p - tangent * (14f + 26f * (1f - life)), 3.5f * (1f - life) + 1f)
        }
    }
    // A blurred copy underneath gives the lines their fiery glow.
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            renderEffect = android.graphics.RenderEffect.createBlurEffect(28f, 28f, android.graphics.Shader.TileMode.DECAL).asComposeRenderEffect()
        }, onDraw = draw)
        Canvas(Modifier.fillMaxSize(), onDraw = draw)
    }
}
