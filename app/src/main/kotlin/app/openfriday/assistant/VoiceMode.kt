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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Rect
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
                    modifier = Modifier.size(260.dp).clip(CircleShape)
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
 * Openfriday's own orb: a deep navy sphere with slowly turning blue and cyan currents, a warm amber glow
 * (the app's backdrop colours) and a halo that follows your voice or the reply being spoken.
 */
@Composable
private fun VoiceOrb(listening: Boolean, level: Float, speaking: Boolean, thinking: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "orb")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (thinking) 2600 else 9000, easing = LinearEasing)), label = "spin")
    val drift by t.animateFloat(0f, 6.2832f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "drift")
    val talk by t.animateFloat(0f, 1f, infiniteRepeatable(tween(260), RepeatMode.Reverse), label = "talk")
    val breathe by t.animateFloat(0.97f, 1.02f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "breathe")
    val target = when {
        listening -> 1f + level * 0.14f
        speaking -> 1.02f + talk * 0.06f
        else -> breathe
    }
    val scale by animateFloatAsState(target, spring(dampingRatio = 0.55f, stiffness = 300f), label = "scale")

    Canvas(modifier) {
        val r = size.minDimension / 2f * 0.84f * scale
        val c = center
        // Halo
        drawCircle(Brush.radialGradient(listOf(Color(0xFF2E9BF0).copy(alpha = 0.35f), Color.Transparent), c, r * 1.19f), r * 1.19f, c)
        clipPath(Path().apply { addOval(Rect(c, r)) }) {
        // Body
        drawCircle(Brush.radialGradient(listOf(Color(0xFF1F4C8F), Color(0xFF0E2245), Color(0xFF071022)), c + Offset(-r * 0.2f, -r * 0.25f), r * 1.3f), r, c)
        // Currents
        rotate(spin, c) {
            for (i in 0 until 3) {
                val a = drift + i * 2.094f
                val o = Offset(cos(a) * r * 0.32f, sin(a) * r * 0.26f)
                val col = listOf(Color(0xFF3D7BFF), Color(0xFF22D3EE), Color(0xFF7C9CFF))[i]
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.75f), Color.Transparent), c + o, r * 0.72f), r * 0.72f, c + o)
            }
        }
        // Warm amber glow low on the sphere
        val warm = c + Offset(cos(-drift) * r * 0.25f, r * 0.45f)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFB347).copy(alpha = if (speaking) 0.55f else 0.35f), Color.Transparent), warm, r * 0.55f), r * 0.55f, warm)
        // Glass highlight
        val hl = c + Offset(-r * 0.3f, -r * 0.42f)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.32f), Color.Transparent), hl, r * 0.45f), r * 0.45f, hl)
        // Keep everything inside the sphere edge
        drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color.Transparent, Color(0xFF040A16).copy(alpha = 0.6f)), c, r), r, c)
        }
    }
}
