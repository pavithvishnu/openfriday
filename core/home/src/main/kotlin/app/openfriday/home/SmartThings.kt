package app.openfriday.home

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * SmartThings REST API (api.smartthings.com/v1) shapes and parsing. HTTP lives in the app; this module only builds
 * URLs and bodies and reads responses, so it can be tested on the JVM.
 */
object SmartThingsApi {
    const val BASE = "https://api.smartthings.com/v1"
    const val TOKEN_PAGE = "https://account.smartthings.com/tokens"
    private val json = Json { ignoreUnknownKeys = true }

    fun devicesUrl() = "$BASE/devices"
    fun statusUrl(deviceId: String) = "$BASE/devices/$deviceId/status"
    fun healthUrl(deviceId: String) = "$BASE/devices/$deviceId/health"
    fun commandsUrl(deviceId: String) = "$BASE/devices/$deviceId/commands"
    fun locationsUrl() = "$BASE/locations"
    fun roomsUrl(locationId: String) = "$BASE/locations/$locationId/rooms"
    fun scenesUrl() = "$BASE/scenes"
    fun executeSceneUrl(sceneId: String) = "$BASE/scenes/$sceneId/execute"

    data class Page<T>(val items: List<T>, val next: String?)

    private fun page(body: String): Pair<JsonArray, String?> {
        val o = json.parseToJsonElement(body).jsonObject
        val items = o["items"]?.jsonArray ?: JsonArray(emptyList())
        val next = (o["_links"] as? JsonObject)?.get("next")?.let { (it as? JsonObject)?.get("href")?.jsonPrimitive?.contentOrNull }
        return items to next
    }

