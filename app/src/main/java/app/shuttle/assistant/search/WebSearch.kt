package app.shuttle.assistant.search

import app.shuttle.assistant.engine.SearchHints
import app.shuttle.assistant.engine.SearchKinds
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Looking things up online, with no account, key or server of our own.
 *
 * Which source goes first depends on the question ([SearchKinds]): opening hours and nearby
 * places go to OpenStreetMap ([OsmPlaces]) around the phone's approximate location, settled
 * facts to Wikipedia, and only anything else (news, prices, scores) to the general web search
 * first. Wikipedia and OpenStreetMap allow reuse with credit, which every answer's sources give.
 *
 * The general sources, asked in turn:
 * - **DuckDuckGo's plain-HTML results** (html.duckduckgo.com). Broad web results. It sometimes
 *   answers with a "prove you're not a robot" page instead, especially to unusual networks; that
 *   counts as no results, never as an error.
 * - **Wikipedia's search API**, in the phone's language when there is one. Always answers, and
 *   its article introductions are good for "who is…" and "what is…" questions.
 *
 * The top web results are then opened and read ([readTop]).
 *
 * Only the search words are sent, nothing else from the chat, and never more than a short
 * query ([SearchHints.cap]). Wikipedia and OpenStreetMap are told which app is asking, as both
 * require; Wikipedia limits apps that don't say. Runs on a background thread.
 * A phone that's online but can't reach either is assumed to have Shuttle's Network permission
 * off (GrapheneOS), which is reported as [Blocked].
 */
object WebSearch {

    class Blocked : IOException("network access is blocked")

    private const val UA = "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    private const val PAGES = 2

    /**
     * The most of each page passed on. The model reads every character before it starts
     * writing; halving this (from 1,800) gave the same answers in testing, sooner.
     */
    private const val PAGE_TEXT = 900
    private const val PAGE_WAIT_MS = 6_000L
    private const val PAGE_MAX = 500_000

    /** Who's asking, with a way to reach the project, for the services that ask apps to say. */
    private const val APP = "Shuttle/1.0 (https://github.com/jawsh207/Shuttle)"

    /**
     * Results for [words], starting with the source that fits it; [near] is the phone's rounded
     * location for place questions (null to skip OpenStreetMap). Throws [Blocked] or IOException.
     */
    fun search(words: String, near: Pair<Double, Double>? = null): List<SearchResult> {
        val query = SearchHints.cap(words)
        when (SearchKinds.kind(query)) {
            SearchKinds.Kind.PLACE -> {
                val name = SearchKinds.placeName(query)
                if (name != null && near != null) {
                    val places = runCatching { osm(name, near) }.getOrDefault(emptyList())
                    if (places.isNotEmpty()) return places
                }
            }
            SearchKinds.Kind.REFERENCE -> {
                val wiki = runCatching { wikipedia(query, 3) }.getOrDefault(emptyList())
                if (wiki.isNotEmpty()) return wiki
            }
            SearchKinds.Kind.GENERAL -> {}
        }
        return general(query)
    }

    private fun osm(name: String, near: Pair<Double, Double>): List<SearchResult> {
        val (code, body) = get(OsmPlaces.url(name, near.first, near.second), APP)
        if (code != 200) return emptyList()
        return OsmPlaces.parse(body)
    }

    /** Up to about six results, DuckDuckGo first, then Wikipedia. */
    private fun general(query: String): List<SearchResult> {
        var networkErrors = 0
        val web = try {
            duckDuckGo(query)
        } catch (e: IOException) {
            if (blocked(e)) networkErrors++
            emptyList()
        }
        val wiki = try {
            wikipedia(query, if (web.isEmpty()) 3 else 2)
        } catch (e: IOException) {
            if (blocked(e)) networkErrors++
            if (web.isEmpty()) {
                if (networkErrors == 2) throw Blocked()
                throw e
            }
            emptyList()
        }
        return (web.take(5) + wiki).distinctBy { it.url }
    }

