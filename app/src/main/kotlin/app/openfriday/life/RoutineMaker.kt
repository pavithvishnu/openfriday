package app.openfriday.life

import app.openfriday.assistant.DeviceAction
import app.openfriday.assistant.DeviceState
import app.openfriday.assistant.RoutineDraft
import app.openfriday.assistant.RoutineStep
import app.openfriday.assistant.RoutineWhen
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.RoutineEntity
import app.openfriday.health.ReminderSchedule
import app.openfriday.home.Capabilities
import app.openfriday.home.DeviceMatcher
import app.openfriday.home.StCommand
import app.openfriday.home.data.HomeRepository
import kotlinx.serialization.json.JsonArray
import javax.inject.Inject

/**
 * Turns a described routine into a real one: every step is matched to a device or scene that exists and can do it.
 * What can't be matched is said, never guessed. Nothing is saved here; the person sees the result first.
 */
class RoutineMaker @Inject constructor(
    private val home: HomeRepository,
    private val routines: Routines,
    private val dao: LifeDao,
) {
    /** [entity] is null when no step could be set up. [text] is what the person reads before saying yes. */
    data class Made(val entity: RoutineEntity?, val text: String)

    suspend fun make(d: RoutineDraft): Made {
        val devices = home.allDevices()
        val scenes = home.allScenes()
        val actions = mutableListOf<RoutineAction>()
        val said = mutableListOf<String>()
        val problems = d.unclear.map { "\"$it\"" }.toMutableList()

        for (s in d.steps) {
            val cond = s.onlyIf?.let { (target, state) ->
                val on = find(target, devices).filter { state.supportedBy(it) }
                if (on.isEmpty()) { problems += "\"if ${target} is ${state.word}\" (no matching device)"; null } else on to state
            }
            if (s.onlyIf != null && cond == null) continue
            val ifText = cond?.let { (ds, st) -> "if ${names(ds)} ${if (ds.size == 1) "is" else "are"} ${st.word}, " }.orEmpty()
            fun RoutineAction.guarded() = if (cond == null) this else copy(ifDevices = cond.first.map { it.id }, ifState = cond.second.word)
            when (s) {
                is RoutineStep.Remind -> {
                    val text = yours(s.text)
                    actions += RoutineAction("Reminder: $text", remind = text).guarded()
                    said += ifText + "remind you: $text"
                }
                is RoutineStep.Check -> {
                    val on = find(s.target, devices).filter { s.want.supportedBy(it) }
                    if (on.isEmpty()) { problems += "checking ${s.target} (no matching device reports whether it's ${s.want.word})"; continue }
                    actions += RoutineAction("Check ${names(on)} ${if (on.size == 1) "is" else "are"} ${s.want.word}", check = on.map { it.id }, want = s.want.word).guarded()
                    said += ifText + "check ${names(on)} ${if (on.size == 1) "is" else "are"} ${s.want.word} and tell you if not"
                }
                is RoutineStep.Scene -> {
                    val m = DeviceMatcher.best(s.name, scenes.map { DeviceMatcher.Candidate(it.id, it.name, null) })?.takeIf { it.second >= 0.5 }
                    if (m == null) { problems += "the scene \"${s.name}\""; continue }
                    actions += RoutineAction("Scene: ${m.first.name}", sceneId = m.first.id).guarded()
                    said += ifText + "run ${m.first.name}"
                }
                is RoutineStep.Control -> {
                    val i = s.device
                    if (i.action == DeviceAction.UNLOCK) { problems += "unlocking ${i.target} (I never unlock by myself)"; continue }
                    val cmd = command(i.action, i.value) ?: run { problems += "\"${i.target}\""; null } ?: continue
                    val on = find(i.target, devices, i.all).filter { cmd.capability in Capabilities.enabledCaps(home.capabilities(it), home.status(it)) }
                    if (on.isEmpty()) { problems += "${i.target} (no matching device can do that)"; continue }
                    val word = word(i.action, i.value)
                    on.forEach { dev -> actions += RoutineAction("${dev.name}: $word", deviceId = dev.id, capability = cmd.capability, command = cmd.command, args = JsonArray(cmd.arguments).toString()).guarded() }
                    said += ifText + if (word == "on" || word == "off") "turn $word ${names(on)}" else "${names(on)}: $word"
                }
            }
        }
        val missing = if (problems.isEmpty()) "" else " I couldn't set up " + problems.joinToString("; ") + "."
        if (actions.isEmpty()) return Made(null, "I didn't save a routine." + missing.ifEmpty { " Tell me what it should do, like \"when I leave home, turn off the AC and remind me to lock up\"." } +
            if (!home.hasToken() && devices.isEmpty()) " Your home devices aren't connected yet: add your SmartThings token on the Home tab." else "")

        val trigger = RoutineTrigger.valueOf(d.trigger.name)
        val e = RoutineEntity(
            name = freeName(d.name), trigger = trigger.name, hour = d.time?.hour ?: 0, minute = d.time?.minute ?: 0,
            daysMask = d.daysMask, actionsJson = routines.encode(actions),
        )
        val whenText = when (d.trigger) {
            RoutineWhen.TIME -> "%s at %02d:%02d".format(ReminderSchedule.describe(d.daysMask).replaceFirstChar(Char::uppercase), e.hour, e.minute)
            RoutineWhen.LEAVE -> "When you leave home"
            RoutineWhen.ARRIVE -> "When you get home"
            RoutineWhen.SLEEP_ON -> "At bedtime"
            RoutineWhen.SLEEP_OFF -> "When you wake up"
        } + if (d.trigger != RoutineWhen.TIME && d.daysMask != 127) " (${ReminderSchedule.describe(d.daysMask).lowercase()})" else ""
        return Made(e, "$whenText, I'll ${said.joinToString("; ")}.$missing Save this as \"${e.name}\"?")
    }

    /** What still has to be allowed before the trigger can work, to say after saving. */
    fun stillNeeds(r: RoutineEntity): String? = when {
        r.trigger != RoutineTrigger.LEAVE.name && r.trigger != RoutineTrigger.ARRIVE.name -> null
        routines.home() == null -> "I don't know where home is yet: open the routine while you're at home and tap \"I'm at home now\"."
        !routines.hasBackgroundLocation() -> "To notice you leaving or arriving, open the routine and allow location all the time."
        else -> null
    }

    private suspend fun freeName(name: String): String {
        val taken = dao.routines().map { it.name.lowercase() }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.take(26)} $it" }.first { it.lowercase() !in taken }
    }

    private fun find(target: String, devices: List<DeviceEntity>, all: Boolean = false): List<DeviceEntity> {
        val t = target.lowercase().trim().removePrefix("all ").removePrefix("the ").removePrefix("my ")
        if (t in EVERYTHING) return devices.filter { "switch" in home.capabilities(it) && home.kind(it) != app.openfriday.home.DeviceKind.FRIDGE }
        val cands = devices.map { DeviceMatcher.Candidate(it.id, it.name, it.room) to home.kind(it) }
        if (all || t.endsWith("s")) DeviceMatcher.group(t, cands).takeIf { it.isNotEmpty() }?.let { g -> return devices.filter { d -> g.any { it.id == d.id } } }
        val best = DeviceMatcher.best(t, cands.map { it.first })?.takeIf { it.second >= 0.34 }?.first
        if (best != null) return devices.filter { it.id == best.id }
        // "The AC" when the device has another name: its kind is enough if there is only one.
        return DeviceMatcher.group(t, cands).takeIf { it.size == 1 }?.let { g -> devices.filter { it.id == g[0].id } }.orEmpty()
    }

    private fun DeviceState.supportedBy(d: DeviceEntity): Boolean {
        val caps = home.capabilities(d)
        return when (this) {
            DeviceState.ON, DeviceState.OFF -> "switch" in caps
            DeviceState.OPEN, DeviceState.CLOSED -> caps.any { it == "contactSensor" || it == "windowShade" || it == "doorControl" }
            DeviceState.LOCKED, DeviceState.UNLOCKED -> "lock" in caps
        }
    }

    private fun command(a: DeviceAction, v: Double?): StCommand? = when (a) {
        DeviceAction.ON -> Capabilities.on()
        DeviceAction.OFF -> Capabilities.off()
        DeviceAction.LEVEL -> Capabilities.level((v ?: 50.0).toInt())
        DeviceAction.TEMPERATURE -> Capabilities.coolingSetpoint((v ?: 24.0).coerceIn(16.0, 30.0))
        DeviceAction.LOCK -> Capabilities.lock()
        DeviceAction.OPEN -> Capabilities.shade(true)
        DeviceAction.CLOSE -> Capabilities.shade(false)
        else -> null
    }

    private fun word(a: DeviceAction, v: Double?) = when (a) {
        DeviceAction.LEVEL -> "${(v ?: 50.0).toInt()}%"
        DeviceAction.TEMPERATURE -> "${(v ?: 24.0).coerceIn(16.0, 30.0).toInt()}°C"
        else -> a.name.lowercase()
    }

    private fun names(ds: List<DeviceEntity>) = ds.take(4).joinToString(", ") { it.name } + if (ds.size > 4) " and ${ds.size - 4} more" else ""

    /** "Carry my laptop" said back to the person: "Carry your laptop". */
    private fun yours(s: String) = s.replace(Regex("""(?i)\bmy\b"""), "your").replace(Regex("""(?i)\bmyself\b"""), "yourself")

    private companion object { val EVERYTHING = setOf("everything", "all", "devices", "all devices", "all the devices", "anything", "every device") }
}
