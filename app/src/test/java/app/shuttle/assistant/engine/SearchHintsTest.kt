package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHintsTest {

    @Test fun currentQuestions() {
        assertTrue(SearchHints.isCurrent("who is the president of France"))
        assertTrue(SearchHints.isCurrent("what's the latest GrapheneOS release"))
        assertTrue(SearchHints.isCurrent("who won the game last night"))
        assertTrue(SearchHints.isCurrent("what's the price of bitcoin"))
        assertTrue(SearchHints.isCurrent("when does the new season of Severance come out"))
        assertTrue(SearchHints.isCurrent("best phones of 2026"))
        assertFalse(SearchHints.isCurrent("why is the sky blue"))
        assertFalse(SearchHints.isCurrent("quick pizza dough recipe"))
        assertFalse(SearchHints.isCurrent("who was the first president of the United States"))
    }

    @Test fun deferrals() {
        assertTrue(SearchHints.isDeferral("I don't have real-time information, so I can't tell you today's score."))
        assertTrue(SearchHints.isDeferral("As of my last update, the CEO was Jane Doe. I recommend checking their website."))
        assertTrue(SearchHints.isDeferral("I'm not sure. Would you like me to search the web for that?"))
        assertFalse(SearchHints.isDeferral("The sky looks blue because air scatters short wavelengths of sunlight more than long ones."))
        // A long, real answer with a closing tip isn't a deferral.
        assertFalse(SearchHints.isDeferral("Mix 500 g flour, 325 ml warm water, 7 g yeast and 10 g salt. ".repeat(10) + "For the latest tips, check a baking site."))
    }

    @Test fun deferralsWhileWriting() {
        assertTrue(SearchHints.isDeferralStart("I'm sorry, but I don't have"))
        assertTrue(SearchHints.isDeferralStart("As of my last"))
        assertTrue(SearchHints.isDeferralStart("I don't have real-time"))
        assertTrue(SearchHints.isDeferralStart("Unfortunately, I can't"))
        assertFalse(SearchHints.isDeferralStart("Rome is the capital of Italy. Please check the museum hours before you go."))
        assertFalse(SearchHints.isDeferralStart("Mix the flour and water"))
        assertFalse(SearchHints.showable("The sky looks"))
        assertTrue(SearchHints.showable("The sky looks blue because air scatters blue light. "))
        assertTrue(SearchHints.showable("x".repeat(230)))
    }

    @Test fun searchesAreNeverLong() {
        assertEquals("GrapheneOS release", SearchHints.cap(" GrapheneOS\n release "))
        val cut = SearchHints.cap("several words here ".repeat(40))
        assertTrue(cut, cut.length <= 120 && cut.substringAfterLast(' ') in setOf("several", "words", "here"))
        assertEquals(120, SearchHints.cap("x".repeat(5000)).length)
    }

    @Test fun searchingBack() {
        assertTrue(SearchHints.refersBack("it"))
        assertTrue(SearchHints.refersBack("that up"))
        assertFalse(SearchHints.refersBack("GrapheneOS"))
        assertEquals("who won the Super Bowl", SearchHints.queryFor("Hey Shuttle, can you tell me who won the Super Bowl?"))
    }

    @Test
    fun currencyConversionsAreCurrent() {
        listOf("what's 100 yen in dollars", "convert 100 usd to euros", "how many euros is 50 dollars", "$100 in euros", "50 euros in pounds")
            .forEach { assertTrue(it, SearchHints.isCurrent(it)) }
        assertFalse(SearchHints.isCurrent("10 stone in pounds"))
    }

    @Test
    fun bareTopicsAreSearched() {
        listOf("Serverless nostr relay", "james webb telescope", "nostr", "sourdough starter", "Byzantine fault tolerance")
            .forEach { assertTrue(it, SearchHints.isBareTopic(it)) }
        listOf("I want to run a serverless nostr relay", "what is nostr", "tell me a joke", "thanks", "ok cool", "my wife", "12 times 7", "how are you", "the eggs need boiling")
            .forEach { assertFalse(it, SearchHints.isBareTopic(it)) }
        assertTrue(SearchHints.isTopic("what is a nostr relay"))
        assertTrue(SearchHints.isTopic("tell me about serverless computing"))
        assertFalse(SearchHints.isTopic("text my wife I'm late"))
        assertFalse(SearchHints.isTopic("what's my battery at"))
    }

    @Test
    fun notKnowingATopicMeansSearch() {
        val unsure = "I don't have enough information to understand or act on \"Serverless nostr relay.\" Could you please clarify"
        assertTrue(SearchHints.isDeferralStart(unsure, topic = true))
        assertTrue(SearchHints.isDeferralStart("I'm not familiar with that term. Could you", topic = true))
        assertTrue(SearchHints.isDeferralStart("Could you clarify what you mean by relay?", topic = true))
        // Asked to clarify something that isn't a topic, the model may really need to know more.
        assertFalse(SearchHints.isDeferralStart(unsure, topic = false))
        assertFalse(SearchHints.isDeferralStart("A Nostr relay is a server that stores and forwards notes.", topic = true))
    }
}