    /**
     * A shared link's readable text ([PageText]). Throws [Blocked] when the network permission
     * is off; an empty page when the site sent nothing readable.
     */
    fun page(url: String): PageText.Page {
        val (code, html) = try {
            get(url)
        } catch (e: IOException) {
            if (blocked(e)) throw Blocked() else throw e
        }
        if (code !in 200..299) throw IOException("The page answered $code")
        return PageText.read(html.take(2_000_000))
    }

    /**
     * Opens the top [PAGES] results and adds the parts that fit [query], so the model answers
     * from the pages and not only from the search's one-line summaries. They're opened at the
     * same time, and whatever hasn't arrived after [PAGE_WAIT_MS] is left out: a slow site
     * shouldn't hold up an answer. Wikipedia's and OpenStreetMap's results already carry their
     * text. Opening a page shows that site the phone's address, as any visit does, and nothing else.
     */
    fun readTop(query: String, results: List<SearchResult>): List<SearchResult> {
        val open = results.filter { it.source == "DuckDuckGo" && PageText.canOpen(it.url) }.take(PAGES)
        if (open.isEmpty()) return results
        val pool = Executors.newFixedThreadPool(open.size) { r -> Thread(r, "shuttle-page").apply { isDaemon = true } }
        try {
            val jobs = open.map { r ->
                r.url to pool.submit<String> {
                    val html = html(r.url)
                    if (html.isEmpty()) "" else PageText.relevant(PageText.read(html, budget = 40_000).text, query, budget = PAGE_TEXT)
                }
            }
            val until = System.nanoTime() + PAGE_WAIT_MS * 1_000_000
            val pages = jobs.associate { (url, job) ->
                url to runCatching { job.get((until - System.nanoTime()).coerceAtLeast(1), TimeUnit.NANOSECONDS) }.getOrDefault("")
            }
            return results.map { r -> pages[r.url]?.takeIf { it.isNotBlank() }?.let { r.copy(page = it) } ?: r }
        } finally {
            pool.shutdownNow()
        }
    }

    /** A web page's source, at most [PAGE_MAX] characters; empty when it isn't a page or didn't load. */
    private fun html(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 4_000
        conn.readTimeout = 4_000
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "text/html")
        conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.5")
        try {
            if (conn.responseCode !in 200..299 || conn.contentType?.contains("html", ignoreCase = true) != true) return ""
            // A redirect may have led somewhere that wouldn't have been opened.
            if (!PageText.canOpen(conn.url.toString())) return ""
            val out = StringBuilder()
            conn.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(16_384)
                while (out.length < PAGE_MAX) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    out.appendRange(buffer, 0, n)
                }
            }
            return out.toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun blocked(e: IOException) =
        e is UnknownHostException || (e is SocketException && (e.message?.contains("EACCES") == true || e.message?.contains("Permission denied") == true))

    private fun get(url: String, agent: String = UA): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", agent)
        conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag() + ",en;q=0.5")
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun duckDuckGo(query: String): List<SearchResult> {
        val (code, html) = get("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8"))
        if (code != 200 || SearchResults.isChallenge(html)) return emptyList()
        return SearchResults.parseDuckDuckGo(html)
    }

    private fun wikipedia(query: String, max: Int): List<SearchResult> {
        val lang = Locale.getDefault().language.takeIf { it.length == 2 } ?: "en"
        val url = "https://$lang.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
            "&generator=search&gsrlimit=$max&gsrsearch=" + URLEncoder.encode(query, "UTF-8") +
            "&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exchars=700&exlimit=$max"
        val (code, body) = get(url, APP)
        if (code != 200) throw IOException("Wikipedia HTTP $code")
        val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
        return (0 until pages.length()).map { pages.getJSONObject(it) }
            .sortedBy { it.optInt("index", 99) }
            .map { p ->
                SearchResult(
                    title = p.optString("title"),
                    url = p.optString("fullurl"),
                    snippet = p.optString("extract").replace(Regex("\\s+"), " ").trim(),
                    source = "Wikipedia",
                )
            }
            .filter { it.url.startsWith("https://") }
    }
}
