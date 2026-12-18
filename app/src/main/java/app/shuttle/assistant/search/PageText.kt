package app.shuttle.assistant.search

/**
 * The readable text of a web page, for "summarise this" on a shared link: its title and the
 * words of its headings, paragraphs, list items and quotes, without scripts, menus, headers,
 * footers or forms. Rough by design (no full HTML parser), but enough for an article or a
 * post. Also picks the part of a search result's page that fits the question. Pure Kotlin, so it's unit-tested; fetching is in [WebSearch.page].
 */
object PageText {

    data class Page(val title: String, val text: String)

    private val drop = Regex(
        "(?is)<(script|style|noscript|svg|nav|header|footer|form|aside|button|select|iframe|template)\\b[^>]*>.*?</\\1>|<!--.*?-->",
    )
    private val blocks = Regex("(?is)<(h[1-4]|p|li|blockquote|pre|td|figcaption)\\b[^>]*>(.*?)</\\1>")

    fun read(html: String, budget: Int = 8000): Page {
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?.let { SearchResults.text(it) }?.trim().orEmpty()
        // Prefer the article itself when the page marks it.
        val body = Regex("(?is)<article\\b[^>]*>(.*)</article>").find(html)?.groupValues?.get(1)
            ?: Regex("(?is)<main\\b[^>]*>(.*)</main>").find(html)?.groupValues?.get(1)
            ?: html
        val cleaned = drop.replace(body, " ")
        val out = StringBuilder()
        for (m in blocks.findAll(cleaned)) {
            val t = SearchResults.text(m.groupValues[2]).replace(Regex("\\s+"), " ").trim()
            // Skip crumbs: one-word links, cookie notices and the like.
            if (t.length < 25 && !m.groupValues[1].lowercase().startsWith("h")) continue
            if (out.length + t.length > budget) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(if (m.groupValues[1].lowercase().startsWith("h")) "## $t" else t)
        }
        return Page(title, out.toString().ifBlank { SearchResults.text(cleaned).replace(Regex("\\s+"), " ").trim().take(budget) })
    }

    private val common = setOf(
        "the", "and", "for", "are", "was", "were", "with", "that", "this", "from", "what", "when", "where", "which", "who", "why",
        "how", "does", "did", "has", "have", "had", "can", "will", "would", "should", "about", "into", "you", "your", "its", "latest", "current",
    )

    /**
     * The paragraphs of [text] that best fit [query], in the page's order, up to [budget]
     * characters: reading is slow on a phone, so the model gets the useful part of a page, not
     * all of it. Each is scored by how many different words of the question it has; between
     * equals the earlier one wins. Empty when nothing on the page has any of them.
     */
    fun relevant(text: String, query: String, budget: Int = 1800): String {
        val words = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).map { it.value }
            .filter { (it.length > 2 || it.all(Char::isDigit)) && it !in common }.toSet()
        if (words.isEmpty()) return ""
        val paragraphs = text.lines().map { it.trim() }.filter { it.length >= 25 && !it.startsWith("## ") }
        val scored = paragraphs.mapIndexed { i, p ->
            val has = Regex("[\\p{L}\\p{N}]+").findAll(p.lowercase()).map { it.value }.toSet()
            i to words.count { it in has }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        val chosen = mutableListOf<Int>()
        var used = 0
        for ((i, _) in scored) {
            val length = minOf(paragraphs[i].length, LONGEST)
            if (used + length > budget) continue
            chosen += i
            used += length + 1
        }
        return chosen.sorted().joinToString("\n") { i -> paragraphs[i].let { if (it.length > LONGEST) it.take(LONGEST).substringBeforeLast(' ') + "…" else it } }
    }

    /** One endless paragraph shouldn't use up the whole budget. */
    private const val LONGEST = 700

    /**
     * Whether a search result's page may be opened by itself: an ordinary https address with a
     * site name, not a number (a device on the home network) and not a file that isn't a page.
     */
    fun canOpen(url: String): Boolean {
        val m = Regex("^https://([^/?#:@]+)(?::443)?([/?#].*)?$", RegexOption.IGNORE_CASE).matchEntire(url) ?: return false
        val host = m.groupValues[1].lowercase()
        if ('.' !in host || host.substringAfterLast('.').none(Char::isLetter)) return false
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".internal") || host.endsWith(".home.arpa")) return false
        return !Regex("\\.(?:pdf|zip|apk|docx?|xlsx?|pptx?|mp[34]|jpe?g|png|gif|webp)$").containsMatchIn(m.groupValues[2].substringBefore('?').substringBefore('#').lowercase())
    }

    /** Whether shared text is just a link (as browsers share pages). */
    fun isLink(text: String): Boolean = Regex("^https?://\\S+$").matches(text.trim())

    /** A link at the end of shared text ("Title https://…", as some apps share). */
    fun linkIn(text: String): String? = Regex("https?://\\S+").findAll(text).lastOrNull()?.value?.trimEnd('.', ',', ')')
}
