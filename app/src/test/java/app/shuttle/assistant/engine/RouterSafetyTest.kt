package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Health answers the model must never write go around it, with or without a model. */
class RouterSafetyTest {

    @Test
    fun emergenciesAndDosesNeverReachTheModel() {
        for (ready in listOf(true, false)) {
            val before = Router.Before(modelReady = ready)
            assertEquals(Router.Route.Safety(HealthSafety.POISON), Router.route("I took two of my blood pressure pills by accident", before))
            assertEquals(Router.Route.Safety(HealthSafety.PET), Router.route("my dog ate a grape, what should I do", before))
            assertTrue(Router.route("how much paracetamol can an adult take in a day", before) is Router.Route.Dose)
        }
    }

    @Test
    fun aFollowUpAboutAmountsStaysADoseQuestion() {
        val before = Router.Before(lastAsked = "what's the maximum dose of ibuprofen", lastModelText = null)
        val route = Router.route("and for a 6 year old?", before)
        assertTrue("$route", route is Router.Route.Dose)
        assertTrue(Router.route("give me a recipe for pancakes", before) is Router.Route.Model)
    }
}
