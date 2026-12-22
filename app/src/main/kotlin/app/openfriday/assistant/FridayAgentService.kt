package app.openfriday.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

data class Overlay(val text: String, val button: String?)

/** The Accessibility service Friday uses to read the screen and tap for the person, only while a task runs. */
class FridayAgentService : AccessibilityService() {
    data class Screen(val pkg: String, val lines: List<String>, val labels: List<String>, val nodes: List<AccessibilityNodeInfo>, val hasPin: Boolean) {
        /** Changes when anything on screen moves or changes: labels plus where the first elements sit. */
        fun signature(): String = pkg + "|" + labels.joinToString("|") + "|" +
            nodes.take(12).joinToString(",") { n -> Rect().also { r -> n.getBoundsInScreen(r) }.top.toString() }
    }

    private var view: LinearLayout? = null
    private var label: TextView? = null
    private var allow: Button? = null
    private var pending: CompletableDeferred<Boolean>? = null

    override fun onServiceConnected() {
        instance = this
        applicationContext.getSharedPreferences("phone_control", Context.MODE_PRIVATE).edit().putBoolean("wanted", true).apply()
        // Listen for scrolls and content changes too (set here, not in the XML, so updates never switch the service off).
        // Without them Android keeps serving an old copy of the screen, so a scroll looked like "nothing moved".
        // Only while Friday is working, though: every scroll in every app would otherwise wake this app.
        listen(false)
    }

    /** Scroll and content events on or off; on for the length of a task or phone-control session. */
    fun listen(on: Boolean) {
        val busy = AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        runCatching { serviceInfo = serviceInfo.apply { eventTypes = if (on) eventTypes or busy else eventTypes and busy.inv() } }
    }

    /** The virtual mouse pointer (shown on request). */
    val mouse by lazy { VirtualMouse(this) }

    /** The name of the element under a point on screen, for the pay/send check before a pointer click. */
    suspend fun labelAt(x: Float, y: Float): String? {
        val screen = snapshot() ?: return null
        return withContext(Dispatchers.Main) {
            screen.nodes.indices.map { i -> i to Rect().also { screen.nodes[i].getBoundsInScreen(it) } }
                .filter { (_, r) -> r.contains(x.toInt(), y.toInt()) }
                .minByOrNull { (_, r) -> r.width().toLong() * r.height() }
                ?.let { (i, _) -> screen.labels.getOrNull(i) }
        }
    }