    fun parseDevices(body: String): Page<StDevice> {
        val (items, next) = page(body)
        return Page(items.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["deviceId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val comps = o["components"]?.jsonArray.orEmpty().map { it.jsonObject }
            val main = comps.firstOrNull { it["id"]?.jsonPrimitive?.contentOrNull == "main" } ?: comps.firstOrNull()
            val caps = main?.get("capabilities")?.jsonArray.orEmpty().mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
            val category = main?.get("categories")?.jsonArray?.firstOrNull()?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            StDevice(
                id = id,
                name = o["label"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: o["name"]?.jsonPrimitive?.contentOrNull ?: "Device",
                locationId = o["locationId"]?.jsonPrimitive?.contentOrNull,
                roomId = o["roomId"]?.jsonPrimitive?.contentOrNull,
                capabilities = caps,
                category = category,
            )
        }, next)
    }

    fun parseNamed(body: String, idKey: String, nameKey: String): Page<Pair<String, String>> {
        val (items, next) = page(body)
        return Page(items.mapNotNull { el ->
            val o = el.jsonObject
            val id = o[idKey]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            id to (o[nameKey]?.jsonPrimitive?.contentOrNull ?: "")
        }, next)
    }

    fun parseScenes(body: String): Page<StScene> {
        val (items, next) = page(body)
        return Page(items.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["sceneId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            StScene(id, o["sceneName"]?.jsonPrimitive?.contentOrNull ?: "Scene", o["locationId"]?.jsonPrimitive?.contentOrNull)
        }, next)
    }

    /** Flattens the main component's status into "capability.attribute" -> value. */
    fun parseStatus(body: String): Map<String, String> {
        val main = json.parseToJsonElement(body).jsonObject["components"]?.jsonObject?.get("main")?.jsonObject ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        for ((cap, attrs) in main) {
            val ao = attrs as? JsonObject ?: continue
            for ((attr, v) in ao) {
                val value = (v as? JsonObject)?.get("value") ?: continue
                out["$cap.$attr"] = when (value) {
                    is JsonPrimitive -> value.contentOrNull ?: continue
                    else -> value.toString()
                }
            }
        }
        return out
    }

    fun parseHealth(body: String): Boolean? =
        runCatching { json.parseToJsonElement(body).jsonObject["state"]?.jsonPrimitive?.contentOrNull?.let { it == "ONLINE" } }.getOrNull()

    fun commandBody(vararg commands: StCommand): String = buildJsonObject {
        put("commands", buildJsonArray {
            commands.forEach { c ->
                add(buildJsonObject {
                    put("component", "main")
                    put("capability", c.capability)
                    put("command", c.command)
                    put("arguments", JsonArray(c.arguments))
                })
            }
        })
    }.toString()
}

@Serializable
data class StDevice(
    val id: String,
    val name: String,
    val locationId: String?,
    val roomId: String?,
    val capabilities: List<String>,
    val category: String?,
)

data class StScene(val id: String, val name: String, val locationId: String?)

data class StCommand(val capability: String, val command: String, val arguments: List<JsonElement> = emptyList())

/** What kind of card a device gets. */
enum class DeviceKind { LIGHT, SWITCH, PLUG, AC, THERMOSTAT, FAN, LOCK, TV, SPEAKER, WASHER, DRYER, FRIDGE, CONTACT, MOTION, LEAK, PRESENCE, SENSOR, BLIND, CAMERA, OTHER }

object Capabilities {
    fun kind(caps: List<String>, category: String?): DeviceKind {
        val c = category?.lowercase().orEmpty()
        return when {
            "airconditioner" in c || "airConditionerMode" in caps -> DeviceKind.AC
            "thermostat" in c || "thermostatMode" in caps -> DeviceKind.THERMOSTAT
            "lock" in caps || "smartlock" in c -> DeviceKind.LOCK
            "television" in c || "tvChannel" in caps -> DeviceKind.TV
            "washer" in c || "washerOperatingState" in caps -> DeviceKind.WASHER
            "dryer" in c || "dryerOperatingState" in caps -> DeviceKind.DRYER
            "refrigerator" in c || "refrigeration" in caps -> DeviceKind.FRIDGE
            "fan" in c || "fanSpeed" in caps -> DeviceKind.FAN
            "light" in c || "colorControl" in caps || "colorTemperature" in caps -> DeviceKind.LIGHT
            "windowshade" in c || "windowShade" in caps -> DeviceKind.BLIND
            "camera" in c || "videoStream" in caps -> DeviceKind.CAMERA
            "presenceSensor" in caps -> DeviceKind.PRESENCE
            "speaker" in c || "networkaudio" in c || "audioVolume" in caps && "switch" !in caps -> DeviceKind.SPEAKER
            "waterSensor" in caps -> DeviceKind.LEAK
            "contactSensor" in caps -> DeviceKind.CONTACT
            "motionSensor" in caps -> DeviceKind.MOTION
            "smartplug" in c || "powerMeter" in caps && "switch" in caps -> DeviceKind.PLUG
            "switchLevel" in caps -> DeviceKind.LIGHT
            "switch" in caps -> DeviceKind.SWITCH
            caps.any { it.endsWith("Measurement") } -> DeviceKind.SENSOR
            else -> DeviceKind.OTHER
        }
    }

    fun isOn(status: Map<String, String>): Boolean? = status["switch.switch"]?.let { it == "on" }

    fun on() = StCommand("switch", "on")
    fun off() = StCommand("switch", "off")
    fun level(pct: Int) = StCommand("switchLevel", "setLevel", listOf(JsonPrimitive(pct.coerceIn(0, 100))))
    fun coolingSetpoint(c: Double) = StCommand("thermostatCoolingSetpoint", "setCoolingSetpoint", listOf(JsonPrimitive(c)))
    fun acMode(mode: String) = StCommand("airConditionerMode", "setAirConditionerMode", listOf(JsonPrimitive(mode)))
    fun acFanMode(mode: String) = StCommand("airConditionerFanMode", "setFanMode", listOf(JsonPrimitive(mode)))
    fun colorTemperature(kelvin: Int) = StCommand("colorTemperature", "setColorTemperature", listOf(JsonPrimitive(kelvin)))
    fun mute(on: Boolean) = StCommand("audioMute", if (on) "mute" else "unmute")
    fun channel(up: Boolean) = StCommand("tvChannel", if (up) "channelUp" else "channelDown")
    fun volumeStep(up: Boolean) = StCommand("audioVolume", if (up) "volumeUp" else "volumeDown")

