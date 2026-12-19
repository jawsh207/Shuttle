package app.shuttle.assistant.llm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandOverTest {

    @Test
    fun sayingItCantSeeThePhone() {
        listOf(
            "I don’t have information about your schedule or activities. If you’d like to check your phone",
            "I don't have information about messages or communications you've received on your phone.",
            "I don't have information about a specific dentist appointment on Thursday.",
            "I don't have real-time access to your location or current weather conditions, so I can't tell you",
            "I don't have information about who called earlier.",
            "I'm sorry, but I can't access your contacts.",
        ).forEach { assertTrue(it, HandOver.needsPhone(it)) }
    }

    @Test
    fun ordinaryAnswersAndSearches() {
        listOf(
            "I don't have real-time stock prices.", "We don't fully know why we dream, but most theories suggest it helps.",
            "I'm not sure exactly what to do because I don't have reliable medical information about grapes and dogs.",
            "The capital of Australia is Canberra.", "Set your alarm across the room so you can't reach it.",
            "I don’t have a specific endpoint date for my training data.",
            "Meteorologists use models. They miss because the weather is chaotic.",
        ).forEach { assertFalse(it, HandOver.needsPhone(it)) }
    }
}