    /** Scroll events seen from other apps; a scroll counts as done when this goes up. */
    @Volatile var scrolls = 0L
        private set

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && event.packageName?.toString() != packageName) scrolls++
    }

    private var lastVolDown = 0L

    /** Volume-down twice within 0.7 s stops a running task. Keys pass through untouched otherwise. */
    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        if (view == null || event.keyCode != android.view.KeyEvent.KEYCODE_VOLUME_DOWN || event.action != android.view.KeyEvent.ACTION_DOWN || event.repeatCount > 0) return false
        val now = android.os.SystemClock.uptimeMillis()
        val second = now - lastVolDown < 700
        lastVolDown = if (second) 0L else now
        if (!second) return false
        pending?.complete(false); pending = null
        stopRequested?.invoke()
        return true
    }
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; removeOverlay(); runCatching { mouse.hide() }; super.onDestroy() }

    /** The screen as numbered elements the model can pick from. */
    suspend fun snapshot(): Screen? = withContext(Dispatchers.Main) {
        // The app window on screen, skipping Friday's own sheet or bar if it is still there.
        val appRoots = runCatching {
            windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { (if (it.isActive) 2 else 0) + (if (it.isFocused) 1 else 0) }
                .mapNotNull { it.root }
        }.getOrDefault(emptyList())
        val root = appRoots.firstOrNull { it.packageName?.toString() != packageName } ?: rootInActiveWindow ?: return@withContext null
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val lines = mutableListOf<String>()
        val labels = mutableListOf<String>()
        var pin = false
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || nodes.size >= 90) return
            if (!n.isVisibleToUser) return
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val hint = n.hintText?.toString()?.trim().orEmpty()
            if (n.isPassword || Regex("(?i)\\b(?:upi pin|enter pin|mpin|password|passcode|otp)\\b").containsMatchIn("$hint $text") && n.isEditable) pin = true
            val useful = n.isClickable || n.isEditable || n.isScrollable || text.isNotEmpty() || desc.isNotEmpty()
            if (useful && n.packageName?.toString() != packageName) {
                val kind = n.className?.toString()?.substringAfterLast('.') ?: "View"
                // An icon with no text gets a name from the app's own view id ("btn_search" → "search"), so no picture of the screen is ever needed.
                val idName = n.viewIdResourceName?.substringAfter(":id/")?.replace(Regex("(?i)^(?:btn|button|iv|img|ic|icon|imageview|image)_?"), "")
                    ?.replace(Regex("[_-]+"), " ")?.replace(Regex("([a-z])([A-Z])"), "$1 $2")?.lowercase()?.trim().orEmpty()
                val name = listOf(text, desc, hint).filter { it.isNotEmpty() }.distinct().joinToString(" / ").ifEmpty { if (idName.isNotEmpty()) "icon: $idName" else "" }.take(90)
                val flags = listOfNotNull("clickable".takeIf { n.isClickable }, "editable".takeIf { n.isEditable }, "scrollable".takeIf { n.isScrollable }, "checked".takeIf { n.isChecked })
                lines += "[${nodes.size}] $kind \"$name\"" + if (flags.isNotEmpty()) " (${flags.joinToString()})" else ""
                labels += name.ifEmpty { kind }
                nodes += n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        Screen(root.packageName?.toString().orEmpty(), lines, labels, nodes, pin)
    }

    /** True while one of Openfriday's own app windows (the Friday sheet or voice screen) is on screen. */
    private fun ownWindowShowing(): Boolean = runCatching {
        windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() == packageName }
    }.getOrDefault(false)

    /** Waits (up to [ms]) for Friday's sheet to close, so taps, scrolls and Back reach the app behind it. */
    suspend fun waitForOwnWindowGone(ms: Long = 3000): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (!withContext(Dispatchers.Main) { ownWindowShowing() }) { kotlinx.coroutines.delay(250); return true }
            kotlinx.coroutines.delay(100)
        }
        return false
    }

    /** The text box that has the keyboard, if any. */
    suspend fun focusedInput(): AccessibilityNodeInfo? = withContext(Dispatchers.Main) {
        runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } }.getOrNull()
    }

    /**
     * The rows of the main list on screen, top to bottom: wide, clickable elements inside a scrolling container,
     * one per row (search results, videos, messages).
     */
    suspend fun listItems(screen: Screen): List<AccessibilityNodeInfo> = withContext(Dispatchers.Main) {
        val width = resources.displayMetrics.widthPixels
        fun scroller(n: AccessibilityNodeInfo): AccessibilityNodeInfo? { var p = n.parent; var d = 0; while (p != null && d < 12) { if (p.isScrollable) return p; p = p.parent; d++ }; return null }
        val rows = screen.nodes.mapIndexedNotNull { i, n ->
            n.refresh()
            val r = Rect().also { n.getBoundsInScreen(it) }
            val label = screen.labels.getOrNull(i).orEmpty()
            val box = scroller(n)?.let { p -> Rect().also { p.getBoundsInScreen(it) } }
            // Skip rows half hidden under the top of the list: "the first result" is the first one you can see.
            if (n.isVisibleToUser && n.isClickable && !n.isEditable && r.width() > width * 0.45 && r.height() > 40 && label.isNotBlank() && box != null &&
                r.top >= box.top - 4 && r.top < box.bottom) n to r else null
        }
        // One element per row, in reading order.
        rows.sortedBy { it.second.top }.fold(mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()) { acc, cur ->
            if (acc.none { kotlin.math.abs(it.second.top - cur.second.top) < 24 || it.second.contains(cur.second) || cur.second.contains(it.second) }) acc += cur
            acc
        }.map { it.first }
    }

    /** Clicks the node, or its nearest clickable parent, or taps its centre. */
    suspend fun tap(n: AccessibilityNodeInfo) = withContext(Dispatchers.Main) {
        if (mouse.showing) {
            // Show where Friday taps: an outline around it, then the pointer glides there and presses.
            val r = Rect().also { n.getBoundsInScreen(it) }
            mouse.highlight(r); delay(260)
            mouse.glideTo(r.exactCenterX(), r.exactCenterY()); mouse.pressMark()
        }
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withContext
        val r = Rect().also { n.getBoundsInScreen(it) }
        gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 60)
    }

    /** Long-presses the node: its own long-click action when it has one, otherwise a held finger at its centre. */
    suspend fun hold(n: AccessibilityNodeInfo) = withContext(Dispatchers.Main) {
        val r = Rect().also { n.getBoundsInScreen(it) }
        if (mouse.showing) { mouse.highlight(r); delay(260); mouse.glideTo(r.exactCenterX(), r.exactCenterY()); mouse.pressMark() }
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isLongClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) return@withContext
        gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 700)
    }

    /** Drags from one node to another: holds the first for a moment (so lists let it be picked up), then moves. */
    suspend fun drag(from: AccessibilityNodeInfo, to: AccessibilityNodeInfo) = withContext(Dispatchers.Main) {
        val a = Rect().also { from.getBoundsInScreen(it) }
        val b = Rect().also { to.getBoundsInScreen(it) }
        val (ax, ay) = a.exactCenterX() to a.exactCenterY()
        val (bx, by) = b.exactCenterX() to b.exactCenterY()
        if (mouse.showing) { mouse.highlight(a); delay(260); mouse.glideTo(ax, ay); mouse.pressMark() }
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(ax, ay); lineTo(ax + 1f, ay) }, 0, 600, true)
        val move = hold.continueStroke(Path().apply { moveTo(ax + 1f, ay); lineTo(bx, by) }, 0, 800, false)
        dispatch(GestureDescription.Builder().addStroke(hold).build())
        if (mouse.showing) { mouse.highlight(b); scope.launch { mouse.glideTo(bx, by, 800) } }
        dispatch(GestureDescription.Builder().addStroke(move).build())
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private suspend fun dispatch(g: GestureDescription) = suspendCoroutine { cont ->
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = cont.resume(Unit)
            override fun onCancelled(g: GestureDescription?) = cont.resume(Unit)
        }, null)
        if (!ok) cont.resume(Unit)
    }

    suspend fun scroll(down: Boolean) = withContext(Dispatchers.Main) {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val (from, to) = if (down) m.heightPixels * 0.7f to m.heightPixels * 0.3f else m.heightPixels * 0.3f to m.heightPixels * 0.7f
        if (mouse.showing) { mouse.glideTo(x, from, 180); mouse.pressMark() }
        gesture(Path().apply { moveTo(x, from); lineTo(x, to) }, 350)
        if (mouse.showing) mouse.glideTo(x, to, 200)
    }

    suspend fun swipe(left: Boolean) = withContext(Dispatchers.Main) {
        val m = resources.displayMetrics
        val y = m.heightPixels / 2f
        val (from, to) = if (left) m.widthPixels * 0.85f to m.widthPixels * 0.15f else m.widthPixels * 0.15f to m.widthPixels * 0.85f
        gesture(Path().apply { moveTo(from, y); lineTo(to, y) }, 300)
    }

    private suspend fun gesture(p: Path, ms: Long) = suspendCoroutine { cont ->
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) = cont.resume(Unit)
            override fun onCancelled(g: GestureDescription?) = cont.resume(Unit)
        }, null)
        if (!ok) cont.resume(Unit)
    }

    /** Shows a question with [button] and Stop; true when the person taps [button]. */
    suspend fun ask(question: String, button: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        pending = d
        withContext(Dispatchers.Main) { overlay(Overlay(question, button)) }
        // Nobody answered for 5 minutes: switch off rather than wait on screen forever.
        val ok = kotlinx.coroutines.withTimeoutOrNull(QUIET_MS) { d.await() } ?: false
        Log.i("PhoneAgent", "asked the person (${question.take(40)}…): ${if (ok) "continue" else "stop"}")
        return ok.also { withContext(Dispatchers.Main) { overlay(Overlay(if (it) "Continuing…" else "Stopping…", null)) } }
    }

    /** The status pill at the top of the screen, with Stop (and a button when asking); null removes it. */
    fun overlay(o: Overlay?) {
        android.os.Handler(mainLooper).post {
            if (o == null) { pending?.complete(false); pending = null; removeOverlay(); return@post }
            if (view == null) addOverlay()
            label?.text = o.text
            allow?.visibility = if (o.button != null) android.view.View.VISIBLE else android.view.View.GONE
            allow?.text = o.button ?: ""
        }
    }

    private fun addOverlay() {
        val dp = resources.displayMetrics.density
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF01A2D4A.toInt(), 0xF00B1424.toInt())).apply { cornerRadius = 28 * dp; setStroke((1.5f * dp).toInt(), 0xFF3D7BFF.toInt()) }
        }
        val t = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; maxLines = 3 }
        bar.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val yes = Button(this).apply {
            isAllCaps = false; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 20 * dp; setColor(0xFF3D7BFF.toInt()) }
            setOnClickListener { pending?.complete(true); pending = null }
        }
        bar.addView(yes, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (40 * dp).toInt()).apply { marginStart = (6 * dp).toInt() })
        val stop = Button(this).apply {
            text = "Stop"; isAllCaps = false; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 20 * dp; setColor(0xFFE5484D.toInt()) }
            setOnClickListener { pending?.complete(false); pending = null; stopRequested?.invoke() }
        }
        bar.addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (40 * dp).toInt()).apply { marginStart = (6 * dp).toInt() })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = (36 * dp).toInt(); horizontalMargin = 0.03f }
        getSystemService(WindowManager::class.java).addView(bar, lp)
        view = bar; label = t; allow = yes
    }

    private fun removeOverlay() {
        view?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        view = null; label = null; allow = null
    }

    companion object {
        @Volatile var instance: FridayAgentService? = null
        /** Set by PhoneAgent so the overlay's Stop ends the task. */
        @Volatile var stopRequested: (() -> Unit)? = null
        private const val QUIET_MS = 5 * 60_000L
    }
}
