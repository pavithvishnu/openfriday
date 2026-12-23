package app.openfriday.assistant

/** One action a model proposed for the phone. Nothing in it is trusted until [PhonePolicy.check] has seen it. */
data class PhoneStep(val type: String, val id: Int? = null, val text: String? = null, val app: String? = null, val say: String? = null)

/** An element as it is on screen now, not as the model described it. */
data class PhoneElement(val label: String, val clickable: Boolean, val enabled: Boolean, val editable: Boolean, val password: Boolean, val button: Boolean)

/** The screen the step would act on. */
data class PhoneScreen(val pkg: String, val elements: List<PhoneElement>, val hasPin: Boolean = false)

/** A plan step after validation: only known types survive. */
data class PlannedStep(val type: String, val app: String?, val value: String?) {
    val text: String get() = when (type) {
        "open_app" -> "Open ${app ?: "the app"}"
        "search" -> "Search ${value.orEmpty()}".trim() + (app?.let { " in $it" } ?: "")
        "tap" -> "Tap ${value ?: "the next button"}"
        "type" -> "Type ${value ?: "the text"}"
        "choose" -> "Choose ${value ?: "an option"}"
        "scroll" -> "Look through the list"
        "confirm" -> "Ask you before: ${value ?: "the last step"}"
        else -> value ?: type
    }
}

/**
 * The deterministic layer between a model and the phone. The model only proposes; this decides, from fixed lists
 * and the real screen, whether a step runs, waits for the person, or is refused. Anything not listed is not allowed.
 */
object PhonePolicy {
    sealed interface Verdict {
        data object Allow : Verdict
        /** [remember] = a yes can stand for this button in this app from now on. Never set for anything that commits. */
        data class NeedsOk(val reason: String, val remember: Boolean = false, val commits: Boolean = false) : Verdict
        data class Refuse(val reason: String) : Verdict
    }

    val actions = setOf("tap", "type", "scroll_down", "scroll_up", "back", "home", "open_app", "wait", "ask", "done")
    val planTypes = setOf("open_app", "search", "tap", "type", "choose", "scroll", "wait", "confirm")
    private const val MAX_TYPED = 500

    /** Screens that hand out power over the phone itself: installing, permissions, accessibility, passwords, device admin. */
    private val offLimits = Regex("""(?i)packageinstaller|permissioncontroller|\bcredentialmanager|passwordmanager|\.onepassword|bitwarden|lastpass|dashlane|keepass|authenticator|com\.android\.certinstaller|managedprovisioning|biometrics""")
    private val offLimitsWords = Regex("""(?i)\b(?:accessibility|device admin|install unknown apps|developer options|factory reset|usb debugging|screen lock|restricted settings)\b""")
    private val settingsPkg = Regex("""(?i)^com\.(?:android|samsung\.android|samsung)\.(?:settings|accessibility).*""")

    private val risky = Regex(
        """(?i)\b(?:install|uninstall|allow|grant|permit|enable|disable|turn off|reset|erase|clear (?:data|all|history)|format|log ?out|sign ?out|deactivate|sell|invest|redeem|recharge|top ?up|renew|upgrade|reserve|block|report|unfriend|unfollow|leave group|cancel (?:order|booking|subscription|ride|trip)|start trial|free trial|add money|place|apply|join|sign up|register|continue to pay|swipe to|slide to|hold to|repay|autopay|mandate|approve|authori[sz]e|forward|reply all|answer|end call|video call|voice call)\b""",
    )
    private val safe = Regex(
        """(?i)^(?:icon: )?(?:search.*|back|navigate up|close|dismiss|cancel|not now|skip.*|later|maybe later|no thanks|next|previous|home|menu|more|more options|filter.*|sort.*|settings|view.*|see (?:all|more).*|show.*|open|play.*|pause|mute|unmute|library|explore|discover|history|orders|my .*|profile|account|help|info|details|expand|collapse|refresh|clear (?:search|text|query)|map|directions|start|done|ok|got it|music|videos?|photos?|chats?|calls?|updates|inbox|today|where to\??|destination.*|from|to|date|time|return|one way|economy|all|tab.*|voice search|edit text|suggest.*|recent.*)$""",
    )
    private val secretField = Regex("""(?i)\b(?:pin|mpin|password|passcode|otp|cvv|one.?time|security code|verification code)\b""")
    private val cardNumber = Regex("""(?<!\d)(?:\d[ -]?){15,16}(?!\d)""")

    fun isOffLimits(pkg: String) = offLimits.containsMatchIn(pkg)

    /** Whether tapping [label] could commit, spend, send, share or give something away. */
    fun commits(label: String) = PhoneSafety.needsOk(label) || risky.containsMatchIn(label)

