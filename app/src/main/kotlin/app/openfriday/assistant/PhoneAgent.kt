package app.openfriday.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Friday drives apps on screen, step by step, to reach a spoken goal ("book an Uber home"), the way a person
 * would: it reads what's on screen through Accessibility, asks the chosen model for the next tap, and does it.
 *
 * Rules that the model can't override:
 * - Before any tap that pays, sends, books, orders, posts, transfers or deletes, it stops and asks the person.
 * - It never types into PIN or password fields; the person enters those and taps Continue.
 * - Screens from bank, UPI, payment, investing and health apps go only to the home-network or offline model,
 *   never to a cloud model (Got's choice, 18 Dec 2026). With no such model it hands that step back.
 * - At most 25 steps; after every 8 screens it asks whether to keep going. A Stop button is always on screen,
 *   pressing volume-down twice stops it, and a question left unanswered for 5 minutes ends the task.
 * - Every tap and typed text is kept in [AgentLog] on the phone.
 */
@Singleton
class PhoneAgent @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voice: Voice,
    private val brain: CloudBrain,
    private val local: LocalModels,
    private val onDevice: OnDevice,
    private val log: AgentLog,
) {
    val running = MutableStateFlow(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    init { FridayAgentService.stopRequested = { mode.value = false; stop() } }

    fun serviceOn(): Boolean = FridayAgentService.instance != null

    /** Phone control mode: while on, everything said or typed to Friday goes straight to the agent. */
    val mode = MutableStateFlow(false)
    private val pc = PhoneControl(context)
    fun canSwitchItself() = pc.canSwitchItself()
    fun restricted() = pc.restricted()
    fun enable() = pc.enable()
    fun disable() { mode.value = false; pc.disable() }

    /** The model that will drive, for the setup screen; null means none can (only Gemini Nano). */
    suspend fun driverLabel(): String? = drivers().first?.label

    fun openSettings() = pc.openSettings()

    fun stop() { job?.cancel(); job = null; running.value = false; FridayAgentService.instance?.overlay(null) }

    fun start(goal: String) {
        stop()
        running.value = true
        job = scope.launch {
            val steps = mutableListOf<String>()
            val model = arrayOf("")
            FridayStatus.start()
            Log.i(TAG, "task started (${goal.length} chars)")
            val result = try {
                runCatching { loop(goal, steps, model) }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) "Stopped." else "I had to stop: ${e.message}" }
            } finally { FridayStatus.stop() }
            Log.i(TAG, "task ended after ${steps.size} steps with ${model[0].ifBlank { "no model" }}: ${result.take(80)}")
            runCatching { log.add(AgentRun(System.currentTimeMillis(), goal, model[0].ifBlank { "no model" }, steps.toList(), result)) }
            running.value = false
            if (!mode.value || result == "Stopped.") {
                FridayAgentService.instance?.overlay(null)
                runCatching { voice.speak(result) }
                return@launch
            }
            // Phone control mode: report, then wait on the bar for the next task until it's turned off.
            runCatching { voice.speakAndWait(result.take(300)) }
            val next = nextTask(result)
            if (next == null) {
                mode.value = false
                FridayAgentService.instance?.overlay(null)
                runCatching { voice.speak("Phone control off.") }
            } else scope.launch { start(next) }
        }
    }

    /**
     * Hands-free: after each task Friday listens for the next goal by itself. After two silent tries the bar waits
     * with a mic button (and "Hey Friday" still works). Stop, "that's all", or five quiet minutes end the mode (null).
     */
    private suspend fun nextTask(result: String): String? {
        val svc = FridayAgentService.instance ?: return null
        var silent = 0
        while (mode.value) {
            if (silent >= 2) {
                val wants = svc.ask("${result.take(80)}\nSay \"Hey ${voice.prefs.first().name}\" or tap the mic for the next task.", "🎤")
                if (!wants || !mode.value) return null
                silent = 0
            }
            svc.overlay(Overlay("Listening for your next task…", null))
            // The wake word lets go of the mic while Friday listens.
            WakeControl.holds.value += 1
            val heard = try {
                kotlinx.coroutines.delay(250)
                withContext(Dispatchers.Main) {
                    val d = CompletableDeferred<String?>()
                    voice.listen { d.complete(it) }
                    d
                }.await()?.trim()
            } finally { WakeControl.holds.value -= 1 }
            Log.i(TAG, "next task heard (${heard?.length ?: 0} chars)")
            if (heard.isNullOrBlank()) { silent++; continue }
            if (Regex("""(?i)^(?:stop|that'?s all|that is all|done|nothing|no thanks?|phone control off|turn off phone control|exit|cancel)\b""").containsMatchIn(heard)) return null
            return heard
        }
        return null
    }

    /** One model to drive with: cloud and home models through CloudBrain, offline ones on the phone. */
    private open class Driver(open val label: String, val private: Boolean, val provider: CloudBrain.Provider? = null, open val ask: suspend (String, String) -> String?)

    /**
     * The models that can drive, best first: the chosen cloud model, then any other free cloud model with a key,
     * then the home-network model, then an offline model. Gemini Nano can't (Google only runs it while Openfriday is
     * on screen). The second driver is for bank, UPI and health screens: home-network or offline only.
     */
    private suspend fun drivers(): Pair<Driver?, Driver?> {
        val p = voice.prefs.first()
        val chosen = CloudBrain.Provider.of(p.brain)?.takeIf { brain.hasKey(it) }
        fun remote(pr: CloudBrain.Provider, m: String?) = Driver(pr.label, pr == CloudBrain.Provider.LOCAL, pr) { sys, input -> brain.complete(pr, m, sys, input) }
        val offlineId = (if (p.brain == OnDevice.OFFLINE) p.brainModel else null) ?: local.installedChat().firstOrNull()
        val offline = offlineId?.let { id -> Driver(local.label(id), true) { sys, input -> local.generate(id, "$sys\n\n$input", 0.1f, 200) } }
        val home = if (brain.hasKey(CloudBrain.Provider.LOCAL)) remote(CloudBrain.Provider.LOCAL, if (chosen == CloudBrain.Provider.LOCAL) p.brainModel else null) else null
        val cloud = buildList {
            if (chosen != null && chosen != CloudBrain.Provider.LOCAL) add(remote(chosen, p.brainModel))
            CloudBrain.Provider.free.filter { it != chosen && brain.hasKey(it) }.sortedBy { brain.resting(it) }.forEach { add(remote(it, null)) }
        }.sortedBy { d -> CloudBrain.Provider.entries.firstOrNull { it.label == d.label }?.let { brain.resting(it) } ?: false }
        val main = if (chosen == CloudBrain.Provider.LOCAL) listOfNotNull(home, offline) else cloud + listOfNotNull(home, offline)
        val private = listOfNotNull(home, offline)
        Log.i(TAG, "drivers: ${main.joinToString { it.label }.ifBlank { "none" }}; private: ${private.joinToString { it.label }.ifBlank { "none" }}")
        return chainOf(main) to chainOf(private)
    }

    @Volatile private var lastError: String? = null

    /** One model call with a hard 35 s limit (a stuck network call can't hold the task); the error is kept for the reply. */
    private suspend fun timed(driver: Driver, input: String): String? {
        lastError = null
        return try {
            capped(CALL_MS) { driver.ask(SYSTEM, input) } ?: run { Log.w(TAG, "${driver.label} gave no answer in ${CALL_MS / 1000} s"); null }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            lastError = e.message?.take(160); Log.w(TAG, "${driver.label} failed: ${e.message?.take(160)}"); null
        }
    }

    /**
     * Runs [block] off the task's own coroutine and stops waiting after [ms], even if a blocking network call
     * underneath doesn't notice the cancel (it finishes, unseen, in the background).
     */
    private suspend fun <T> capped(ms: Long, block: suspend () -> T?): T? {
        val d = scope.async(Dispatchers.IO) { block() }
        return try { withTimeoutOrNull(ms) { d.await() } } finally { if (d.isActive) d.cancel() }
    }

    /**
     * Tries each model in turn when one fails or is slow (free limit, no network, empty answer), skipping ones that
     * are resting after a recent failure; [Driver.label] names the last one used.
     */
    private fun chainOf(list: List<Driver>): Driver? {
        if (list.isEmpty()) return null
        if (list.size == 1) return list[0]
        var used = list[0].label
        return object : Driver(list[0].label, list.all { it.private }, null, { _, _ -> null }) {
            override val label get() = used
            override val ask: suspend (String, String) -> String? = { sys, input ->
                var answer: String? = null
                val order = list.sortedBy { d -> d.provider?.let { brain.resting(it) } ?: false }
                for (d in order) {
                    answer = try {
                        capped(PER_MODEL_MS) { d.ask(sys, input) }.also {
                            if (it == null) { Log.w(TAG, "${d.label} gave no answer in ${PER_MODEL_MS / 1000} s"); d.provider?.let { p -> brain.noteFailure(p, java.io.InterruptedIOException("timeout")) } }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        Log.w(TAG, "${d.label} failed: ${e.message?.take(120)}"); null
                    }?.takeIf { it.isNotBlank() }
                    if (answer != null) { used = d.label; break }
                }
                answer
            }
        }
    }

    private suspend fun loop(goal: String, done: MutableList<String>, model: Array<String>): String {
        val svc = FridayAgentService.instance ?: return "Turn on Openfriday under Accessibility → Installed apps first."
        val (main, privateDriver) = drivers()
        // Google only lets Gemini Nano run while Openfriday itself is on screen, so it can't drive other apps.
        if (main == null) return "I need a model that can use apps: add a free Gemini, NVIDIA or OpenRouter key in Settings → Connections " +
            "(Gemini Nano only works inside Openfriday). Then ask again."
        model[0] = main?.label.orEmpty()
        svc.overlay(Overlay("Working on: $goal", null))
        quickSearch(goal)?.let { return it }
        var ownScreens = 0
        // "Open Chrome and search…": open the app straight away rather than asking a model to find it.
        Regex("""(?i)^(?:please\s+)?(?:open|launch|start|go to)\s+(.+?)(?:\s+(?:and|then|to)\b.*|,.*)?$""").find(goal.trim())?.groupValues?.get(1)?.let { app ->
            if (openApp(app)) { done += "opened $app"; Log.i(TAG, "opened the app named in the goal") }
        }
        repeat(MAX_STEPS) { step ->
            if (step > 0 && step % CHECK_IN == 0) {
                val more = svc.ask("I've gone through $step screens and I'm not done yet. Keep going?", "Keep going")
                if (!more) return "Okay, I stopped after $step screens."
                done += "the person said keep going"
            }
            delay(if (step == 0) 900 else 1400)
            val screen = svc.snapshot() ?: return "I can't read the screen right now."
            // Friday's own screen (the sheet still closing): never read it, just get out of the way.
            if (screen.pkg == context.packageName) {
                if (++ownScreens > 2) return "Openfriday stayed on screen, so I couldn't get to the app. Try again from the home screen."
                Log.i(TAG, "step ${step + 1}: Openfriday on screen, going home")
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return@repeat
            }
            val sensitiveApp = isSensitive(screen.pkg) || screen.hasPin
            val driver = if (sensitiveApp) privateDriver else main
            driver?.let { model[0] = it.label }
            if (driver == null) {
                Log.i(TAG, "step ${step + 1}: protected app ${screen.pkg}, no private model")
                val ok = svc.ask("This is a money or health app, so I won't send it to a cloud model. Finish this part yourself, then tap Continue.", "Continue")
                if (!ok) return "Stopped."
                done += "the person handled a step in ${screen.pkg} themselves"
                return@repeat
            }
            if (screen.hasPin) {
                val ok = svc.ask("Enter your PIN or password yourself, then tap Continue.", "Continue")
                if (!ok) return "Stopped."
                done += "the person entered a PIN"
                return@repeat
            }
            val input = buildString {
                appendLine("Goal: $goal")
                if (done.isNotEmpty()) appendLine("Done so far:\n" + done.takeLast(8).joinToString("\n") { "- $it" })
                appendLine("Screen (app ${screen.pkg}):")
                appendLine(screen.lines.joinToString("\n"))
            }
            svc.overlay(Overlay("Step ${step + 1}: thinking (${driver.label})…", null))
            // Small offline models sometimes fail on a long screen: retry with a shorter one, then fall back to Gemini Nano.
            val short = input.lines().take(50).joinToString("\n") { it.take(70) }
            val t0 = System.currentTimeMillis()
            // Only offline models get a second try with a shorter screen; cloud ones already fell back to each other.
            val raw = timed(driver, input) ?: (if (driver.private) timed(driver, short) else null)
                ?: return (lastError?.let { "$it " } ?: "${driver.label} didn't answer in time, so I stopped. ") +
                    "Add a second free key (NVIDIA or OpenRouter) in Settings → Connections so I can switch when one is busy."
            val a = parse(raw) ?: run { Log.w(TAG, "step ${step + 1}: reply wasn't an action (${raw.length} chars)"); done += "(the last reply wasn't a valid action)"; return@repeat }
            Log.i(TAG, "step ${step + 1} (${driver.label}, ${System.currentTimeMillis() - t0} ms, ${screen.pkg}): ${a.action}")
            val say = a.say.orEmpty()
            when (a.action) {
                "done" -> return say.ifBlank { "Done." }
                "ask" -> {
                    val ok = svc.ask(say.ifBlank { "I need you to do something here." }, "Continue")
                    if (!ok) return "Stopped."
                    done += "asked the person: $say"
                }
                "open_app" -> {
                    val name = a.app ?: a.text ?: ""
                    if (!openApp(name)) done += "couldn't find an app called $name" else done += "opened $name"
                }
                "back" -> { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); done += "went back" }
                "home" -> { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME); done += "went home" }
                "scroll_down", "scroll_up" -> { svc.scroll(a.action == "scroll_down"); done += a.action.replace('_', ' ') }
                "wait" -> { delay(2000); done += "waited" }
                "tap", "type" -> {
                    val el = a.id?.let { screen.nodes.getOrNull(it) } ?: run { done += "tried element ${a.id}, which isn't on screen"; return@repeat }
                    val label = screen.labels.getOrNull(a.id).orEmpty()
                    if (a.action == "type") {
                        if (el.isPassword) { done += "refused to type into a password field"; return@repeat }
                        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text.orEmpty()) }
                        el.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        el.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        done += "typed \"${a.text}\" into $label"
                    } else {
                        if (needsOk(label) || needsOk(say)) {
                            val ok = svc.ask("Tap \"${label.take(60)}\"? ${say.take(120)}", "Allow")
                            if (!ok) return "Okay, I stopped before \"${label.take(40)}\"."
                        }
                        svc.overlay(Overlay("Tapping ${label.take(40)}", null))
                        svc.tap(el)
                        done += "tapped $label"
                    }
                }
                else -> done += "(unknown action ${a.action})"
            }
        }
        return "I ran out of steps before finishing. Here's where I got to; you can carry on."
    }

    private data class Action(val action: String, val id: Int?, val text: String?, val app: String?, val say: String?)

    private fun parse(raw: String): Action? = runCatching {
        val body = Regex("""\{[\s\S]*\}""").find(raw.replace(Regex("(?s)<think>.*?</think>"), ""))?.value ?: return null
        val o = json.parseToJsonElement(body).jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
        Action(s("action")?.lowercase() ?: return null, o["id"]?.jsonPrimitive?.intOrNull, s("text"), s("app"), s("say"))
    }.getOrNull()

    /** "Open YouTube and search lofi", "search Spider-Man on Chrome": one intent, no model needed. */
    private fun quickSearch(goal: String): String? {
        val g = goal.trim().removeSuffix(".")
        val apps = "youtube|chrome|google|play store|maps|google maps|spotify"
        val (app, q) = Regex("""(?i)^(?:please\s+)?(?:open\s+)?($apps)\s+(?:and\s+)?(?:search|look up|find)\s+(?:for\s+)?(.+)$""").find(g)
            ?.let { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
            ?: Regex("""(?i)^(?:please\s+)?(?:search|look up|find)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+($apps)$""").find(g)
                ?.let { it.groupValues[2].lowercase() to it.groupValues[1].trim() }
            ?: return null
        val enc = android.net.Uri.encode(q)
        val intent = when (app) {
            "youtube" -> Intent(Intent.ACTION_SEARCH).setPackage(EXT_YOUTUBE).putExtra("query", q)
            "chrome" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=$enc")).setPackage("com.android.chrome")
            "google" -> Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q)
            "play store" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=$enc"))
            "spotify" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("spotify:search:$enc"))
            else -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=$enc"))
        }
        val ok = launch(intent) || (app == "youtube" && launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/results?search_query=$enc"))))
        Log.i(TAG, "quick search in $app: ${if (ok) "opened" else "failed"}")
        return if (ok) "Here's $q on ${app.replaceFirstChar { it.uppercase() }}." else null
    }

    /** Starts from the Accessibility service when it's on: Android lets it open apps from the background. */
    private fun launch(i: Intent): Boolean = runCatching {
        (FridayAgentService.instance ?: context).startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrElse { Log.w(TAG, "couldn't open: ${it.message?.take(80)}"); false }

    private fun openApp(name: String): Boolean {
        val pm = context.packageManager
        val n = name.lowercase().trim()
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == n }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(n) || n.contains(it.loadLabel(pm).toString().lowercase()) }
            ?: return false
        return pm.getLaunchIntentForPackage(hit.activityInfo.packageName)?.let { launch(it) } ?: false
    }

    companion object {
        private const val TAG = "PhoneAgent"
        private const val MAX_STEPS = 25
        /** A whole step's model call, across every fallback. */
        private const val CALL_MS = 75_000L
        /** One model's turn in the fallback chain. */
        private const val PER_MODEL_MS = 22_000L
        private const val EXT_YOUTUBE = "com.google.android.youtube"
        /** Screens between "keep going?" check-ins. */
        private const val CHECK_IN = 8

        /** Taps that commit money, messages or bookings always wait for the person. */
        fun needsOk(label: String) = Regex(
            """(?i)\b(?:pay|paid|send|sent|submit|confirm|place order|order now|buy|book|checkout|check out|proceed|transfer|withdraw|delete|remove|post|publish|share|request ride|request|subscribe|purchase|donate|accept|agree|call)\b""",
        ).containsMatchIn(label)

        private val sensitivePkgs = setOf(
            "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp", "com.dreamplug.androidapp",
            "com.csam.icici.bank.imobile", "com.snapwork.hdfc", "com.hdfcbank.payzapp", "com.canarabank.mobility", "com.sbi.lotusintouch",
            "com.samsung.android.spay", "com.nextbillion.groww", "in.indwealth", "com.zerodha.kite3", "com.mobikwik_new", "com.freecharge.android",
            "com.sec.android.app.shealth", "com.google.android.apps.fitness", "com.google.android.apps.healthdata", "com.fitbit.FitbitMobile",
            "com.android.vending.billing",
        )

        fun isSensitive(pkg: String) = pkg in sensitivePkgs || Regex("(?i)bank|upi|wallet|pay\\b|health|insurance|loan|mutualfund|demat").containsMatchIn(pkg)

        private val SYSTEM = """
            You operate an Android phone for the user, one step at a time, to reach their goal. You see the current screen as numbered elements.
            Reply with ONLY one JSON object and nothing else:
            {"action": "tap" | "type" | "scroll_down" | "scroll_up" | "back" | "home" | "open_app" | "wait" | "ask" | "done", "id": <element number for tap/type>, "text": "<text to type>", "app": "<app name for open_app>", "say": "<one short sentence for the user>"}
            - Start with open_app when the right app isn't open.
            - Use done when the goal is reached (say what happened) or can't be done (say why).
            - Use ask when the user must choose something or log in.
            - Never type passwords, PINs or OTPs. Prefer the cheapest or default option unless the goal says otherwise.
            - Payments, sends and bookings will be confirmed by the user; just tap the button.
        """.trimIndent()
    }
}

