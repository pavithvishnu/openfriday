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
 * Friday's HUD: a blue holographic display drawn in code (our own design, in the spirit of a film AI's interface).
 * Segmented rings turn against each other, data arcs sweep, and a ring of light waves with your voice and
 * with Friday's while it speaks. Turns faster while thinking.
 */
@Composable
private fun VoiceOrb(listening: Boolean, level: Float, speaking: Boolean, thinking: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "hud")
    val clock by t.animateFloat(0f, 1000f, infiniteRepeatable(tween(1_000_000, easing = LinearEasing)), label = "clock")
    val talk by t.animateFloat(0f, 1f, infiniteRepeatable(tween(180), RepeatMode.Reverse), label = "talk")
    val amp by animateFloatAsState(
        when { listening -> 0.15f + level * 0.85f; speaking -> 0.35f + talk * 0.45f; thinking -> 0.2f; else -> 0.08f },
        tween(90), label = "amp",
    )
    val speed by animateFloatAsState(if (thinking) 3.5f else if (listening || speaking) 1.5f else 1f, tween(600), label = "speed")
    val glow by animateFloatAsState(if (listening || speaking) 1f else 0.8f, tween(300), label = "glow")
    val phase = remember { floatArrayOf(0f, 0f) }
    val dt = (clock - phase[1]).let { if (it < 0f || it > 1f) 0.016f else it }
    phase[1] = clock; phase[0] += dt * speed
    val sec = phase[0]

    val cyan = Color(0xFF29D8FF); val ice = Color(0xFFBDF4FF); val blue = Color(0xFF1E7BFF)

    val draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = {
        val c = center
        val r = size.minDimension / 2f * 0.86f
        fun a(x: Float) = (x * glow).coerceIn(0f, 1f)
        fun ring(radius: Float, w: Float, alpha: Float, col: Color = cyan) = drawCircle(col.copy(alpha = a(alpha)), radius, c, style = Stroke(w))
        fun arc(radius: Float, start: Float, sweep: Float, w: Float, alpha: Float, col: Color = cyan) =
            drawArc(col.copy(alpha = a(alpha)), start, sweep, false, topLeft = c - Offset(radius, radius), size = Size(radius * 2, radius * 2), style = Stroke(w))
        fun tick(radius: Float, deg: Float, len: Float, w: Float, alpha: Float, col: Color = ice) {
            val rad = Math.toRadians(deg.toDouble()).toFloat(); val o = Offset(cos(rad), sin(rad))
            drawLine(col.copy(alpha = a(alpha)), c + o * radius, c + o * (radius - len), w)
        }

        // Soft blue field
        drawCircle(Brush.radialGradient(listOf(blue.copy(alpha = 0.28f), blue.copy(alpha = 0.08f), Color.Transparent), c, r * 1.2f), r * 1.2f, c)
        // Outer frame: thin ring and four brackets turning slowly
        ring(r, 1.5f, 0.55f)
        for (i in 0 until 4) arc(r * 1.04f, sec * 8f + i * 90f + 20f, 50f, 4f, 0.9f)
        // Degree ring: a tick every 5°, longer every 30°
        for (i in 0 until 72) tick(r * 0.95f, i * 5f - sec * 6f, if (i % 6 == 0) r * 0.07f else r * 0.03f, if (i % 6 == 0) 3f else 1.5f, if (i % 6 == 0) 0.9f else 0.5f)
        // Segmented ring, some segments lit
        for (i in 0 until 40) {
            val lit = ((i * 7 + (sec * 3).toInt()) % 9) < 3
            arc(r * 0.83f, i * 9f + sec * 14f, 6.5f, if (lit) 7f else 5f, if (lit) 0.95f else 0.3f, if (lit) ice else cyan)
        }
        // Data arcs that grow and shrink
        arc(r * 0.76f, -sec * 30f, 60f + 50f * sin(sec * 1.3f), 3f, 0.8f)
        arc(r * 0.76f, -sec * 30f + 180f, 40f + 30f * cos(sec * 1.7f), 3f, 0.6f)
        // Voice ring: a circle of light that waves with the sound
        val path = androidx.compose.ui.graphics.Path()
        val rv = r * 0.62f
        for (k in 0..180) {
            val th = k * 2f
            val rad = Math.toRadians(th.toDouble()).toFloat()
            val wobble = sin(rad * 6 + sec * 7f) * 0.5f + sin(rad * 11 - sec * 9f) * 0.3f + sin(rad * 17 + sec * 13f) * 0.2f
            val rr = rv + wobble * amp * r * 0.14f
            val p = c + Offset(cos(rad), sin(rad)) * rr
            if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        drawPath(path, ice.copy(alpha = a(0.95f)), style = Stroke(3.5f))
        drawPath(path, cyan.copy(alpha = a(0.25f)), style = Stroke(12f))
        // Inner rings with markers
        ring(r * 0.48f, 2f, 0.7f)
        for (i in 0 until 3) {
            val deg = sec * 40f + i * 120f
            val rad = Math.toRadians(deg.toDouble()).toFloat()
            val p = c + Offset(cos(rad), sin(rad)) * (r * 0.48f)
            drawCircle(ice.copy(alpha = a(1f)), 5f, p)
        }
        for (i in 0 until 24) tick(r * 0.42f, i * 15f + sec * 20f, r * 0.04f, 2f, 0.6f, cyan)
        arc(r * 0.34f, sec * 60f, 250f, 2.5f, 0.85f, ice)
        // Core
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.95f), ice.copy(alpha = 0.8f), cyan.copy(alpha = 0.35f), Color.Transparent), c, r * 0.26f * (1f + amp * 0.25f)), r * 0.26f * (1f + amp * 0.25f), c)
    }
    // A blurred copy underneath makes the lines glow like a hologram.
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            renderEffect = android.graphics.RenderEffect.createBlurEffect(22f, 22f, android.graphics.Shader.TileMode.DECAL).asComposeRenderEffect()
        }, onDraw = draw)
        Canvas(Modifier.fillMaxSize(), onDraw = draw)
    }
}
