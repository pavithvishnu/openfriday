package app.openfriday.assistant

/**
 * Phone control commands that run instantly on the phone, with no AI: scrolling, going back or home, tapping
 * something by its name or position, typing, searching, opening an app. Anything this can't read is a goal for
 * the AI planner ("book an Uber home").
 */
sealed interface PhoneCommand {
    enum class Dir { UP, DOWN, LEFT, RIGHT }
    data class Scroll(val dir: Dir, val times: Int = 1) : PhoneCommand {
        /** Said as "move/go left" rather than "scroll": moves the virtual mouse instead when it is on screen. */
        var moveWords: Boolean = false
    }
    /** The virtual mouse: a pointer on screen that Friday moves by voice and that taps where it points. */
    data class Pointer(val action: Act, val dir: Dir? = null, val amount: Int = 2) : PhoneCommand {
        enum class Act { SHOW, HIDE, MOVE, CENTER, CLICK, DOUBLE, LONG }
    }
    data object Back : PhoneCommand
    data object Home : PhoneCommand
    data object Recents : PhoneCommand
    data object Notifications : PhoneCommand
    data object QuickSettings : PhoneCommand
    data object Screenshot : PhoneCommand
    data object ReadScreen : PhoneCommand
    data object Enter : PhoneCommand
    data class OpenApp(val name: String) : PhoneCommand
    /** [app] null: search inside the app on screen. */
    data class Search(val query: String, val app: String?) : PhoneCommand
    /** Taps the element named [target]; or, with [nth] (1-based, -1 last), the nth item of the list on screen. */
    data class Tap(val target: String?, val nth: Int? = null) : PhoneCommand
    data class Type(val text: String) : PhoneCommand
    /** Holds a finger on the element named [target], or on the nth item of the list (1-based, -1 last). */
    data class LongPress(val target: String?, val nth: Int? = null) : PhoneCommand
    /** Drags from the element named [from] to the element named [to]. */
    data class Drag(val from: String, val to: String) : PhoneCommand
    /** Text editing in the box on screen; [all] selects everything first ("copy all"). */
    data class Edit(val op: Op, val all: Boolean = false) : PhoneCommand {
        enum class Op { SELECT_ALL, COPY, CUT, PASTE, CLEAR }
    }

