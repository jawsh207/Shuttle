package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FollowUpsTest {

    private val torchOn = ToolCall("flashlight", mapOf("state" to "on"))
    private val torchOff = ToolCall("flashlight", mapOf("state" to "off"))
    private fun torch(state: String) = ToolCall("flashlight", mapOf("state" to state))

    @Test fun pronounsActOnTheLastCommand() {
        assertEquals(torch("off"), FollowUps.resolve("turn it off", torchOn))
        assertEquals(torch("on"), FollowUps.resolve("switch it back on", torchOff))
        assertEquals(torch("off"), FollowUps.resolve("Turn that off please", torchOn))
        assertEquals(torch("on"), FollowUps.resolve("back on", torchOff))
        assertEquals(torch("off"), FollowUps.resolve("off again", torchOn))
        assertEquals(torch("off"), FollowUps.resolve("shut it off", torchOn))
        assertEquals(ToolCall("wifi", mapOf("state" to "on")), FollowUps.resolve("turn it on", ToolCall("wifi", mapOf("state" to "off"))))
    }

    @Test fun complaintsMeanDoItProperly() {
        assertEquals(torch("off"), FollowUps.resolve("it's still on", torchOff))
        assertEquals(torch("off"), FollowUps.resolve("It’s still on!", torchOn))
        assertEquals(torch("on"), FollowUps.resolve("it's still off", torchOn))
        assertEquals(torch("off"), FollowUps.resolve("it didn't turn off", torchOff))
        assertEquals(torch("on"), FollowUps.resolve("it's not on", torchOn))
    }

    @Test fun retries() {
        assertEquals(torchOff, FollowUps.resolve("that didn't work", torchOff))
        assertEquals(torchOff, FollowUps.resolve("try again", torchOff))
        val timer = ToolCall("set_timer", mapOf("seconds" to "300"))
        assertEquals(timer, FollowUps.resolve("do it again", timer))
        // A confirmed call is asked about again rather than redone silently.
        assertEquals(ToolCall("call", mapOf("contact" to "Sam")), FollowUps.resolve("try again", ToolCall("call", mapOf("contact" to "Sam", CONFIRMED to "true"))))
    }

    @Test fun leavesEverythingElse() {
        assertNull(FollowUps.resolve("turn it off", null))
        assertNull(FollowUps.resolve("why is the sky blue", torchOn))
        assertNull(FollowUps.resolve("make it brighter", ToolCall("set_timer", mapOf("seconds" to "60"))))
        assertNull(FollowUps.resolve("turn on wifi", torchOn))
    }

    @Test
    fun undoSameForAndNewTimes() {
        val dark = ToolCall("dark_mode", mapOf("state" to "on"))
        assertEquals(ToolCall("dark_mode", mapOf("state" to "off")), FollowUps.resolve("switch it back", dark))
        assertEquals(ToolCall("dark_mode", mapOf("state" to "off")), FollowUps.resolve("undo that", dark))
        val wifiOff = ToolCall("wifi", mapOf("state" to "off"))
        assertEquals(ToolCall("bluetooth", mapOf("state" to "off")), FollowUps.resolve("same for bluetooth", wifiOff))
        assertEquals(ToolCall("hotspot", mapOf("state" to "on")), FollowUps.resolve("and the hotspot too", ToolCall("wifi", mapOf("state" to "on"))))
        assertEquals(ToolCall("flashlight", mapOf("state" to "off")), FollowUps.resolve("actually leave it off", ToolCall("flashlight", mapOf("state" to "on"))))
        assertEquals("9", FollowUps.resolve("make it 9 instead", ToolCall("set_alarm", mapOf("hour" to "8", "minute" to "0")))?.args?.get("hour"))
        // Not follow-ups.
        assertEquals(null, FollowUps.resolve("same for me", wifiOff))
        assertEquals(null, FollowUps.resolve("what's the weather too", wifiOff))
    }

    @Test
    fun cancellingWhatWasJustSet() {
        val timer = ToolCall("set_timer", mapOf("seconds" to "420"))
        listOf("cancel it", "cancel that timer", "stop it", "never mind", "turn it off", "undo that", "forget it")
            .forEach { assertEquals(it, ToolCall("timers", mapOf("action" to "cancel")), FollowUps.resolve(it, timer)) }
        val alarm = ToolCall("set_alarm", mapOf("hour" to "6", "minute" to "30"))
        assertEquals(ToolCall("alarms", mapOf("action" to "cancel", "hour" to "6", "minute" to "30")), FollowUps.resolve("cancel that", alarm))
        // A switch is still switched: "turn it off" after the flashlight turns it off.
        assertEquals("off", FollowUps.resolve("turn it off", ToolCall("flashlight", mapOf("state" to "on")))?.args?.get("state"))
    }
}
