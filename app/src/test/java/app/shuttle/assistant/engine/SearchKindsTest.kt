package app.shuttle.assistant.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchKindsTest {

    @Test
    fun placeQuestions() {
        assertEquals("library", SearchKinds.placeName("is the library open on sunday"))
        assertEquals("Target", SearchKinds.placeName("what time does Target close tonight"))
        assertEquals("post office", SearchKinds.placeName("opening hours for the post office"))
        assertEquals("pharmacy", SearchKinds.placeName("nearest pharmacy"))
        assertEquals("coffee shop", SearchKinds.placeName("coffee shop near me"))
        assertEquals("Joe's Diner", SearchKinds.placeName("Joe's Diner hours"))
        assertEquals(SearchKinds.Kind.PLACE, SearchKinds.kind("when does the DMV open"))
        assertEquals("library", SearchKinds.placeName("library Sunday hours"))
        assertEquals("library", SearchKinds.placeName("library opening hours sunday"))
        assertNull(SearchKinds.placeName("is linux open source"))
        assertNull(SearchKinds.placeName("who won the super bowl"))
    }

    @Test
    fun referenceAndCurrent() {
        assertEquals(SearchKinds.Kind.REFERENCE, SearchKinds.kind("who was Ada Lovelace"))
        assertEquals(SearchKinds.Kind.REFERENCE, SearchKinds.kind("what is a black hole"))
        assertEquals(SearchKinds.Kind.GENERAL, SearchKinds.kind("who is the current prime minister of canada"))
        assertEquals(SearchKinds.Kind.GENERAL, SearchKinds.kind("what's the price of bitcoin right now"))
        assertEquals(SearchKinds.Kind.GENERAL, SearchKinds.kind("latest news about the stock market"))
    }
}
