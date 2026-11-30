package app.shuttle.assistant.search

import app.shuttle.assistant.engine.Json
import app.shuttle.assistant.engine.field
import java.util.Locale

/**
 * Places near the phone from OpenStreetMap (its Nominatim search), with their opening hours
 * where mappers have added them: "is the library open on Sunday" answered from the library's
 * own entry rather than a web page.
 *
 * OpenStreetMap's data may be reused with credit ("© OpenStreetMap contributors"), which each
 * result carries as its source. Nominatim's rules for apps: identify yourself, at most one
 * request a second, no bulk lookups; Shuttle sends one search per question, only the place's
 * name and a box around the phone's approximate location, and only when the user asks.
 *
 * This file builds the request and reads the reply; [WebSearch] sends it.
 */
object OsmPlaces {

    const val CREDIT = "OpenStreetMap contributors"

    /** The search URL for [name] within about 25 km of [lat], [lon]. */
    fun url(name: String, lat: Double, lon: Double): String {
        val d = 0.25
        fun f(v: Double) = String.format(Locale.US, "%.4f", v)
        return "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=3&extratags=1&addressdetails=0" +
            "&bounded=1&viewbox=${f(lon - d)},${f(lat + d)},${f(lon + d)},${f(lat - d)}" +
            "&q=" + java.net.URLEncoder.encode(name, "UTF-8")
    }

    /** The reply as results: name, address, and opening hours, phone and website when known. */
    fun parse(body: String): List<SearchResult> {
        val list = Json.parse(body) as? List<*> ?: return emptyList()
        return list.mapNotNull { p ->
            val type = p.field("osm_type") as? String ?: return@mapNotNull null
            val id = (p.field("osm_id") as? Double)?.toLong() ?: return@mapNotNull null
            val address = p.field("display_name") as? String ?: ""
            val name = (p.field("name") as? String)?.takeIf { it.isNotBlank() } ?: address.substringBefore(',')
            val extra = p.field("extratags")
            val details = buildList {
                if (address.isNotBlank()) add("Address: $address.")
                (extra.field("opening_hours") as? String)?.let { add("Opening hours (OpenStreetMap format): $it.") }
                    ?: add("Opening hours: not listed.")
                ((extra.field("phone") ?: extra.field("contact:phone")) as? String)?.let { add("Phone: $it.") }
                ((extra.field("website") ?: extra.field("contact:website")) as? String)?.let { add("Website: $it.") }
            }
            SearchResult(name, "https://www.openstreetmap.org/$type/$id", details.joinToString(" "), CREDIT)
        }
    }
}
