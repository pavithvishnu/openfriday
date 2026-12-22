package app.openfriday.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.openfriday.R
import kotlinx.coroutines.delay
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The virtual mouse, in the style of Joyride (github.com/fundotinc/joyride, MIT; see assets/licenses/joyride.txt):
 * its pointer image, a gentle idle rocking around the tip, smooth glides, a ring pulse and a squash on each press,
 * flipping near the right and bottom edges, and a short speech bubble beside it.
 *
 * It lives in one full-screen layer that never takes touches, so the taps it makes (Accessibility gestures) land
 * on the app underneath. Friday moves it by voice ("mouse left a little", "click") and during phone control it
 * shows where each tap and scroll happens. It never clicks by itself.
 */
class VirtualMouse(private val svc: AccessibilityService) {
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val d = svc.resources.displayMetrics.density
    private var layer: Layer? = null

    /** Where the tip points, in screen pixels. */
    var x = 0f
        private set
    var y = 0f
        private set

    val showing get() = layer != null

    /** Shown because the person asked ("show mouse"), not only for a phone-control task. */
    var asked = false

    private val screenW get() = svc.resources.displayMetrics.widthPixels
    private val screenH get() = svc.resources.displayMetrics.heightPixels

    fun show(say: String? = null) {
        if (layer == null) {
            // Parked just left of centre, a third of the way down, like Joyride.
            if (x == 0f && y == 0f) { x = screenW * .38f; y = screenH / 3f }
            val l = Layer(svc)
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            runCatching { wm.addView(l, p); layer = l; l.place(x, y, 0) }
                .onFailure { Log.w(TAG, "couldn't show the mouse: ${it.message}") }
            Log.i(TAG, "mouse shown")
        }
        say?.let { layer?.say(it) }
    }

    fun hide() {
        layer?.let { it.stop(); runCatching { wm.removeView(it) } }
        layer = null
        asked = false
        Log.i(TAG, "mouse hidden")
    }

    fun say(text: String) { layer?.say(text) }

    /** [amount] 1 a little, 2 normal, 3 a lot. */
    fun move(dir: PhoneCommand.Dir, amount: Int) {
        show()
        val step = when (amount) { 1 -> 24; 3 -> 200; else -> 80 } * d
        when (dir) {
            PhoneCommand.Dir.LEFT -> x -= step
            PhoneCommand.Dir.RIGHT -> x += step
            PhoneCommand.Dir.UP -> y -= step
            PhoneCommand.Dir.DOWN -> y += step
        }
        clamp(); layer?.place(x, y, 220)
    }

    fun center() { show(); x = screenW / 2f; y = screenH / 2f; layer?.place(x, y, 260) }

    /** Glides to a point (Friday's taps during phone control), then waits for the glide to land. */
    suspend fun glideTo(tx: Float, ty: Float, ms: Long = 260) {
        if (layer == null) return
        x = tx; y = ty; clamp()
        layer?.place(x, y, ms)
        delay(ms)
    }

    suspend fun click() = tapAt(60)
    suspend fun longPress() = tapAt(700)
    suspend fun doubleClick() { tapAt(40); delay(90); tapAt(40) }

    /** Outlines what Friday is about to tap, hold or drag, so the person sees it first. */
    fun highlight(r: android.graphics.Rect) { layer?.highlight(r) }

    /** Shows a press at the tip (ring pulse and squash) without tapping: for taps Friday makes another way. */
    fun pressMark() { layer?.press() }