    /** Values from a list attribute such as "airConditionerMode.supportedAcModes" (stored as a JSON array string). */
    fun listValue(status: Map<String, String>, key: String): List<String> =
        status[key]?.removePrefix("[")?.removeSuffix("]")?.split(',')?.map { it.trim().trim('"') }?.filter { it.isNotBlank() }.orEmpty()

    fun swing(mode: String) = StCommand("fanOscillationMode", "setFanOscillationMode", listOf(JsonPrimitive(mode)))
    fun acOptionalMode(mode: String) = StCommand("custom.airConditionerOptionalMode", "setAcOptionalMode", listOf(JsonPrimitive(mode)))

    /** Samsung ACs list capabilities their model lacks (for example swing) in custom.disabledCapabilities. */
    fun enabledCaps(caps: List<String>, status: Map<String, String>): List<String> {
        val off = listValue(status, "custom.disabledCapabilities.disabledCapabilities").toSet()
        return if (off.isEmpty()) caps else caps.filterNot { it in off }
    }

    fun swingLabel(mode: String): String = when (mode) {
        "fixed" -> "Off"
        "vertical" -> "Up and down"
        "horizontal" -> "Left and right"
        "all" -> "All directions"
        "indirect" -> "Indirect"
        "direct" -> "Direct"
        "fixedCenter" -> "Fixed centre"
        "fixedLeft" -> "Fixed left"
        "fixedRight" -> "Fixed right"
        "far" -> "Far"
        else -> words(mode)
    }

    fun optionalModeLabel(mode: String): String = when (mode) {
        "off" -> "Off"
        "windFree" -> "WindFree"
        "windFreeSleep" -> "WindFree sleep"
        "speed" -> "Turbo"
        else -> words(mode)
    }

    /** "windFreeSleep" -> "Wind free sleep". */
    private fun words(camel: String): String =
        camel.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").lowercase().replaceFirstChar(Char::uppercase)

    fun fanSpeed(speed: Int) = StCommand("fanSpeed", "setFanSpeed", listOf(JsonPrimitive(speed)))
    fun lock() = StCommand("lock", "lock")
    fun unlock() = StCommand("lock", "unlock")
    fun volume(v: Int) = StCommand("audioVolume", "setVolume", listOf(JsonPrimitive(v.coerceIn(0, 100))))
    fun shade(open: Boolean) = StCommand("windowShade", if (open) "open" else "close")
    fun hue(huePct: Double, saturation: Double) = StCommand(
        "colorControl", "setColor",
        listOf(buildJsonObject { put("hue", huePct); put("saturation", saturation) }),
    )

