package app.openfriday.home

import org.junit.Assert.assertEquals
import org.junit.Test

class AcControlsTest {
    @Test fun disabledCapabilitiesHidden() {
        val status = mapOf("custom.disabledCapabilities.disabledCapabilities" to "[\"fanOscillationMode\",\"demandResponseLoadControl\"]")
        val caps = listOf("switch", "airConditionerMode", "fanOscillationMode", "audioVolume")
        assertEquals(listOf("switch", "airConditionerMode", "audioVolume"), Capabilities.enabledCaps(caps, status))
        assertEquals(caps, Capabilities.enabledCaps(caps, emptyMap()))
    }

    @Test fun labels() {
        assertEquals("Up and down", Capabilities.swingLabel("vertical"))
        assertEquals("Off", Capabilities.swingLabel("fixed"))
        assertEquals("WindFree", Capabilities.optionalModeLabel("windFree"))
        assertEquals("Turbo", Capabilities.optionalModeLabel("speed"))
        assertEquals("Long wind", Capabilities.optionalModeLabel("longWind"))
    }

    @Test fun swingCommand() {
        val c = Capabilities.swing("all")
        assertEquals("fanOscillationMode", c.capability)
        assertEquals("setFanOscillationMode", c.command)
    }
}
