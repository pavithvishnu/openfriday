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
import kotlinx.serialization.json.jsonArray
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
 *   never to a cloud model (by design). With no such model it hands that step back.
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

    init {
        FridayAgentService.stopRequested = { mode.value = false; stop() }
    }

    /** When the current session ends (0 when off). "More time" adds ten minutes. */
    val endsAt = MutableStateFlow(0L)
    /** "Mute mic": Friday stops listening for tasks but the session stays on (tap Unmute or say "Hey Friday"). */
    val micMuted = MutableStateFlow(false)
    private var timer: Job? = null

    private fun armTimer() {
        timer?.cancel()
        timer = scope.launch {
            kotlinx.coroutines.delay((endsAt.value - System.currentTimeMillis()).coerceAtLeast(0))
            if (!mode.value) return@launch
            Log.i(TAG, "session time is up")
            mode.value = false
            if (running.value) runCatching { voice.speak("Ten minutes are up. I'll finish this task, then phone control turns off.") }
            else { stop(); runCatching { voice.speak("Ten minutes are up, so phone control is off.") } }
        }
    }

    /**
     * Starts a session from the Quick Settings tile or the home-screen widget: the pointer says hello and Friday
     * listens for the first task, then keeps taking tasks until Stop, "that's all", or ten minutes. False when the
     * Accessibility service is off (the caller opens its setup page).
     */
    fun beginSession(): Boolean {
        val svc = FridayAgentService.instance ?: return false
        stop()
        mode.value = true
        job = scope.launch {
            runCatching { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }
            withContext(Dispatchers.Main) { svc.mouse.show("Hi! What should I do?") }
            runCatching { voice.speakAndWait("What should I do?") }
            val first = nextTask("Phone control is on for ten minutes.")
            if (first == null) {
                mode.value = false
                svc.overlay(null); pointerDone(force = true)
                runCatching { voice.speak("Phone control off.") }
            } else scope.launch { start(first) }
        }
        return true
    }

    /** Ends the session now (the tile tapped again, or the widget). */
    fun endSession() {
        mode.value = false
        stop()
        scope.launch { runCatching { voice.speak("Phone control off.") } }
    }

    fun setupIntent(): Intent = pc.setupIntent()

    fun serviceOn(): Boolean = FridayAgentService.instance != null

    /** Phone control mode: while on, everything said or typed to Friday goes straight to the agent. */
    val mode = MutableStateFlow(false)
    private val pc = PhoneControl(context)

    init {
        // Like Joyride, a phone-control session lasts ten minutes, however it was started; the tile and widget follow it.
        scope.launch {
            mode.collect { on ->
                if (on && endsAt.value == 0L) { endsAt.value = System.currentTimeMillis() + SESSION_MS; armTimer() }
                if (!on) { endsAt.value = 0L; timer?.cancel(); micMuted.value = false }
                if (on || !running.value) FridayAgentService.instance?.listen(on)
                PhoneControlSurfaces.refresh(context, on)
            }
        }
    }
    fun canSwitchItself() = pc.canSwitchItself()
    fun restricted() = pc.restricted()
    fun enable() = pc.enable()
    fun disable() { mode.value = false; pc.disable() }

    /** The model that will drive, for the setup screen; null means none can (only Gemini Nano). */
    suspend fun driverLabel(): String? = drivers().first?.label

    fun openSettings() = pc.openSettings()

    /** True when the last task simply worked: Friday plays a short tone instead of reading the result out. */
    @Volatile private var quietOk = false
    @Volatile private var lastCommandsOk = false

    private fun doneTone() = runCatching {
        val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 60)
        tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 180)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tg.release() }, 400)
    }

    fun stop() { job?.cancel(); job = null; running.value = false; FridayAgentService.instance?.overlay(null); pointerDone(force = true) }

    /** Like Joyride's Joy, the pointer is on screen while Friday works, then leaves unless the person asked for it. */
    private fun pointerFor(goal: String) {
        if (PhoneCommand.parseAll(goal)?.all { it is PhoneCommand.Pointer } == true) return
        FridayAgentService.instance?.let { svc -> scope.launch(Dispatchers.Main) { svc.mouse.show() } }
    }

    private fun pointerDone(force: Boolean = false) {
        val svc = FridayAgentService.instance ?: return
        if (svc.mouse.asked || (mode.value && !force)) return
        scope.launch(Dispatchers.Main) { svc.mouse.hide() }
    }

    fun start(goal: String) {
        stop()
        running.value = true
        job = scope.launch {
            val steps = mutableListOf<String>()
            val model = arrayOf("")
            FridayStatus.start()
            FridayAgentService.instance?.listen(true)
            pointerFor(goal)
            Log.i(TAG, "task started (${goal.length} chars)")
            val result = try {
                runCatching { loop(goal, steps, model) }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) "Stopped." else "I had to stop: ${e.message}" }
            } finally { FridayStatus.stop(); if (!mode.value) FridayAgentService.instance?.listen(false) }
            Log.i(TAG, "task ended after ${steps.size} steps with ${model[0].ifBlank { "no model" }}: ${result.take(80)}")
            runCatching { log.add(AgentRun(System.currentTimeMillis(), goal, model[0].ifBlank { "no model" }, steps.toList(), result)) }
            running.value = false
            if (!mode.value || result == "Stopped.") {
                FridayAgentService.instance?.overlay(null)
                pointerDone()
                if (quietOk) doneTone() else runCatching { voice.speak(result) }
                return@launch
            }
            // Phone control mode: report, then wait on the bar for the next task until it's turned off.
            // A task that simply worked gets a short tone (the bar shows what happened); problems and answers are spoken.
            if (quietOk) { doneTone(); kotlinx.coroutines.delay(250) } else runCatching { voice.speakAndWait(result.take(300)) }
            val next = nextTask(result)
            if (next == null) {
                mode.value = false
                FridayAgentService.instance?.overlay(null)
                pointerDone(force = true)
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
            if (micMuted.value) {
                val unmute = svc.ask("Mic muted. I'm still on. Tap Unmute when you want to talk.", "🎤 Unmute")
                if (!unmute || !mode.value) return null
                micMuted.value = false; silent = 0
                continue
            }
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
            if (Regex("""(?i)^(?:mute|mute (?:the |your )?mic(?:rophone)?|stop listening|be quiet|quiet|shush)\.?$""").containsMatchIn(heard)) {
                micMuted.value = true
                runCatching { voice.speak("Mic muted.") }
                continue
            }
            if (Regex("""(?i)^(?:more time|ten more minutes|10 more minutes|extend|give me more time|keep it on)\.?$""").containsMatchIn(heard)) {
                endsAt.value = maxOf(endsAt.value, System.currentTimeMillis()) + SESSION_MS; armTimer()
                runCatching { voice.speakAndWait("Ten more minutes.") }
                continue
            }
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
    private suspend fun timed(driver: Driver, input: String, system: String = SYSTEM): String? {
        lastError = null
        return try {
            capped(CALL_MS) { driver.ask(system, input) } ?: run { Log.w(TAG, "${driver.label} gave no answer in ${CALL_MS / 1000} s"); null }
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

    /** Asks for a short plan, shows it on the bar and reads it out; empty if no model answers quickly. */
    private suspend fun makePlan(goal: String, driver: Driver, svc: FridayAgentService): List<String> {
        svc.overlay(Overlay("Planning: $goal", null))
        val raw = timed(driver, "Goal: $goal", PLAN_SYSTEM) ?: return emptyList()
        val steps = runCatching {
            json.parseToJsonElement(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).jsonObject["steps"]!!.jsonArray
                .mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList()).take(6)
        if (steps.isEmpty()) return emptyList()
        Log.i(TAG, "plan: ${steps.size} steps")
        svc.overlay(Overlay("Plan:\n" + steps.mapIndexed { i, p -> "${i + 1}. ${p.take(50)}" }.joinToString("\n"), null))
        runCatching { voice.speakAndWait("Here's my plan. " + steps.take(3).joinToString(", then ") + if (steps.size > 3) ", and so on." else ".") }
        return steps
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
                // Resting models last; the one that answered last time first.
                val order = list.sortedWith(compareBy({ d -> d.provider?.let { brain.resting(it) } ?: false }, { d -> d.provider == null || d.provider != brain.lastGood }))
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
        svc.overlay(Overlay("Working on: $goal", null))
        // Plain commands ("scroll down", "tap the first result", "go back") run straight away, with no AI.
        PhoneCommand.parseAll(goal)?.let { cmds ->
            Log.i(TAG, "commands: ${cmds.joinToString { it::class.simpleName.orEmpty() }}")
            val said = runCommands(cmds, svc, done)
            quietOk = lastCommandsOk && cmds.none { it is PhoneCommand.ReadScreen }
            return said
        }
        val (main, privateDriver) = drivers()
        // Google only lets Gemini Nano run while Openfriday itself is on screen, so it can't drive other apps.
        if (main == null) return "I need a model that can use apps: add a free Gemini, NVIDIA or OpenRouter key in Settings → Connections " +
            "(Gemini Nano only works inside Openfriday). Then ask again."
        model[0] = main.label
        var ownScreens = 0
        // "Open Chrome and search…": open the app straight away rather than asking a model to find it.
        Regex("""(?i)^(?:please\s+)?(?:open|launch|start|go to)\s+(.+?)(?:\s+(?:and|then|to)\b.*|,.*)?$""").find(goal.trim())?.groupValues?.get(1)?.let { app ->
            if (openApp(app)) { done += "opened $app"; Log.i(TAG, "opened the app named in the goal") }
        }
        // Plan first: show and say the steps, so the user knows what's about to happen (Stop on the bar cancels).
        val plan = makePlan(goal, main, svc)
        // Pay/send/book taps already done in this task: never repeated, even if a later step times out or loops.
        val committed = mutableSetOf<String>()
        var lastSig = ""
        var stuck = 0
        var lastAction = ""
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
            // Check the last step worked: if the screen didn't change after a tap, type or scroll, say so; stop when stuck.
            val sig = screen.signature()
            if (step > 0 && sig == lastSig && lastAction in setOf("tap", "type", "scroll_down", "scroll_up")) {
                stuck++
                done += "(the screen didn't change after that $lastAction)"
                Log.i(TAG, "step ${step + 1}: screen unchanged after $lastAction ($stuck)")
                if (stuck >= 3) return "I'm stuck: the screen isn't changing. I stopped here so you can take over."
            } else stuck = 0
            lastSig = sig
            val sensitiveApp = isSensitive(screen.pkg) || screen.hasPin
            var driver = if (sensitiveApp) privateDriver else main
            // Chats and mail: the first time in each app, say plainly that its screen goes to a cloud model.
            if (!sensitiveApp && driver != null && !driver.private && isPersonal(screen.pkg) && !cloudOk.getBoolean(screen.pkg, false)) {
                val name = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(screen.pkg, 0)) } }.getOrDefault("this app")
                if (svc.ask("To work in $name I'd send the text on its screen to ${driver.label}, messages included. Allow for $name from now on?", "Allow"))
                    cloudOk.edit().putBoolean(screen.pkg, true).apply()
                else if (privateDriver != null) driver = privateDriver
                else return "Okay, I didn't read $name."
            }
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
                if (plan.isNotEmpty()) appendLine("Plan: " + plan.mapIndexed { i, p -> "${i + 1}. $p" }.joinToString(" "))
                if (done.isNotEmpty()) appendLine("Done so far:\n" + done.takeLast(8).joinToString("\n") { "- $it" })
                appendLine("Screen (app ${screen.pkg}):")
                appendLine(screen.lines.joinToString("\n"))
            }
            svc.overlay(Overlay("Step ${step + 1}: thinking (${driver.label})…", null))
            if (step == 0 && plan.isEmpty()) scope.launch { runCatching { voice.speak("Working on it.") } }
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
            lastAction = a.action
            when (a.action) {
                "done" -> {
                    // Reached the goal: no read-out unless the model has an answer to give (a number or a question).
                    quietOk = say.isBlank() || !Regex("""[0-9?]""").containsMatchIn(say)
                    return say.ifBlank { "Done." }
                }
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
                            // Never a second pay/send: after a timeout or a loop it could go through twice.
                            // Other buttons ("Proceed", then "Pay") are fine: each one waits for an OK of its own.
                            val same = screen.pkg + "|" + norm(label)
                            if (same in committed) {
                                Log.w(TAG, "step ${step + 1}: refused to repeat a pay/send tap")
                                return "I already tapped \"${label.take(40)}\" once, so I won't tap it again. Please check in the app whether it went through."
                            }
                            val ok = svc.ask("Tap \"${label.take(60)}\"? ${say.take(120)}", "Allow")
                            if (!ok) return "Okay, I stopped before \"${label.take(40)}\"."
                            committed += same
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

    /** Searches [q] in a named app with one intent ("open YouTube and search lofi"); no model needed. */
    private fun appSearch(app: String, q: String): Boolean {
        val enc = android.net.Uri.encode(q)
        val intent = when (app) {
            "youtube" -> Intent(Intent.ACTION_SEARCH).setPackage(EXT_YOUTUBE).putExtra("query", q)
            "chrome" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=$enc")).setPackage("com.android.chrome")
            "google" -> Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q)
            "play store" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=$enc"))
            "spotify" -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("spotify:search:$enc"))
            else -> Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=$enc"))
        }
        return launch(intent) || (app == "youtube" && launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/results?search_query=$enc"))))
    }

    /** Runs plain commands one after another; returns what to say. Stops at the first one that can't be done. */
    private suspend fun runCommands(cmds: List<PhoneCommand>, svc: FridayAgentService, done: MutableList<String>): String {
        lastCommandsOk = false
        var say = "Done."
        // Let Friday's own sheet close first, so the command lands on the app behind it, not on Friday.
        if (cmds.first() !is PhoneCommand.OpenApp && cmds.first() !is PhoneCommand.Search) {
            val gone = svc.waitForOwnWindowGone()
            Log.i(TAG, "own window ${if (gone) "gone" else "still showing"} before commands")
        }
        for ((i, c) in cmds.withIndex()) {
            if (i > 0) delay(if (cmds[i - 1] is PhoneCommand.OpenApp || cmds[i - 1] is PhoneCommand.Search) 1500 else 500)
            val r = runOne(c, svc)
            Log.i(TAG, "command ${c::class.simpleName}: ${if (r.ok) "ok" else "failed"}")
            done += r.say
            if (!r.ok) return r.say
            say = r.say
        }
        lastCommandsOk = true
        return say
    }

    private data class Ran(val ok: Boolean, val say: String)

    private suspend fun runOne(c: PhoneCommand, svc: FridayAgentService): Ran = when (c) {
        is PhoneCommand.Pointer -> pointer(c, svc)
        is PhoneCommand.Scroll -> if (c.moveWords && svc.mouse.showing) {
            // "Move left" while the mouse is on screen moves the mouse, not the page.
            withContext(Dispatchers.Main) { svc.mouse.asked = true; svc.mouse.move(c.dir, if (c.times > 1) 3 else 2) }
            Ran(true, "Moved.")
        } else {
            val before = svc.snapshot()?.signature()
            val scrollsBefore = svc.scrolls
            repeat(c.times) { i ->
                if (i > 0) delay(350)
                when (c.dir) {
                    PhoneCommand.Dir.DOWN, PhoneCommand.Dir.UP -> svc.scroll(c.dir == PhoneCommand.Dir.DOWN)
                    else -> svc.swipe(c.dir == PhoneCommand.Dir.LEFT)
                }
            }
            delay(450)
            val moved = svc.scrolls > scrollsBefore || before == null || svc.snapshot()?.signature() != before
            if (!moved) Ran(false, "Nothing moved. This screen may already be at the ${if (c.dir == PhoneCommand.Dir.UP) "top" else "end"}, or it doesn't scroll that way.")
            else Ran(true, if (c.dir == PhoneCommand.Dir.DOWN || c.dir == PhoneCommand.Dir.UP) "Scrolled ${c.dir.name.lowercase()}." else "Swiped ${c.dir.name.lowercase()}.")
        }
        PhoneCommand.Back -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK), "Back.")
        PhoneCommand.Home -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME), "Home.")
        PhoneCommand.Recents -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS), "Recent apps.")
        PhoneCommand.Notifications -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), "Notifications.")
        PhoneCommand.QuickSettings -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), "Quick settings.")
        PhoneCommand.Screenshot -> Ran(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT), "Screenshot taken.")
        PhoneCommand.Enter -> {
            val f = svc.focusedInput()
            if (f != null && sendsOnEnter(f) && !svc.ask("Press Enter here? It may send your message.", "Allow")) Ran(false, "Okay, I didn't press it.")
            else Ran(f?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true, if (f != null) "Done." else "There's no text box selected.")
        }
        PhoneCommand.ReadScreen -> {
            val screen = svc.snapshot()
            if (screen == null || screen.hasPin) Ran(false, "I can't read this screen.")
            else Ran(true, screen.labels.filter { it.length > 2 && !it.startsWith("icon:") }.distinct().take(12).joinToString(". ").ifBlank { "There's nothing to read here." }.take(500))
        }
        is PhoneCommand.OpenApp -> if (openApp(c.name)) Ran(true, "Opened ${c.name}.") else Ran(false, "I couldn't find an app called ${c.name}.")
        is PhoneCommand.Search -> c.app?.let { app ->
            if (appSearch(app, c.query)) Ran(true, "Here's ${c.query} on ${app.replaceFirstChar { ch -> ch.uppercase() }}.") else Ran(false, "I couldn't open $app.")
        } ?: searchHere(c.query, svc)
        is PhoneCommand.Type -> {
            val box = svc.focusedInput() ?: svc.snapshot()?.nodes?.firstOrNull { it.isEditable && !it.isPassword }
            when {
                box == null -> Ran(false, "I can't see a text box here.")
                box.isPassword -> Ran(false, "I don't type passwords. Please type it yourself.")
                else -> Ran(setText(box, c.text), "Typed it.")
            }
        }
        is PhoneCommand.Tap -> tapCommand(c, svc)
        is PhoneCommand.LongPress -> holdCommand(c, svc)
        is PhoneCommand.Drag -> dragCommand(c, svc)
        is PhoneCommand.Edit -> editCommand(c, svc)
    }

    /** The virtual mouse: show, hide, move, click where it points. */
    private suspend fun pointer(c: PhoneCommand.Pointer, svc: FridayAgentService): Ran {
        val m = svc.mouse
        return withContext(Dispatchers.Main) {
            when (c.action) {
                PhoneCommand.Pointer.Act.SHOW -> { m.show("Hi! Move me by voice."); m.asked = m.showing; Ran(m.showing, if (m.showing) "Mouse on. Say \"mouse left\", \"down a little\", \"click\", or \"mouse off\"." else "I couldn't show the mouse.") }
                PhoneCommand.Pointer.Act.HIDE -> { m.hide(); Ran(true, "Mouse off.") }
                PhoneCommand.Pointer.Act.MOVE -> { m.asked = true; m.move(c.dir ?: PhoneCommand.Dir.DOWN, c.amount); Ran(true, "Moved.") }
                PhoneCommand.Pointer.Act.CENTER -> { m.asked = true; m.center(); Ran(true, "It's in the middle.") }
                PhoneCommand.Pointer.Act.CLICK, PhoneCommand.Pointer.Act.DOUBLE, PhoneCommand.Pointer.Act.LONG -> {
                    if (!m.showing) { m.show("Move me, then say click."); m.asked = true; return@withContext Ran(false, "The mouse is on screen now. Move it where you want, then say click.") }
                    // Never click a pay or send button by pointer either without the person's OK.
                    val under = svc.labelAt(m.x, m.y)
                    if (under != null && needsOk(under) && !svc.ask("Click \"${under.take(60)}\"?", "Allow")) return@withContext Ran(false, "Okay, I didn't click it.")
                    when (c.action) {
                        PhoneCommand.Pointer.Act.DOUBLE -> m.doubleClick()
                        PhoneCommand.Pointer.Act.LONG -> m.longPress()
                        else -> m.click()
                    }
                    Ran(true, when (c.action) { PhoneCommand.Pointer.Act.DOUBLE -> "Double-clicked."; PhoneCommand.Pointer.Act.LONG -> "Held it."; else -> "Clicked." })
                }
            }
        }
    }

    /** A text box in a chat, mail or social app that isn't clearly a search box. */
    private fun sendsOnEnter(n: AccessibilityNodeInfo): Boolean = isPersonal(n.packageName?.toString().orEmpty()) &&
        !Regex("(?i)search|find").containsMatchIn(listOfNotNull(n.hintText, n.viewIdResourceName, n.contentDescription).joinToString(" "))

    /** Apps the person allowed a cloud model to read ("Allow for WhatsApp from now on"). */
    private val cloudOk get() = context.getSharedPreferences("phone_control_cloud", Context.MODE_PRIVATE)

    private fun setText(n: AccessibilityNodeInfo, text: String): Boolean {
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Finds the search box of the app on screen (tapping its search button if needed), types [q] and submits. */
    private suspend fun searchHere(q: String, svc: FridayAgentService): Ran {
        var screen = svc.snapshot() ?: return Ran(false, "I can't read the screen.")
        var box = screen.nodes.firstOrNull { it.isEditable && !it.isPassword }
        if (box == null) {
            val i = screen.labels.indexOfFirst { Regex("(?i)\\bsearch\\b").containsMatchIn(it) }
            if (i < 0) return Ran(false, "I can't find a search box here.")
            svc.tap(screen.nodes[i]); delay(800)
            screen = svc.snapshot() ?: return Ran(false, "I can't read the screen.")
            box = svc.focusedInput() ?: screen.nodes.firstOrNull { it.isEditable && !it.isPassword } ?: return Ran(false, "I can't find a search box here.")
        }
        if (!setText(box, q)) return Ran(false, "I couldn't type in the search box.")
        delay(200)
        // In a chat app the only text box may be the message box: Enter there could send the words to someone.
        if (sendsOnEnter(box)) return Ran(true, "I typed $q but didn't press Enter, because this looks like a message box.")
        box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return Ran(true, "Searching for $q.")
    }

    /** Taps by name ("subscribe") or by position in the list on screen ("the second result"). */
    private suspend fun tapCommand(c: PhoneCommand.Tap, svc: FridayAgentService): Ran {
        val screen = svc.snapshot() ?: return Ran(false, "I can't read the screen.")
        if (screen.hasPin) return Ran(false, "Enter your PIN yourself; I don't tap on PIN screens.")
        val pick = find(c.target, c.nth, screen, svc)
        pick ?: return Ran(false, if (c.nth != null) "I can't see a list to pick from here." else "I can't see \"${c.target}\" on the screen.")
        val (node, label) = pick
        if (needsOk(label) && !svc.ask("Tap \"${label.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't tap it.")
        if (svc.mouse.showing) {
            // With the mouse on screen, show where Friday taps: an outline, then the pointer glides there and clicks.
            val r = Rect().also { node.getBoundsInScreen(it) }
            withContext(Dispatchers.Main) { svc.mouse.highlight(r); delay(260); svc.mouse.glideTo(r.exactCenterX(), r.exactCenterY()); svc.mouse.click() }
            return Ran(true, "Tapped ${label.substringBefore(" / ").take(40)}.")
        }
        svc.tap(node)
        return Ran(true, "Tapped ${label.substringBefore(" / ").take(40)}.")
    }

    private suspend fun holdCommand(c: PhoneCommand.LongPress, svc: FridayAgentService): Ran {
        val screen = svc.snapshot() ?: return Ran(false, "I can't read the screen.")
        if (screen.hasPin) return Ran(false, "I don't touch PIN screens.")
        val (node, label) = find(c.target, c.nth, screen, svc)
            ?: return Ran(false, if (c.nth != null) "I can't see a list to pick from here." else "I can't see \"${c.target}\" on the screen.")
        if (needsOk(label) && !svc.ask("Hold \"${label.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't touch it.")
        svc.hold(node)
        return Ran(true, "Held ${label.substringBefore(" / ").take(40)}.")
    }

    private suspend fun dragCommand(c: PhoneCommand.Drag, svc: FridayAgentService): Ran {
        val screen = svc.snapshot() ?: return Ran(false, "I can't read the screen.")
        if (screen.hasPin) return Ran(false, "I don't touch PIN screens.")
        val (a, la) = find(c.from, null, screen, svc) ?: return Ran(false, "I can't see \"${c.from}\" on the screen.")
        val (b, lb) = find(c.to, null, screen, svc) ?: return Ran(false, "I can't see \"${c.to}\" on the screen.")
        if (a == b) return Ran(false, "Those look like the same thing on screen.")
        // Dropping on "delete", "trash" or "send" waits for the person, like a tap would.
        if ((needsOk(lb) || Regex("(?i)\\b(?:trash|bin|uninstall)\\b").containsMatchIn(lb)) && !svc.ask("Drag onto \"${lb.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't drag it.")
        svc.drag(a, b)
        return Ran(true, "Dragged ${la.substringBefore(" / ").take(30)} to ${lb.substringBefore(" / ").take(30)}.")
    }

    /** Copy, cut, paste, select all and clear in the text box on screen. Never in password boxes. */
    private suspend fun editCommand(c: PhoneCommand.Edit, svc: FridayAgentService): Ran {
        val box = svc.focusedInput() ?: svc.snapshot()?.nodes?.firstOrNull { it.isEditable }
            ?: return Ran(false, "I can't see a text box here.")
        if (box.isPassword) return Ran(false, "I don't touch password boxes.")
        return withContext(Dispatchers.Main) {
            box.refresh()
            val len = if (box.isShowingHintText) 0 else box.text?.length ?: 0
            fun selectAll() = box.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            })
            val nothingSelected = box.textSelectionStart < 0 || box.textSelectionStart == box.textSelectionEnd
            when (c.op) {
                PhoneCommand.Edit.Op.SELECT_ALL -> Ran(len > 0 && selectAll(), if (len > 0) "Selected all." else "The box is empty.")
                PhoneCommand.Edit.Op.COPY, PhoneCommand.Edit.Op.CUT -> {
                    if (len == 0) return@withContext Ran(false, "The box is empty.")
                    // Nothing selected: copy (or cut) the whole box.
                    if (c.all || nothingSelected) selectAll()
                    val cut = c.op == PhoneCommand.Edit.Op.CUT
                    val ok = box.performAction(if (cut) AccessibilityNodeInfo.ACTION_CUT else AccessibilityNodeInfo.ACTION_COPY)
                    Ran(ok, if (!ok) "That box doesn't let me ${if (cut) "cut" else "copy"}." else if (cut) "Cut." else "Copied.")
                }
                PhoneCommand.Edit.Op.PASTE -> {
                    box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val ok = box.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    Ran(ok, if (ok) "Pasted." else "There's nothing to paste, or this box doesn't allow it.")
                }
                PhoneCommand.Edit.Op.CLEAR -> Ran(setText(box, ""), "Cleared.")
            }
        }
    }

    /** The element named [target], or with [nth] the nth row of the list on screen; with its label. */
    private suspend fun find(target: String?, nth: Int?, screen: FridayAgentService.Screen, svc: FridayAgentService): Pair<AccessibilityNodeInfo, String>? =
        if (nth != null) {
            val items = svc.listItems(screen)
            val idx = if (nth < 0) items.lastIndex else nth - 1
            items.getOrNull(idx)?.let { n -> n to (screen.labels.getOrNull(screen.nodes.indexOf(n)) ?: "item $nth") }
        } else {
            val want = norm(target.orEmpty())
            screen.nodes.indices.map { i -> i to norm(screen.labels[i]) }
                .map { (i, l) -> i to when { l == want -> 4; l.startsWith(want) -> 3; Regex("\\b${Regex.escape(want)}\\b").containsMatchIn(l) -> 2; l.contains(want) -> 1; else -> 0 } }
                .filter { it.second > 0 }
                .maxWithOrNull(compareBy<Pair<Int, Int>>({ it.second }, { if (screen.nodes[it.first].isClickable) 1 else 0 }, { -it.first }))
                ?.let { (i, _) -> screen.nodes[i] to screen.labels[i] }
        }

    private fun norm(s: String) = s.lowercase().replace(Regex("^icon: "), "").replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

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
        /** One phone-control session, as in Joyride. */
        const val SESSION_MS = 10 * 60_000L
        private const val MAX_STEPS = 25
        /** A whole step's model call, across every fallback. */
        private const val CALL_MS = 75_000L
        /** One model's turn in the fallback chain. */
        private const val PER_MODEL_MS = 15_000L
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

        /** Chat, mail and social apps: other people's words are on screen, and Enter may send. */
        fun isPersonal(pkg: String) = Regex("(?i)whatsapp|telegram|messag|\\bmms\\b|android\\.gm\\b|outlook|mail|signal|securesms|instagram|facebook|orca|slack|teams|discord|snapchat|linkedin|twitter|dialer|contacts|calendar")
            .containsMatchIn(pkg)

        private val PLAN_SYSTEM = """
            You plan how to do a task on an Android phone by tapping and typing in apps. Reply with ONLY JSON:
            {"steps": ["<short step>", ...]} with 2 to 6 steps, each under 8 words, like "Open Uber", "Set destination to Home", "Pick the cheapest ride".
            Steps that pay, send or book are confirmed by the user, so just name them.
        """.trimIndent()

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

    /** True once the user ran `adb shell pm grant app.openfriday android.permission.WRITE_SECURE_SETTINGS`: then one tap turns it on. */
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
        runCatching { context.startActivity(setupIntent()) }.onFailure { openSettings() }
        return false
    }

    /** Openfriday's own Accessibility page, or App info first while restricted settings still block it. */
    fun setupIntent(): Intent = (if (restricted()) Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
        else Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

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

    /** An update switches the service off, so switch it back on if the user wanted it. */
    fun restoreAfterUpdate() {
        if (prefs.getBoolean("wanted", false) && canSwitchItself() && !listed()) {
            android.util.Log.i("PhoneAgent", "switching phone control back on after an update")
            switchOn()
        }
    }
}
