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
    val stateName = when { isError -> "error"; working -> "working"; thinking -> "thinking"; isListening -> "listening"; speaking -> "speaking"; else -> "idle" }
    // Read from the WebView's JS thread every frame, so plain volatile-style holders rather than Compose state reads.
    val levelsNow = "%s,%.3f,%.3f".format(java.util.Locale.US, stateName, if (isListening) level else 0f, if (speaking) maxOf(outSystem, outNatural) else 0f)
    val holder = remember { java.util.concurrent.atomic.AtomicReference("idle,0,0") }
    holder.set(levelsNow)
    val frameHolder = remember { java.util.concurrent.atomic.AtomicReference("0.42,0.92") }
    frameHolder.set(orbFrame)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF050B16)).onGloballyPositioned { screen = it.size }) {
            HoloOrb(state = { holder.get() }, frame = { frameHolder.get() }, modifier = Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    when {
                        muted -> "Mic off"
                        isError -> "Can't listen right now · tap to retry"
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
 * Friday's holographic orb: a three.js (WebGL) scene bundled in assets/orb, drawn on the GPU behind the voice screen.
 * One engine, five behaviours; the page asks [levels] for the state and the mic / voice loudness every frame.
 */
@Composable
private fun HoloOrb(state: () -> String, frame: () -> String, modifier: Modifier) {
    val bridge = remember {
        object {
            @android.webkit.JavascriptInterface
            fun levels(): String = state() + "," + frame()
        }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = { ctx ->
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
                addJavascriptInterface(bridge, "Friday")
                loadUrl("file:///android_asset/orb/index.html")
            }
        },
        onRelease = { it.stopLoading(); it.removeJavascriptInterface("Friday"); it.destroy() },
    )
}