    /** Taps the screen at the tip. The layer never takes touches, so the tap reaches the app underneath. */
    private suspend fun tapAt(ms: Long) {
        show()
        layer?.press()
        val path = Path().apply { moveTo(x, y) }
        suspendCoroutine { cont ->
            val ok = svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = cont.resume(Unit)
                    override fun onCancelled(g: GestureDescription?) = cont.resume(Unit)
                }, null)
            if (!ok) cont.resume(Unit)
        }
    }

    private fun clamp() {
        x = x.coerceIn(0f, screenW - 1f)
        y = y.coerceIn(0f, screenH - 1f)
    }

    /** Joyride's idle motion: a slow rock around the tip that fades out for moves and back in after. */
    private class Idle {
        private var riseAt = 0L; private var fallAt = 0L; private var resumeAt = 0L
        fun reset() { resumeAt = 0L }
        fun move(now: Long, duration: Long) {
            if (now >= resumeAt) { riseAt = resumeAt; fallAt = now }
            resumeAt = maxOf(resumeAt, now + duration + 240)
        }
        fun angle(now: Long): Float {
            val strength = if (now >= resumeAt) ease((now - resumeAt) / 480f) else ease((now - riseAt) / 480f) * (1f - ease((now - fallAt) / 150f))
            val phase = (now % PERIOD) * (2 * PI / PERIOD)
            return (strength * (-3.5 * sin(phase) - .75 * sin(2 * phase))).toFloat()
        }
        private fun ease(p: Float): Float { val t = p.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
        companion object { const val PERIOD = 4800L }
    }

    @SuppressLint("ViewConstructor")
    private inner class Layer(ctx: Context) : FrameLayout(ctx) {
        private val glide = PathInterpolator(.2f, 0f, .15f, 1f)
        private val ink = 0xff161522.toInt()
        private val idle = Idle()
        // The pointer's rounded tip is at (4, 4) dp inside its 44 dp box.
        private val cursor = ImageView(ctx).apply {
            setImageResource(R.drawable.joy_cursor)
            setLayerType(LAYER_TYPE_SOFTWARE, Paint().apply { setShadowLayer(2.5f * d, 0f, 1f * d, 0xbd10142c.toInt()) })
            pivotX = 4 * d; pivotY = 4 * d
        }
        private val pulse = object : View(ctx) {
            private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(c: Canvas) {
                pen.color = ink; pen.strokeWidth = 5 * d; c.drawCircle(width / 2f, height / 2f, 27 * d, pen)
                pen.color = Color.WHITE; pen.strokeWidth = 3 * d; c.drawCircle(width / 2f, height / 2f, 27 * d, pen)
            }
        }.apply { alpha = 0f }
        // An amber outline around the element about to be used (Openfriday's own colours).
        private val ring = object : View(ctx) {
            private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFB347 }
            override fun onDraw(c: Canvas) {
                val inset = 3 * d
                val rf = android.graphics.RectF(inset, inset, width - inset, height - inset)
                c.drawRoundRect(rf, 12 * d, 12 * d, fill)
                pen.color = 0xCC050B16.toInt(); pen.strokeWidth = 5 * d; c.drawRoundRect(rf, 12 * d, 12 * d, pen)
                pen.color = 0xFFFF9D32.toInt(); pen.strokeWidth = 2.5f * d; c.drawRoundRect(rf, 12 * d, 12 * d, pen)
            }
        }.apply { alpha = 0f }
        private val bubble = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 14f; maxLines = 3; alpha = 0f
            setPadding((12 * d).roundToInt(), (8 * d).roundToInt(), (12 * d).roundToInt(), (8 * d).roundToInt())
            background = GradientDrawable().apply { setColor(0xE6161522.toInt()); cornerRadius = 16 * d }
            maxWidth = (220 * d).roundToInt()
        }
        private val rocking = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Idle.PERIOD; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { cursor.rotation = idle.angle(it.currentPlayTime) }
        }
        private val hideBubble = Runnable { bubble.animate().alpha(0f).setDuration(200).start() }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            clipChildren = false
            layoutDirection = LAYOUT_DIRECTION_LTR
            addView(ring, 1, 1)
            addView(pulse, (62 * d).toInt(), (62 * d).toInt())
            addView(bubble, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(cursor, (44 * d).toInt(), (44 * d).toInt())
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (!rocking.isStarted && ValueAnimator.areAnimatorsEnabled()) rocking.start()
        }

        fun stop() { rocking.cancel(); cursor.rotation = 0f; idle.reset() }

        /** Moves the tip to (px, py): a glide of [ms], or a jump when 0. Flips near the right and bottom edges. */
        fun place(px: Float, py: Float, ms: Long) {
            if (rocking.isStarted) idle.move(rocking.currentPlayTime, ms)
            val sx = if (px + 41 * d > screenW) -1f else 1f
            val sy = if (py + 41 * d > screenH) -1f else 1f
            cursor.animate().cancel()
            cursor.scaleX = sx; cursor.scaleY = sy
            val left = px - cursor.pivotX; val top = py - cursor.pivotY
            if (ms <= 0) { cursor.translationX = left; cursor.translationY = top }
            else cursor.animate().translationX(left).translationY(top).setDuration(ms).setInterpolator(glide).start()
            placeBubble(px, py, ms)
        }

        private fun placeBubble(px: Float, py: Float, ms: Long) {
            val w = bubble.width.takeIf { it > 0 } ?: (160 * d).toInt()
            // Beside the pointer, level with its eyes; on the left when there's no room on the right.
            val bx = if (px + 52 * d + w < screenW) px + 48 * d else px - 12 * d - w
            val by = py + 17 * d - (bubble.height.takeIf { it > 0 } ?: (34 * d).toInt()) / 2f
            if (ms <= 0) { bubble.translationX = bx; bubble.translationY = by }
            else bubble.animate().translationX(bx).translationY(by).setDuration(ms).setInterpolator(glide).start()
        }

        fun say(text: String) {
            bubble.text = text
            removeCallbacks(hideBubble)
            bubble.post { placeBubble(x, y, 0); bubble.animate().alpha(1f).setDuration(160).start() }
            postDelayed(hideBubble, 3000)
        }

        fun highlight(r: android.graphics.Rect) {
            val pad = 6 * d
            ring.animate().cancel()
            ring.layoutParams = LayoutParams((r.width() + 2 * pad).roundToInt().coerceAtLeast(1), (r.height() + 2 * pad).roundToInt().coerceAtLeast(1))
            ring.translationX = r.left - pad; ring.translationY = r.top - pad
            ring.scaleX = 1.08f; ring.scaleY = 1.08f; ring.alpha = 0f
            ring.animate().setStartDelay(0).alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).withEndAction {
                ring.animate().alpha(0f).setStartDelay(650).setDuration(260).start()
            }.start()
        }

        /** Joyride's press: a ring that grows and fades from the tip, and a quick squash of the pointer. */
        fun press() {
            if (rocking.isStarted) idle.move(rocking.currentPlayTime, 190)
            pulse.animate().cancel()
            pulse.translationX = x - 31 * d; pulse.translationY = y - 31 * d
            pulse.alpha = 1f; pulse.scaleX = .25f; pulse.scaleY = .25f
            pulse.animate().scaleX(1f).scaleY(1f).alpha(0f).setDuration(310).start()
            val sx = if (cursor.scaleX < 0) -1f else 1f
            val sy = if (cursor.scaleY < 0) -1f else 1f
            cursor.scaleX = sx * .82f; cursor.scaleY = sy * .74f
            cursor.animate().scaleX(sx).scaleY(sy).setDuration(190).setInterpolator(OvershootInterpolator(2f)).start()
        }
    }

    private companion object { const val TAG = "VirtualMouse" }
}
