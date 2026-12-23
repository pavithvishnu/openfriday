package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class RoutineTextTest {
    private fun d(s: String) = RoutineText.parse(s)!!

    @Test fun theSentenceFromTheRequest() {
        val r = d("when i leave home, turn off the ac, check whether the lights are off and remind me to carry my laptop")
        assertEquals(RoutineWhen.LEAVE, r.trigger)
        assertEquals(3, r.steps.size)
        assertEquals("ac" to DeviceAction.OFF, (r.steps[0] as RoutineStep.Control).device.let { it.target to it.action })
        assertEquals(RoutineStep.Check("lights", DeviceState.OFF), r.steps[1])
        assertEquals(RoutineStep.Remind("Carry my laptop"), r.steps[2])
        assertTrue(r.unclear.isEmpty())
    }

    @Test fun triggerAtTheEnd() {
        val r = d("turn off all lights whenever i leave the house")
        assertEquals(RoutineWhen.LEAVE, r.trigger); assertEquals("lights", (r.steps.single() as RoutineStep.Control).device.target)
    }

    @Test fun conditions() {
        val r = d("when i go to bed, if the tv is on, turn it off and lock the front door")
        assertEquals(RoutineWhen.SLEEP_ON, r.trigger)
        val tv = r.steps[0] as RoutineStep.Control
        assertEquals("tv", tv.device.target); assertEquals("tv" to DeviceState.ON, tv.onlyIf)
        assertNull((r.steps[1] as RoutineStep.Control).onlyIf)
        assertEquals("heater" to DeviceState.ON, d("when i leave home remind me to switch it off if the heater is on").steps.single().onlyIf)
    }

    @Test fun times() {
        val r = d("every weekday at 7 am turn on the geyser")
        assertEquals(LocalTime.of(7, 0), r.time); assertEquals(31, r.daysMask)
        assertEquals(LocalTime.of(22, 30), d("every night at 10:30 turn off the lights").time)
        assertEquals(LocalTime.of(18, 0), d("every evening turn on the balcony light").time)
        assertEquals(1 or 4, d("on mondays and wednesdays at 6 pm remind me to water the plants").daysMask)
    }

    @Test fun checksForSomethingLeftOn() {
        assertEquals(DeviceState.OFF, (d("when i leave home check if any lights are on").steps.single() as RoutineStep.Check).want)
        assertEquals(DeviceState.CLOSED, (d("when i go to sleep tell me if the main door is open").steps.single() as RoutineStep.Check).want)
        assertEquals(DeviceState.LOCKED, (d("when i leave home make sure the front door is locked").steps.single() as RoutineStep.Check).want)
    }

    @Test fun severalDevicesAndNames() {
        val r = d("create a routine called away that turns off the ac, fan and tv when i leave home")
        assertEquals("Away", r.name)
        assertEquals(RoutineWhen.LEAVE, r.trigger)
    }

    @Test fun partsItCannotReadAreKept() {
        val r = d("when i leave home turn off the ac and then juggle three oranges")
        assertEquals(1, r.steps.size); assertEquals(listOf("juggle three oranges"), r.unclear)
    }

    @Test fun notRoutines() {
        assertNull(RoutineText.parse("remind me to buy milk when i leave home"))
        assertNull(RoutineText.parse("turn off the lights"))
        assertNull(RoutineText.parse("when i wake up what's the weather"))
        assertNull(RoutineText.parse("when i leave the office remind me to call mom"))
        assertNull(RoutineText.parse("remind me tomorrow at 7 am to take medicine"))
        assertTrue(RuleParser.parse("remind me to buy milk when I leave home") !is Intent.MakeRoutine)
        assertTrue(RuleParser.parse("Hey Friday, when I leave home, turn off the AC") is Intent.MakeRoutine)
    }

    @Test fun otherWaysOfSayingIt() {
        assertEquals("ac" to DeviceState.ON, d("when i leave home and the ac is on, turn it off").steps.single().onlyIf)
        assertEquals("lights", (d("lights off when i leave home").steps.single() as RoutineStep.Control).device.target)
        assertEquals(listOf(DeviceAction.ON, DeviceAction.TEMPERATURE), d("when i get home turn on the ac at 24").steps.map { (it as RoutineStep.Control).device.action })
        d("remind me every monday to water plants").let { assertEquals(1, it.daysMask); assertEquals("Mondays at 09:00", it.name); assertEquals(RoutineStep.Remind("Water plants"), it.steps.single()) }
        assertNull(RoutineText.parse("every sunday at 7 pm tell me my spending"))
        assertNull(RoutineText.parse("how much did i spend every day"))
    }
}
