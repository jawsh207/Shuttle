package app.shuttle.assistant.engine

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
}