    /** The key a remembered yes is stored under. */
    fun key(pkg: String, label: String) = pkg + "|" + label.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * [apps] = apps the person or the approved plan named. [remembered] = buttons the person said yes to before.
     */
    fun check(step: PhoneStep, screen: PhoneScreen, goal: String, apps: Set<String>, remembered: Set<String>): Verdict {
        if (step.type !in actions) return Verdict.Refuse("\"${step.type.take(20)}\" isn't something I'm allowed to do")
        // Leaving is always possible, even from a screen that is off limits.
        if (step.type in setOf("back", "home", "wait", "ask", "done")) return Verdict.Allow
        if (step.type == "open_app") {
            val name = (step.app ?: step.text).orEmpty().trim()
            if (name.isEmpty()) return Verdict.Refuse("no app was named")
            return if (named(name, goal) || apps.any { same(it, name) }) Verdict.Allow
            else Verdict.NeedsOk("Open $name? It wasn't part of what you asked.")
        }
        if (isOffLimits(screen.pkg)) return Verdict.Refuse("this screen controls the phone's own permissions or passwords")
        if (settingsPkg.matches(screen.pkg) && screen.elements.any { offLimitsWords.containsMatchIn(it.label) } && step.type == "tap" &&
            step.id?.let { screen.elements.getOrNull(it) }?.let { offLimitsWords.containsMatchIn(it.label) || risky.containsMatchIn(it.label) } == true)
            return Verdict.Refuse("this setting protects the phone, so it's yours to change")
        if (step.type == "scroll_down" || step.type == "scroll_up") return Verdict.Allow

        val el = step.id?.let { screen.elements.getOrNull(it) } ?: return Verdict.Refuse("element ${step.id} isn't on screen")
        if (!el.enabled) return Verdict.Refuse("\"${el.label.take(40)}\" is greyed out")
        if (step.type == "type") {
            val text = step.text.orEmpty()
            return when {
                el.password || secretField.containsMatchIn(el.label) || screen.hasPin -> Verdict.Refuse("passwords, PINs and codes are yours to type")
                !el.editable -> Verdict.Refuse("\"${el.label.take(40)}\" isn't a text box")
                text.isBlank() -> Verdict.Refuse("there was nothing to type")
                text.length > MAX_TYPED -> Verdict.Refuse("the text was too long")
                cardNumber.containsMatchIn(text) -> Verdict.Refuse("card numbers are yours to type")
                else -> Verdict.Allow
            }
        }
        // Tap. The model's own words can only make this stricter: they never excuse a label.
        val label = el.label
        if (commits(label)) return Verdict.NeedsOk("Tap \"${label.take(60)}\"?", commits = true)
        if (step.say != null && PhoneSafety.needsOk(step.say) && (el.button || label.length < 25)) return Verdict.NeedsOk("Tap \"${label.take(60)}\"? ${step.say.take(120)}", commits = true)
        if (safe.matches(label.trim())) return Verdict.Allow
        val guarded = PhoneSafety.isSensitive(screen.pkg)
        // Only a class name ("ImageView") or nothing: nobody can tell what it does.
        if (label.isBlank() || Regex("""^[A-Z][a-zA-Z]*(?:View|Button|Layout|Group|Box|Switch)$|^View$|^Button$""").matches(label))
            return Verdict.NeedsOk("Tap a button that has no name? Check it on screen first.")
        if (guarded) return Verdict.NeedsOk("Tap \"${label.take(60)}\" in this money or health app?")
        if (key(screen.pkg, label) in remembered) return Verdict.Allow
        // Rows and results are content the person asked to go through; only short button labels act on something.
        val words = label.split(Regex("\\s+")).size
        if (!el.button || words > 4) return Verdict.Allow
        if (named(label, goal)) return Verdict.Allow
        return Verdict.NeedsOk("Tap \"${label.take(60)}\"? I haven't used that button here before.", remember = true)
    }

    /**
     * The screen may have moved while the model was thinking or the person was reading the question. True only when
     * the same element is still there and still usable.
     */
    fun stillThere(before: PhoneElement, beforePkg: String, now: PhoneElement?, nowPkg: String): Boolean =
        now != null && now.label == before.label && now.enabled && beforePkg == nowPkg && now.editable == before.editable

    /** Keeps the plan steps with a known type; [dropped] says what was thrown out. */
    data class Plan(val steps: List<PlannedStep>, val dropped: List<String>, val confirm: Boolean) {
        val apps: Set<String> get() = steps.mapNotNull { it.app }.toSet()
    }

    fun plan(raw: List<PlannedStep>, confirm: Boolean): Plan {
        val (ok, bad) = raw.partition { it.type in planTypes && (it.type != "open_app" || !it.app.isNullOrBlank()) }
        // The model saying "no confirmation needed" changes nothing: a step that commits still asks.
        return Plan(ok.take(8), bad.map { it.type }, confirm || ok.any { it.type == "confirm" || commits(it.value.orEmpty()) })
    }

    private fun same(a: String, b: String) = a.lowercase().trim().let { x -> val y = b.lowercase().trim(); x == y || x.isNotEmpty() && (y.contains(x) || x.contains(y) && y.length > 2) }
    private fun named(name: String, goal: String) = Regex("""(?i)(?<![\p{L}\p{N}])${Regex.escape(name.trim())}(?![\p{L}\p{N}])""").containsMatchIn(goal)
}