    /** One line describing a device's state, for cards, the assistant and the watch. */
    fun summary(kind: DeviceKind, s: Map<String, String>): String {
        fun d(k: String) = s[k]?.toDoubleOrNull()
        val parts = mutableListOf<String>()
        isOn(s)?.let { parts += if (it) "On" else "Off" }
        when (kind) {
            DeviceKind.LIGHT -> d("switchLevel.level")?.let { if (isOn(s) == true) parts += "${it.toInt()}%" }
            DeviceKind.TV -> if (isOn(s) == true) {
                s["tvChannel.tvChannelName"]?.takeIf { it.isNotBlank() }?.let { parts += it.substringAfterLast('.').replaceFirstChar(Char::uppercase) }
                d("audioVolume.volume")?.let { parts += "vol ${it.toInt()}" }
                if (s["audioMute.mute"] == "muted") parts += "muted"
            }
            DeviceKind.AC, DeviceKind.THERMOSTAT -> {
                if (isOn(s) != false) s["airConditionerMode.airConditionerMode"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
                d("thermostatCoolingSetpoint.coolingSetpoint")?.let { parts += "set ${it.toInt()}°" }
                d("temperatureMeasurement.temperature")?.let { parts += "room ${it.toInt()}°" }
            }
            DeviceKind.LOCK -> s["lock.lock"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
            DeviceKind.CONTACT -> s["contactSensor.contact"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
            DeviceKind.MOTION -> s["motionSensor.motion"]?.let { parts += if (it == "active") "Motion" else "No motion" }
            DeviceKind.LEAK -> s["waterSensor.water"]?.let { parts += if (it == "wet") "Water detected" else "Dry" }
            DeviceKind.WASHER -> s["washerOperatingState.machineState"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
            DeviceKind.DRYER -> s["dryerOperatingState.machineState"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
            DeviceKind.FAN -> d("fanSpeed.fanSpeed")?.let { parts += "speed ${it.toInt()}" }
            DeviceKind.BLIND -> s["windowShade.windowShade"]?.let { parts += it.replaceFirstChar(Char::uppercase) }
            else -> {}
        }
        if (kind == DeviceKind.SENSOR || kind == DeviceKind.FRIDGE) d("temperatureMeasurement.temperature")?.let { parts += "${it.toInt()}°" }
        s["presenceSensor.presence"]?.let { parts += if (it == "present") "Home" else "Away" }
        d("relativeHumidityMeasurement.humidity")?.let { parts += "${it.toInt()}% humidity" }
        d("powerMeter.power")?.let { if (it > 0) parts += "${it.toInt()} W" }
        d("battery.battery")?.let { if (it < 20) parts += "battery ${it.toInt()}%" }
        return parts.joinToString(" · ").ifEmpty { "–" }
    }

    /** Commands that need a confirmation first (spec safety rule). */
    fun isSensitive(c: StCommand) = (c.capability == "lock" && c.command == "unlock") ||
        c.capability == "securitySystem" || (c.capability == "alarm" && c.command == "off")
}

/** Matches spoken or typed device names ("bedroom light") to devices, rooms included. */
object DeviceMatcher {
    data class Candidate(val id: String, val name: String, val room: String?)

    private fun words(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(' ').filter { it.isNotBlank() && it !in stop }.toSet()
    private val stop = setOf("the", "a", "my", "in", "of", "please", "all")

    /** Best match with a score 0–1, or null when nothing shares a word. */
    fun best(query: String, devices: List<Candidate>): Pair<Candidate, Double>? {
        val q = words(query)
        if (q.isEmpty()) return null
        return devices.map { d ->
            val name = words(d.name)
            val all = name + words(d.room.orEmpty())
            val hit = q.count { w -> all.any { it == w || (w.length > 3 && (it.startsWith(w) || w.startsWith(it))) } }
            val exact = if (d.name.lowercase().trim() == query.lowercase().trim()) 1.0 else 0.0
            d to maxOf(exact, hit.toDouble() / maxOf(q.size, name.size))
        }.filter { it.second > 0 }.maxByOrNull { it.second }
    }

    /** All devices in a room or of a kind word ("lights"). */
    fun group(word: String, devices: List<Pair<Candidate, DeviceKind>>): List<Candidate> {
        val w = word.lowercase().trim().removeSuffix("s")
        val kind = when (w) {
            "light", "lamp", "bulb" -> DeviceKind.LIGHT
            "fan" -> DeviceKind.FAN
            "ac", "air conditioner" -> DeviceKind.AC
            "plug", "socket" -> DeviceKind.PLUG
            "switch" -> DeviceKind.SWITCH
            else -> null
        }
        return devices.filter { (c, k) -> (kind != null && k == kind) || c.room?.lowercase()?.contains(w) == true }.map { it.first }
    }
}
