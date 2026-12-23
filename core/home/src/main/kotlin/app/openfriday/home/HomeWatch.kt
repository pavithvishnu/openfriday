package app.openfriday.home

/** Reads one yes-or-no state out of a device's status: "on", "off", "open", "closed", "locked", "unlocked". */
object HomeState {
    /** Whether the device is in state [word]; null when it doesn't report that kind of state. */
    fun isIn(status: Map<String, String>, word: String): Boolean? = when (word) {
        "on" -> Capabilities.isOn(status)
        "off" -> Capabilities.isOn(status)?.not()
        "open" -> open(status)
        "closed" -> open(status)?.not()
        "locked" -> status["lock.lock"]?.let { it == "locked" }
        "unlocked" -> status["lock.lock"]?.let { it != "locked" }
        else -> null
    }

    private fun open(s: Map<String, String>): Boolean? =
        s["contactSensor.contact"]?.let { it == "open" } ?: s["windowShade.windowShade"]?.let { it != "closed" } ?: s["doorControl.door"]?.let { it != "closed" }
}

/** Decides when a device that dropped off is worth a notification. */
object OfflineAlerts {
    /** [online] null = SmartThings didn't say, which never starts or ends an episode. */
    data class Device(val id: String, val name: String, val online: Boolean?)

    /**
     * [since] = when each device was first seen offline, [alerted] = devices already told about in this episode.
     * [alert] = devices to tell about now. [waiting] = some are offline but not long enough yet, so look again.
     */
    data class Result(val since: Map<String, Long>, val alerted: Set<String>, val alert: List<Device>, val back: List<Device>, val waiting: Boolean)

    /** Wi-Fi blips are common, so a device counts only after [waitMs] offline, and is told about once until it is back. */
    fun decide(devices: List<Device>, since: Map<String, Long>, alerted: Set<String>, now: Long, waitMs: Long = 20 * 60_000L): Result {
        val known = devices.associateBy { it.id }
        val s = since.filterKeys { it in known }.toMutableMap()
        for (d in devices) when (d.online) {
            false -> s.putIfAbsent(d.id, now)
            true -> s.remove(d.id)
            null -> {}
        }
        val due = devices.filter { it.online == false && it.id !in alerted && now - s.getValue(it.id) >= waitMs }
        val back = devices.filter { it.online == true && it.id in alerted }
        val told = alerted.filter { it in s }.toSet() + due.map { it.id }
        return Result(s, told, due, back, waiting = s.keys.any { it !in told && known[it]?.online == false })
    }
}
