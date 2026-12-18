package app.shuttle.assistant.llm

import org.junit.Assert.assertEquals
import org.junit.Test

class CoresTest {

    private val pixel8 = List(4) { 1_704_000L } + List(4) { 2_367_000L } + 2_914_000L
    private val twoSlow = List(2) { 2_250_000L } + List(5) { 3_050_000L } + 3_780_000L

    @Test fun readsWithTheFastCores() {
        assertEquals(5, Cores.reading(pixel8))
        assertEquals(6, Cores.reading(twoSlow))
        assertEquals(4, Cores.reading(emptyList()))
        assertEquals(6, Cores.reading(List(8) { 2_000_000L }))
        assertEquals(2, Cores.reading(listOf(1L, 1L, 1L, 2L)))
    }

    @Test fun writesWithUpToFour() {
        assertEquals(4, Cores.writing(pixel8))
        assertEquals(4, Cores.writing(twoSlow))
        assertEquals(2, Cores.writing(listOf(1L, 1L, 1L, 2L)))
    }

    @Test fun describesTheCores() {
        assertEquals("1×2914, 4×2367, 4×1704 MHz", Cores.describe(pixel8))
    }
}