data class Overlay(val text: String, val button: String?)

/** The Accessibility service Friday uses to read the screen and tap for the person, only while a task runs. */
class FridayAgentService : AccessibilityService() {
    data class Screen(val pkg: String, val lines: List<String>, val labels: List<String>, val nodes: List<AccessibilityNodeInfo>, val hasPin: Boolean)

    private var view: LinearLayout? = null
    private var label: TextView? = null
    private var allow: Button? = null
    private var pending: CompletableDeferred<Boolean>? = null

    override fun onServiceConnected() {
        instance = this
        applicationContext.getSharedPreferences("phone_control", Context.MODE_PRIVATE).edit().putBoolean("wanted", true).apply()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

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
    override fun onDestroy() { instance = null; removeOverlay(); super.onDestroy() }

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

    /** Clicks the node, or its nearest clickable parent, or taps its centre. */
    suspend fun tap(n: AccessibilityNodeInfo) = withContext(Dispatchers.Main) {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        if (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withContext
        val r = Rect().also { n.getBoundsInScreen(it) }
        gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, 60)
    }

    suspend fun scroll(down: Boolean) = withContext(Dispatchers.Main) {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val (from, to) = if (down) m.heightPixels * 0.7f to m.heightPixels * 0.3f else m.heightPixels * 0.3f to m.heightPixels * 0.7f
        gesture(Path().apply { moveTo(x, from); lineTo(x, to) }, 350)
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

/** Starts the app after an update, so [PhoneAgent.restoreAfterUpdate] can switch phone control back on. */
class PackageReplacedReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) PhoneControl(context).restoreAfterUpdate()
    }
}

