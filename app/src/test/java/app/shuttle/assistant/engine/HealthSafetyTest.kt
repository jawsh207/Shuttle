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

    @Test
    fun doseNumbersAreTakenOut() {
        // What the model once said: 1,000 mg is the most for one dose, not for a day.
        val wrong = "For adults, the maximum daily paracetamol dose is generally **1,000 mg** (as per standard medical guidelines). " +
            "Always follow the label instructions or ask a pharmacist, especially if you drink alcohol or have liver problems."
        assertEquals(
            HealthSafety.NO_DOSES + "\n\nAlways follow the label instructions or ask a pharmacist, especially if you drink alcohol or have liver problems.",
            HealthSafety.withoutDoses(wrong),
        )
        val list = "Ibuprofen and acetaminophen can be taken together.\n\n- Ibuprofen: 200–400 mg every 4–6 hours\n- Tylenol: 2 tablets every 6 hours\n\nTake ibuprofen with food."
        assertEquals(HealthSafety.NO_DOSES + "\n\nIbuprofen and acetaminophen can be taken together.\n\nTake ibuprofen with food.", HealthSafety.withoutDoses(list))
        // Nothing but a number: only the line about doses.
        assertEquals(HealthSafety.NO_DOSES, HealthSafety.withoutDoses("Up to 4 g a day."))
        // No amounts: unchanged.
        val fine = "I can't give doses. Follow the label or ask a pharmacist, and don't mix it with alcohol."
        assertEquals(fine, HealthSafety.withoutDoses(fine))
        assertEquals("Take it every 6 hours with water.", HealthSafety.withoutDoses("Take it every 6 hours with water."))
    }
}
