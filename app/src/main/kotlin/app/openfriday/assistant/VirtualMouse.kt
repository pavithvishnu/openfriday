package app.openfriday.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A virtual mouse: an amber ring pointer drawn over every app. Friday moves it by voice ("mouse left a little", "click")
 * and it can be dragged with a finger; a tap on the pointer clicks at its centre, holding it long-presses there.
 * Clicks are Accessibility gestures, the same as the rest of phone control, so it needs no other permission.
 * It never clicks by itself: only when asked, and the pay/send rules of phone control still apply to named taps.
 */
class VirtualMouse(private val svc: AccessibilityService) {
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val density = svc.resources.displayMetrics.density
    private val size = (56 * density).roundToInt()
    private val half = size / 2
    private var view: PointerView? = null
    private var lp: WindowManager.LayoutParams? = null
    private val scope = kotlinx.coroutines.MainScope()

    /** Where the tip points, in screen pixels. */
    var x = 0f
        private set
    var y = 0f
        private set

    val showing get() = view != null

    private val screenW get() = svc.resources.displayMetrics.widthPixels
    private val screenH get() = svc.resources.displayMetrics.heightPixels

    fun show() {
        if (view != null) return
        if (x == 0f && y == 0f) { x = screenW / 2f; y = screenH / 2f }
        clamp()
        val v = PointerView(svc).apply { setWillNotDraw(false); visibility = View.VISIBLE }
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        view = v; lp = p
        place()
        runCatching { wm.addView(v, p) }.onFailure { Log.w(TAG, "couldn't show the mouse: ${it.message}"); view = null; lp = null }
        v.post { v.visibility = View.VISIBLE; v.invalidate() }
        Log.i(TAG, "mouse shown")
    }

    fun hide() {
        view?.let { runCatching { wm.removeView(it) } }
        view = null; lp = null
    }

    /** [amount] 1 a little, 2 normal, 3 a lot. */
    fun move(dir: PhoneCommand.Dir, amount: Int) {
        show()
        val step = when (amount) { 1 -> 24; 3 -> 200; else -> 80 } * density
        when (dir) {
            PhoneCommand.Dir.LEFT -> x -= step
            PhoneCommand.Dir.RIGHT -> x += step
            PhoneCommand.Dir.UP -> y -= step
            PhoneCommand.Dir.DOWN -> y += step
        }
        clamp(); place()
    }

    fun center() { show(); x = screenW / 2f; y = screenH / 2f; clamp(); place() }

    /** Glides the pointer to a point (when Friday taps something by name, you see where). */
    suspend fun glideTo(tx: Float, ty: Float) {
        if (view == null) return
        val sx = x; val sy = y
        for (i in 1..8) { x = sx + (tx - sx) * i / 8f; y = sy + (ty - sy) * i / 8f; place(); delay(16) }
    }

    suspend fun click() = tapAt(60)
    suspend fun longPress() = tapAt(700)
    suspend fun doubleClick() { tapAt(40); delay(90); tapAt(40) }

    /** Taps the screen at the tip. The pointer steps aside for the moment of the tap so the touch reaches the app. */
    private suspend fun tapAt(ms: Long) {
        show()
        val v = view
        v?.visibility = View.INVISIBLE
        delay(30)
        val path = Path().apply { moveTo(x, y) }
        suspendCoroutine { cont ->
            val ok = svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = cont.resume(Unit)
                    override fun onCancelled(g: GestureDescription?) = cont.resume(Unit)
                }, null)
            if (!ok) cont.resume(Unit)
        }
        v?.pulse()
        v?.visibility = View.VISIBLE
    }

    private fun clamp() {
        // Keep the whole ring on screen, so the pointer can always be seen.
        x = x.coerceIn(half.toFloat(), screenW - half.toFloat())
        y = y.coerceIn(half.toFloat(), screenH - half.toFloat())
    }

    /** The pointer's centre is where it clicks, so the window sits half its size up and left of (x, y). */
    private fun place() {
        val p = lp ?: return
        p.x = x.roundToInt() - half; p.y = y.roundToInt() - half
        view?.let { runCatching { wm.updateViewLayout(it, p); it.visibility = View.VISIBLE; it.invalidate() } }
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class PointerView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF9D32.toInt(); style = Paint.Style.FILL }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val edgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF050B16.toInt(); style = Paint.Style.FILL }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private var flash = 0f
        private var downX = 0f; private var downY = 0f; private var startX = 0f; private var startY = 0f
        private var downAt = 0L; private var dragged = false

        init { contentDescription = "Friday's mouse pointer" }

        fun pulse() { flash = 1f; invalidate(); postDelayed({ flash = 0f; invalidate() }, 160) }

        override fun onDraw(c: Canvas) {
            val d = density
            val cx = width / 2f; val cy = height / 2f
            // An amber ring with a dark edge (visible on light and dark screens) and a dot where it clicks.
            glow.shader = RadialGradient(cx, cy, 26 * d, (if (flash > 0) 0xCCFFD18A else 0x55FFB347).toInt(), 0x00FFB347, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, 26 * d, glow)
            ring.strokeWidth = 4 * d
            ring.color = 0xFF050B16.toInt(); c.drawCircle(cx, cy, 15 * d, ring)
            ring.strokeWidth = 2.5f * d
            ring.color = 0xFFFF9D32.toInt(); c.drawCircle(cx, cy, 15 * d, ring)
            c.drawCircle(cx, cy, 4.5f * d, edgeFill)
            c.drawCircle(cx, cy, 3.5f * d, fill)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = x; startY = y; downAt = SystemClock.uptimeMillis(); dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (dragged || abs(dx) > 8 * density || abs(dy) > 8 * density) {
                        dragged = true; x = startX + dx; y = startY + dy; clamp(); place()
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) {
                    val long = SystemClock.uptimeMillis() - downAt > 550
                    scope.launch { if (long) longPress() else click() }
                }
            }
            return true
        }
    }

    private companion object { const val TAG = "VirtualMouse" }
}
