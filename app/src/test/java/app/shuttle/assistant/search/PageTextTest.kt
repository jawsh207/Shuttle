package app.shuttle.assistant.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTextTest {

    private val html = """
        <html><head><title>Why the sky is blue &amp; sunsets are red</title><script>var x = 1;</script></head>
        <body><nav><a href="/">Home</a><a href="/about">About us and our very long menu</a></nav>
        <article><h1>Why the sky is blue</h1>
        <p>Sunlight is made of many colours, and air scatters the short blue wavelengths far more than red ones.</p>
        <p>Share</p>
        <ul><li>Rayleigh scattering grows sharply as the wavelength gets shorter.</li></ul>
        </article><footer><p>Copyright 2026 Example News, all rights reserved here.</p></footer></body></html>
    """.trimIndent()

    @Test fun readsTheArticle() {
        val page = PageText.read(html)
        assertEquals("Why the sky is blue & sunsets are red", page.title)
        assertEquals(
            "## Why the sky is blue\n" +
                "Sunlight is made of many colours, and air scatters the short blue wavelengths far more than red ones.\n" +
                "Rayleigh scattering grows sharply as the wavelength gets shorter.",
            page.text,
        )
    }

    @Test fun links() {
        assertTrue(PageText.isLink("https://example.com/story?id=3"))
        assertFalse(PageText.isLink("Read this: https://example.com"))
        assertEquals("https://example.com/a", PageText.linkIn("Great read https://example.com/a."))
    }

    private val long = "## GrapheneOS releases\n" +
        "Sign up for our newsletter to hear about everything we do here.\n" +
        "The newest GrapheneOS release is 2026121500, published on December 15.\n" +
        "Our office dog is called Biscuit and he likes long walks in the park.\n" +
        "Each release is tested on every supported Pixel before it goes out."

    @Test fun picksThePartsThatFitTheQuestion() {
        val got = PageText.relevant(long, "what is the latest GrapheneOS release")
        assertTrue(got, got.startsWith("The newest GrapheneOS release is 2026121500"))
        assertTrue(got, "Each release is tested" in got)
        assertFalse(got, "Biscuit" in got || "newsletter" in got)
        assertEquals("", PageText.relevant(long, "weather in Lisbon"))
        assertEquals("", PageText.relevant(long, "what is the"))
    }

    @Test fun keepsToTheBudgetAndCutsEndlessParagraphs() {
        val one = "release " + "word ".repeat(1000)
        val got = PageText.relevant(one, "release", budget = 1000)
        assertTrue("${got.length}", got.length in 600..701)
        val many = (1..50).joinToString("\n") { "Release number $it came with several smaller fixes." }
        assertTrue(PageText.relevant(many, "release fixes", budget = 300).length <= 300)
    }

    @Test fun opensOnlyOrdinaryPages() {
        assertTrue(PageText.canOpen("https://grapheneos.org/releases#2026121500"))
        assertTrue(PageText.canOpen("https://example.com"))
        for (u in listOf(
            "http://example.com/", "https://192.168.1.1/admin", "https://localhost/", "https://router.local/", "https://nas.lan/x",
            "https://user@example.com/", "https://example.com:8443/", "https://example.com/report.pdf?x=1", "file:///sdcard/x", "https://[::1]/",
        )) assertFalse(u, PageText.canOpen(u))
    }
}