/** Switching the Accessibility service on and off; light enough to run when the app starts. */
class PhoneControl(private val context: Context) {
    private val prefs = context.getSharedPreferences("phone_control", Context.MODE_PRIVATE)
    private val component get() = android.content.ComponentName(context, FridayAgentService::class.java).flattenToString()
    private val resolver get() = context.contentResolver

    /** True once Got ran `adb shell pm grant app.openfriday android.permission.WRITE_SECURE_SETTINGS`: then one tap turns it on. */
    fun canSwitchItself() = context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Android blocks Accessibility for apps installed outside a store until "Allow restricted settings" is tapped in App info. */
    fun restricted(): Boolean = runCatching {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), context.packageName) != android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun services() = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').filter { it.isNotBlank() }
    private fun listed() = services().any { it.equals(component, ignoreCase = true) }

    /**
     * Turns phone control on. With the secure-settings grant it switches the service on itself (and again after each
     * update, which Android uses to switch it off). Without it, it opens Openfriday's own Accessibility page, or
     * App info first when restricted settings still block it. Returns true when it's on now.
     */
    fun enable(): Boolean {
        prefs.edit().putBoolean("wanted", true).apply()
        if (canSwitchItself() && switchOn()) return true
        val intent = if (restricted()) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
            else Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component)
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { openSettings() }
        return false
    }

    /** Turns it off: with the grant it switches the service off, otherwise it opens the Accessibility page. */
    fun disable() {
        prefs.edit().putBoolean("wanted", false).apply()
        val done = canSwitchItself() && runCatching {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services().filterNot { it.equals(component, ignoreCase = true) }.joinToString(":"))
        }.isSuccess
        if (!done) openSettings()
    }

    fun openSettings() = runCatching {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun switchOn(): Boolean = runCatching {
        if (!listed()) Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (services() + component).joinToString(":"))
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrElse { android.util.Log.w("PhoneAgent", "couldn't switch the service on: ${it.message}"); false }

    /** An update switches the service off, so switch it back on if Got wanted it. */
    fun restoreAfterUpdate() {
        if (prefs.getBoolean("wanted", false) && canSwitchItself() && !listed()) {
            android.util.Log.i("PhoneAgent", "switching phone control back on after an update")
            switchOn()
        }
    }
}
