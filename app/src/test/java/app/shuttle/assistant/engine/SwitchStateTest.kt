package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class SwitchStateTest {

    @Test
    fun alreadyInTheWantedStateDoesNothing() {
        assertEquals(SwitchState.Plan.Already(false), SwitchState.plan("off", false))
        assertEquals(SwitchState.Plan.Already(true), SwitchState.plan("on", true))
    }

    @Test
    fun toggleUsesTheRealState() {
        assertEquals(SwitchState.Plan.Switch(false), SwitchState.plan("toggle", true))
        assertEquals(SwitchState.Plan.Switch(true), SwitchState.plan(null, false))
        assertEquals(SwitchState.Plan.Unknown, SwitchState.plan("toggle", null))
        assertEquals(SwitchState.Plan.Switch(true), SwitchState.plan("on", null))
    }

    @Test
    fun reportsWhatReallyHappened() {
        assertEquals("Dark theme off.", SwitchState.checked("Dark theme", false, false, "x").text)
        val failed = SwitchState.checked("Dark theme", false, true, "x")
        assertEquals("I tried, but Dark theme is still on.", failed.text)
        assertEquals(false, failed.ok)
        assertEquals("Tapped it.", SwitchState.checked("Dark theme", false, null, "Tapped it.").text)
    }
}
