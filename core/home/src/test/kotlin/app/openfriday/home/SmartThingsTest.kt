package app.openfriday.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartThingsTest {
    @Test fun devicesAndPaging() {
        val body = """{"items":[{"deviceId":"d1","name":"c2c-switch","label":"Bedroom Light","locationId":"L","roomId":"R1",
            "components":[{"id":"main","capabilities":[{"id":"switch"},{"id":"switchLevel"}],"categories":[{"name":"Light"}]}]},
            {"deviceId":"d2","name":"Samsung AC","label":"","components":[{"id":"main","capabilities":[{"id":"switch"},{"id":"airConditionerMode"},{"id":"thermostatCoolingSetpoint"}],"categories":[{"name":"AirConditioner"}]}]}],
            "_links":{"next":{"href":"https://api.smartthings.com/v1/devices?page=1"}}}"""
        val p = SmartThingsApi.parseDevices(body)
        assertEquals(2, p.items.size)
        assertEquals("Bedroom Light", p.items[0].name)
        assertEquals("Samsung AC", p.items[1].name)
        assertEquals("https://api.smartthings.com/v1/devices?page=1", p.next)
        assertEquals(DeviceKind.LIGHT, Capabilities.kind(p.items[0].capabilities, p.items[0].category))
        assertEquals(DeviceKind.AC, Capabilities.kind(p.items[1].capabilities, p.items[1].category))
    }

    @Test fun statusAndSummary() {
        val body = """{"components":{"main":{"switch":{"switch":{"value":"on"}},"airConditionerMode":{"airConditionerMode":{"value":"cool"}},
            "thermostatCoolingSetpoint":{"coolingSetpoint":{"value":24,"unit":"C"}},"temperatureMeasurement":{"temperature":{"value":27.5}}}}}"""
        val s = SmartThingsApi.parseStatus(body)
        assertEquals("on", s["switch.switch"])
        assertEquals("On · Cool · set 24° · room 27°", Capabilities.summary(DeviceKind.AC, s))
    }

    @Test fun commandBody() {
        val b = SmartThingsApi.commandBody(Capabilities.level(140))
        assertEquals("""{"commands":[{"component":"main","capability":"switchLevel","command":"setLevel","arguments":[100]}]}""", b)
        assertTrue(Capabilities.isSensitive(Capabilities.unlock()))
    }

    @Test fun matcher() {
        val ds = listOf(
            DeviceMatcher.Candidate("1", "Bedroom Light", "Bedroom"),
            DeviceMatcher.Candidate("2", "Living room lamp", "Living room"),
            DeviceMatcher.Candidate("3", "AC", "Bedroom"),
        )
        assertEquals("1", DeviceMatcher.best("bedroom light", ds)!!.first.id)
        assertEquals("2", DeviceMatcher.best("lamp", ds)!!.first.id)
        assertEquals("3", DeviceMatcher.best("the ac", ds)!!.first.id)
        val kinds = ds.zip(listOf(DeviceKind.LIGHT, DeviceKind.LIGHT, DeviceKind.AC))
        assertEquals(listOf("1", "2"), DeviceMatcher.group("lights", kinds).map { it.id })
        assertEquals(listOf("1", "3"), DeviceMatcher.group("bedroom", kinds).map { it.id })
    }
}
