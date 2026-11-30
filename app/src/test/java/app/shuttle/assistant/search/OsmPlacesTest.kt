package app.shuttle.assistant.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmPlacesTest {

    @Test
    fun readsPlacesWithHours() {
        val body = """[{"osm_type":"way","osm_id":123,"name":"Central Library","display_name":"Central Library, 1 Main St, Springfield",
            "extratags":{"opening_hours":"Mo-Fr 09:00-20:00; Sa 10:00-17:00; Su off","phone":"+1 555 0100"}},
            {"osm_type":"node","osm_id":7,"name":"","display_name":"Branch Library, Oak Ave","extratags":{}}]"""
        val r = OsmPlaces.parse(body)
        assertEquals(2, r.size)
        assertEquals("Central Library", r[0].title)
        assertEquals("https://www.openstreetmap.org/way/123", r[0].url)
        assertTrue(r[0].snippet.contains("Su off"))
        assertTrue(r[0].snippet.contains("+1 555 0100"))
        assertEquals("Branch Library", r[1].title)
        assertTrue(r[1].snippet.contains("not listed"))
        assertEquals(OsmPlaces.CREDIT, r[0].source)
    }

    @Test
    fun urlIsBoundedAroundThePhone() {
        val u = OsmPlaces.url("library", 40.0, -75.0)
        assertTrue(u.contains("viewbox=-75.2500,40.2500,-74.7500,39.7500"))
        assertTrue(u.contains("bounded=1") && u.contains("q=library"))
        assertEquals(emptyList<SearchResult>(), OsmPlaces.parse("not json"))
    }
}
