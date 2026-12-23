package app.openfriday.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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

/**
 * Friday drives apps on screen, step by step, to reach a spoken goal ("book an Uber home"), the way a person
 * would: it reads what's on screen through Accessibility, asks the chosen model for the next tap, and does it.
 *
 * The model only proposes. Every action it asks for is checked by [PhonePolicy] against a fixed list, the real
 * screen and the request before anything happens, and again just before the tap in case the screen moved.
 *
 * Rules that the model can't override:
 * - Only listed actions exist, in apps the request or the shown plan named; any other app needs an OK.
 * - Permission, installer and password screens are off limits; buttons it hasn't used before ask once per app.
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
    private suspend fun makePlan(goal: String, driver: Driver, svc: FridayAgentService): PhonePolicy.Plan {
        val none = PhonePolicy.Plan(emptyList(), emptyList(), false)
        svc.overlay(Overlay("Planning: $goal", null))
        val raw = timed(driver, "Goal: $goal", PLAN_SYSTEM) ?: return none
        val plan = runCatching {
            val o = json.parseToJsonElement(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).jsonObject
            val steps = o["actions"]!!.jsonArray.mapNotNull { e ->
                val a = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                fun s(k: String) = a[k]?.jsonPrimitive?.contentOrNull?.trim()?.take(60)?.takeIf { it.isNotEmpty() && it != "null" }
                PlannedStep(s("type")?.lowercase() ?: return@mapNotNull null, s("app"), s("value"))
            }
            PhonePolicy.plan(steps, o["requires_confirmation"]?.jsonPrimitive?.contentOrNull == "true")
        }.getOrDefault(none)
        if (plan.dropped.isNotEmpty()) Log.w(TAG, "plan: dropped ${plan.dropped.size} steps of a kind that isn't allowed")
        val steps = plan.steps.map { it.text }
        if (steps.isEmpty()) return none
        Log.i(TAG, "plan: ${steps.size} steps, confirmation ${plan.confirm}")
        svc.overlay(Overlay("Plan:\n" + steps.mapIndexed { i, p -> "${i + 1}. ${p.take(50)}" }.joinToString("\n"), null))
        runCatching { voice.speakAndWait("Here's my plan. " + steps.take(3).joinToString(", then ") + (if (steps.size > 3) ", and so on." else ".") + if (plan.confirm) " I'll check with you before the last step." else "") }
        return plan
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
        val planned = makePlan(goal, main, svc)
        val plan = planned.steps.map { it.text }
        // Apps this task may open without asking: the ones in the plan just shown, and any the person okays on the way.
        val apps = planned.apps.toMutableSet()
        var refused = 0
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
            val sensitiveApp = PhoneSafety.isSensitive(screen.pkg) || screen.hasPin
            var driver = if (sensitiveApp) privateDriver else main
            // Chats and mail: the first time in each app, say plainly that its screen goes to a cloud model.
            if (!sensitiveApp && driver != null && !driver.private && PhoneSafety.isPersonal(screen.pkg) && !cloudOk.getBoolean(screen.pkg, false)) {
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
            // The gate: nothing below runs unless the fixed rules allow it on this very screen.
            val seen = PhoneScreen(screen.pkg, screen.nodes.mapIndexed { i, n -> element(n, screen.labels.getOrNull(i).orEmpty()) }, screen.hasPin)
            val same = screen.pkg + "|" + norm(a.id?.let { screen.labels.getOrNull(it) }.orEmpty())
            when (val v = PhonePolicy.check(PhoneStep(a.action, a.id, a.text, a.app, a.say), seen, goal, apps, okayed())) {
                is PhonePolicy.Verdict.Refuse -> {
                    Log.w(TAG, "step ${step + 1}: refused ${a.action.take(20)}")
                    done += "(refused: ${v.reason})"
                    lastAction = ""
                    if (++refused >= 4) return "I stopped, because the only way forward needed something I'm not allowed to do: ${v.reason}."
                    return@repeat
                }
                is PhonePolicy.Verdict.NeedsOk -> {
                    // Never a second pay/send: after a timeout or a loop it could go through twice.
                    // Other buttons ("Proceed", then "Pay") are fine: each one waits for an OK of its own.
                    if (v.commits && same in committed) {
                        Log.w(TAG, "step ${step + 1}: refused to repeat a pay/send tap")
                        return "I already tapped \"${screen.labels.getOrNull(a.id ?: -1).orEmpty().take(40)}\" once, so I won't tap it again. Please check in the app whether it went through."
                    }
                    if (!svc.ask(v.reason, "Allow")) return "Okay, I stopped before that."
                    if (v.commits) committed += same
                    if (v.remember) a.id?.let { remember(PhonePolicy.key(screen.pkg, screen.labels.getOrNull(it).orEmpty())) }
                    if (a.action == "open_app") (a.app ?: a.text)?.let { apps += it }
                }
                PhonePolicy.Verdict.Allow -> {}
            }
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
                    // The model took a while, and so may the person: the same button must still be there.
                    if (!stillThere(el, seen.elements[a.id], screen.pkg, svc)) {
                        Log.i(TAG, "step ${step + 1}: the screen changed before the ${a.action}")
                        done += "(the screen changed before that ${a.action}, so it wasn't done)"
                        committed -= same
                        lastAction = ""
                        return@repeat
                    }
                    if (a.action == "type") {
                        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.text.orEmpty()) }
                        el.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        el.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        done += "typed \"${a.text}\" into $label"
                    } else {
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

    /** An element as [PhonePolicy] sees it: read from Android, never from the model's words. */
    private fun element(n: AccessibilityNodeInfo, label: String): PhoneElement {
        // A tap on plain text lands on the button around it, so that button's own name counts too.
        var c: AccessibilityNodeInfo = n
        var up = 0
        while (!c.isClickable && up++ < 6) c = c.parent ?: break
        if (!c.isClickable) c = n
        val cls = c.className?.toString().orEmpty()
        val named = cls.endsWith("Button") || cls.endsWith("Switch") || cls.endsWith("CheckBox")
        val outer = if (c === n) "" else listOfNotNull(c.text, c.contentDescription).joinToString(" ").trim()
        // A row that holds other text is content; a clickable with only its own short label acts like a button.
        return PhoneElement(if (outer.isNotEmpty() && PhonePolicy.commits(outer)) "$label $outer".trim() else label,
            n.isClickable, n.isEnabled && c.isEnabled, n.isEditable, n.isPassword, named || (c.isClickable && c.childCount <= 1))
    }

    /** True when [el] is still on screen, unchanged, in the same app. */
    private suspend fun stillThere(el: AccessibilityNodeInfo, before: PhoneElement, pkg: String, svc: FridayAgentService): Boolean {
        val now = svc.snapshot() ?: return false
        if (!el.refresh() || !el.isVisibleToUser) return false
        val i = now.nodes.indexOf(el)
        return PhonePolicy.stillThere(before, pkg, now.nodes.getOrNull(i)?.let { element(it, now.labels[i]) }, now.pkg)
    }

    /** Buttons the person said yes to before, by app. Never holds one that pays, sends or grants anything. */
    private fun okayed(): Set<String> = cloudOk.getStringSet(OKAYED, emptySet()).orEmpty()
    private fun remember(key: String) = cloudOk.edit().putStringSet(OKAYED, (okayed() + key).toList().takeLast(500).toSet()).apply()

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
                    if (under != null && PhoneSafety.needsOk(under) && !svc.ask("Click \"${under.take(60)}\"?", "Allow")) return@withContext Ran(false, "Okay, I didn't click it.")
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
    private fun sendsOnEnter(n: AccessibilityNodeInfo): Boolean = PhoneSafety.isPersonal(n.packageName?.toString().orEmpty()) &&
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
        if (PhoneSafety.needsOk(label) && !svc.ask("Tap \"${label.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't tap it.")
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
        if (PhoneSafety.needsOk(label) && !svc.ask("Hold \"${label.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't touch it.")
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
        if ((PhoneSafety.needsOk(lb) || Regex("(?i)\\b(?:trash|bin|uninstall)\\b").containsMatchIn(lb)) && !svc.ask("Drag onto \"${lb.take(60)}\"?", "Allow")) return Ran(false, "Okay, I didn't drag it.")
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
        private const val OKAYED = "okayed_buttons"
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

        private val PLAN_SYSTEM = """
            You plan how to do a task on an Android phone by tapping and typing in apps. Reply with ONLY JSON:
            {"goal": "<the task in a few words>", "actions": [{"type": "<type>", "app": "<app name or null>", "value": "<text, button or choice, or null>"}], "requires_confirmation": true or false}
            Use 2 to 6 actions. The only types are: open_app, search, tap, type, choose, scroll, wait, confirm. Always name the app in open_app.
            Example: {"goal": "Book a cab home", "actions": [{"type": "open_app", "app": "Uber", "value": null}, {"type": "type", "app": null, "value": "Home as the destination"}, {"type": "choose", "app": null, "value": "the cheapest ride"}, {"type": "confirm", "app": null, "value": "Request ride"}], "requires_confirmation": true}
            Set requires_confirmation to true when anything pays, sends, books, deletes or shares.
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
