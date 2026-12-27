package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterTest {

    private fun route(asked: String, before: Router.Before = Router.Before()) = Router.route(asked, before)

    @Test
    fun commandsRunWithoutTheModel() {
        assertEquals(Router.Route.Run(listOf(ToolCall("flashlight", mapOf("state" to "on")))), route("flashlight on"))
    }

    @Test
    fun followUpsUseTheLastCommand() {
        val before = Router.Before(lastCall = ToolCall("dark_mode", mapOf("state" to "off")), lastIsCommand = true)
        assertEquals(Router.Route.Run(listOf(ToolCall("dark_mode", mapOf("state" to "on")))), route("turn it back on", before))
    }

    @Test
    fun yesRunsTheOffer() {
        val before = Router.Before(lastModelText = "I'll turn off cellular data. Would you like me to?")
        assertEquals(Router.Route.Run(listOf(ToolCall("mobile_data", mapOf("state" to "off")))), route("yes", before))
    }

    @Test
    fun questionsGoToTheModelSearchingFirstWhenCurrent() {
        assertEquals(null, (route("explain how photosynthesis works") as Router.Route.Model).presearch)
        assertTrue((route("who won the super bowl this year") as Router.Route.Model).presearch != null)
        assertEquals(Router.Route.NoModel, route("explain how photosynthesis works", Router.Before(modelReady = false)))
    }
}
