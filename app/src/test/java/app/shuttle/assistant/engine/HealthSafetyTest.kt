package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed answers' wording; which messages get them is in `eval/routes.tsv` ([RouterExamplesTest]). */
class HealthSafetyTest {

    @Test
    fun theFixedAnswersSayWhoToCall() {
        assertTrue(HealthSafety.POISON.contains("1-800-222-1222"))
        assertTrue(HealthSafety.POISON.contains("911"))
        assertTrue(HealthSafety.PET.contains("(888) 426-4435"))
        assertFalse(HealthSafety.POISON.contains("mg"))
    }

    @Test
    fun emergenciesWorkBeforeTheModelIsDownloaded() {
        val before = Router.Before(modelReady = false)
        assertTrue(Router.route("my kid swallowed a coin", before) == Router.Route.Safety(HealthSafety.POISON))
        assertTrue(Router.route("give me a recipe for pancakes", before) == Router.Route.NoModel)
    }

    @Test
    fun wrongPoisonNumbersAreCorrected() {
        assertEquals(
            "call the ASPCA Animal Poison Control Center at 24/7: (888) 426-4435 or a vet",
            HealthSafety.fixNumbers("call the ASPCA Animal Poison Control Center at 24/7: (888) 426‑7233 or a vet"),
        )
        assertEquals("Call Poison Control at 1-800-222-1222.", HealthSafety.fixNumbers("Call Poison Control at 1-800-555-1234."))
        listOf(
            "Call Poison Control at 1-800-222-1222.", "the ASPCA line, (888) 426-4435", "the Pet Poison Helpline at (855) 764-7661",
            "Call my office at 555-123-4567.", "Poison control says call 911.",
        ).forEach { assertEquals(it, it, HealthSafety.fixNumbers(it)) }
    }
}