    companion object {
        private val ordinals = mapOf(
            "first" to 1, "1st" to 1, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3, "fourth" to 4, "4th" to 4,
            "fifth" to 5, "5th" to 5, "sixth" to 6, "6th" to 6, "last" to -1, "top" to 1,
        )
        private val counts = mapOf("once" to 1, "twice" to 2, "two times" to 2, "three times" to 3, "a bit" to 1, "a lot" to 3)
        private const val ITEM = """(?:result|video|item|link|option|song|one|entry|post|story|card|row|match|product|thing|message|chat|email|mail|photo|picture|image|file|contact|notification)s?"""
        private const val SEARCH_APPS = "youtube|chrome|google|play store|maps|google maps|spotify"

        /** Commands that act on the app on screen (safe to send to phone control even when its mode is off). */
        fun onScreen(c: PhoneCommand) = c is Scroll || c is Back || c is Tap || c is Type || c is Enter || c is ReadScreen ||
            c is Recents || c is Notifications || c is QuickSettings || c is Screenshot || c is Home || c is Pointer ||
            c is LongPress || c is Drag || c is Edit

        private const val MOUSE = """(?:virtual\s+)?(?:mouse|cursor|pointer)"""

        /** "a little" 1, normal 2, "a lot" 3. */
        private fun amount(r: String): Int? = when (r.trim()) {
            "" -> 2
            "a little", "a bit", "slightly", "little", "bit", "a tiny bit", "a little bit" -> 1
            "a lot", "more", "far", "a lot more", "much more" -> 3
            else -> null
        }

        /** Every part of [text] as commands ("open chrome then search lofi"), or null if any part is a real goal. */
        fun parseAll(text: String): List<PhoneCommand>? {
            val t = clean(text)
            parse(t)?.let { return listOf(it) }
            val parts = t.split(Regex("""\s*(?:,\s*)?\b(?:and then|then|after that|and)\b\s*""")).filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val out = parts.map { parse(it) ?: return null }
            return out
        }

        private fun clean(text: String) = text.lowercase().trim().trimEnd('.', '!', '?')
            .replace(Regex("""^(?:hey |ok |okay )?(?:friday|jarvis)[, ]+"""), "")
            .replace(Regex("""^(?:please |can you |could you |now |just |ok |okay )+"""), "")
            .replace(Regex("""\s+please$"""), "").trim()

        fun parse(input: String): PhoneCommand? {
            val t = clean(input)
            if (t.isBlank()) return null
            // The virtual mouse.
            if (Regex("""^(?:show|turn on|switch on|start|enable|open|bring up|give me)\s+(?:the\s+|a\s+)?$MOUSE$|^$MOUSE\s+(?:on|mode)$""").matches(t)) return Pointer(Pointer.Act.SHOW)
            // "Mouse of" (a common slip), "no mouse", "get rid of the cursor" all hide it.
            if (Regex("""^(?:hide|turn off|turn of|switch off|switch of|stop|disable|close|remove|exit|no|get rid of|dismiss)\s+(?:the\s+|my\s+)?$MOUSE(?:\s+mode)?$|^$MOUSE(?:\s+mode)?\s+(?:off|of|of+|away|hide|close|gone|stop)$""").matches(t)) return Pointer(Pointer.Act.HIDE)
            Regex("""^(?:move\s+)?(?:the\s+)?$MOUSE\s+(?:to\s+the\s+|towards?\s+(?:the\s+)?)?(up|down|left|right)\s*(.*)$""").find(t)?.let { m ->
                amount(m.groupValues[2])?.let { a -> return Pointer(Pointer.Act.MOVE, Dir.valueOf(m.groupValues[1].uppercase()), a) }
            }
            if (Regex("""^(?:move\s+)?(?:the\s+)?$MOUSE\s+(?:to\s+)?(?:the\s+)?(?:centre|center|middle)$""").matches(t)) return Pointer(Pointer.Act.CENTER)
            if (Regex("""^(?:click|tap|press|left click)(?:\s+(?:it|here|there|now|that))?$|^$MOUSE\s+click$""").matches(t)) return Pointer(Pointer.Act.CLICK)
            if (Regex("""^double[ -]?(?:click|tap)(?:\s+(?:it|here|there|that))?$""").matches(t)) return Pointer(Pointer.Act.DOUBLE)
            if (Regex("""^(?:long[ -]?press|press and hold|hold|right click)(?:\s+(?:it|here|there|that))?$""").matches(t)) return Pointer(Pointer.Act.LONG)
            // Long press on something by name or position: "long press the photo", "hold the second message".
            Regex("""^(?:long[ -]?press|press and hold|hold down|hold)\s+(?:on\s+)?(?:the\s+)?(.+?)(?:\s+(?:button|icon))?$""").find(t)?.let { m ->
                val target = m.groupValues[1].trim()
                Regex("""^(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|sixth|6th|last|top)\s*(?:$ITEM)?$""").find(target)?.let { return LongPress(null, ordinals[it.groupValues[1]]) }
                if (target.split(' ').size <= 5) return LongPress(target)
            }
            // Dragging one thing onto another: "drag the song to the top", "swipe from photos to trash".
            Regex("""^(?:drag|slide|move|swipe from|drag from)\s+(?:from\s+)?(?:the\s+)?(.+?)\s+(?:to|onto|into|over to)\s+(?:the\s+)?(.+)$""").find(t)?.let { m ->
                val from = m.groupValues[1].trim(); val to = m.groupValues[2].trim()
                if (from.split(' ').size <= 5 && to.split(' ').size <= 5 && !Regex("""^(?:up|down|left|right)$""").matches(from)) return Drag(from, to)
            }
            // Text editing in the box on screen.
            if (Regex("""^select all(?: (?:the )?text)?$""").matches(t)) return Edit(Edit.Op.SELECT_ALL)
            Regex("""^(copy|cut)(?: (it|this|that|the text|all|everything|all the text))?$""").find(t)?.let { m ->
                return Edit(if (m.groupValues[1] == "cut") Edit.Op.CUT else Edit.Op.COPY, all = m.groupValues[2].startsWith("all") || m.groupValues[2] == "everything")
            }
            if (Regex("""^paste(?: (?:it|this|that|here|the text))?$""").matches(t)) return Edit(Edit.Op.PASTE)
            if (Regex("""^(?:clear|erase|empty)(?: (?:the |this )?(?:text|box|field|search box|search))?$""").matches(t)) return Edit(Edit.Op.CLEAR)
            // "A little left", "left a bit": nudges (the mouse when it's on screen, otherwise a scroll).
            Regex("""^(?:(a little|a bit|slightly|a lot)\s+)?(left|right)(?:\s+(a little|a bit|slightly|a lot|more))?$""").find(t)?.let { m ->
                val a = amount(m.groupValues[1].ifEmpty { m.groupValues[3] }) ?: 2
                return Scroll(Dir.valueOf(m.groupValues[2].uppercase())).also { it.moveWords = true }.takeIf { a > 0 }
            }
            // Scrolling and swiping.
            Regex("""^(scroll|swipe|move|go|page)\s+(up|down|left|right)(?:\s+(.+))?$""").find(t)?.let { m ->
                val dir = PhoneCommand.Dir.valueOf(m.groupValues[2].uppercase())
                val times = m.groupValues[3].let { r -> counts[r] ?: Regex("""(\d+)\s*times?""").find(r)?.groupValues?.get(1)?.toIntOrNull() ?: if (r.isBlank() || r == "more" || r == "a little" || r == "slightly") 1 else return null }
                return Scroll(dir, times.coerceIn(1, 5)).also { it.moveWords = m.groupValues[1] == "move" || m.groupValues[1] == "go" }
            }
            if (Regex("""^(?:show (?:me )?more|more|keep scrolling|next page|scroll(?: more)?|down|page down)$""").matches(t)) return Scroll(PhoneCommand.Dir.DOWN)
            if (Regex("""^(?:page up|up|scroll to (?:the )?top|back to (?:the )?top)$""").matches(t)) return Scroll(PhoneCommand.Dir.UP, if ("top" in t) 5 else 1)
            // System actions.
            if (Regex("""^(?:go |press )?back$|^go back(?: a page)?$|^previous(?: page| screen)?$""").matches(t)) return Back
            if (Regex("""^(?:go (?:to )?(?:the )?home(?: screen)?|home screen|press home|close (?:the |this )?app|exit (?:the |this )?app|minimi[sz]e(?: this| the app)?)$""").matches(t)) return Home
            if (Regex("""^(?:show |open )?(?:recent apps|recents|app switcher|switch apps)$""").matches(t)) return Recents
            if (Regex("""^(?:show |open |pull down )?(?:my )?notifications$""").matches(t)) return Notifications
            if (Regex("""^(?:show |open )?quick settings$""").matches(t)) return QuickSettings
            if (Regex("""^(?:take a |take |grab a )?screenshot$""").matches(t)) return Screenshot
            if (Regex("""^(?:read (?:the |this )?screen|what'?s on (?:the |my )?screen|read (?:it|this|that)(?: out)?|what does it say)$""").matches(t)) return ReadScreen
            if (Regex("""^(?:press |hit )?(?:enter|search|go|done|submit)$""").matches(t)) return Enter
            // Searching: in a named app, or in the app on screen.
            Regex("""^(?:open\s+)?($SEARCH_APPS)\s+(?:and\s+)?(?:search|look up|find)\s+(?:for\s+)?(.+)$""").find(t)?.let { return Search(it.groupValues[2].trim(), it.groupValues[1]) }
            Regex("""^(?:search|look up|find)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+($SEARCH_APPS)$""").find(t)?.let { return Search(it.groupValues[1].trim(), it.groupValues[2]) }
            Regex("""^(?:search|look up|search for)\s+(?:for\s+)?(.+?)(?:\s+(?:here|in this app|on this page))?$""").find(t)?.let { return Search(it.groupValues[1].trim(), null) }
            // Typing.
            Regex("""^(?:type|write|enter|fill in|put)\s+(.+?)(?:\s+(?:here|in the box|in the field))?$""").find(t)?.let { return Type(it.groupValues[1].trim().trim('"', '\'')) }
            // Tapping by position: "tap the first result", "play the second video", "open the 3rd one".
            Regex("""^(?:tap|click|press|select|choose|pick|open|play|watch|go to)\s+(?:on\s+)?(?:the\s+)?(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th|sixth|6th|last|top)\s*(?:$ITEM)?$""").find(t)?.let {
                return Tap(null, ordinals[it.groupValues[1]])
            }
            Regex("""^(?:tap|click|press|select|choose|pick|open|play|watch)\s+(?:on\s+)?(?:result|item|number|option)\s+(\d+)$""").find(t)?.let { return Tap(null, it.groupValues[1].toInt()) }
            // Opening an app.
            Regex("""^(?:open|launch|start|go to|switch to)\s+(?:the\s+)?(.+?)(?:\s+app)?$""").find(t)?.let { m ->
                val name = m.groupValues[1]
                if (name.split(' ').size <= 3 && !Regex("""\b(?:settings? for|tab|link|page|button|menu|first|second|last)\b""").containsMatchIn(name)) return OpenApp(name)
            }
            // Tapping by name: "tap subscribe", "click on sign in", "press the play button".
            Regex("""^(?:tap|click|press|hit|select|choose)\s+(?:on\s+)?(?:the\s+)?(.+?)(?:\s+(?:button|link|tab|icon|option))?$""").find(t)?.let { m ->
                val target = m.groupValues[1].trim()
                // "Select all and copy" is two commands, not a tap on "all and copy".
                if (target.split(' ').size <= 5 && !Regex("""\b(?:and|then)\b""").containsMatchIn(target)) return Tap(target)
            }
            return null
        }
    }
}
