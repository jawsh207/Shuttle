package app.shuttle.assistant.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Every message in `eval/routes.tsv` against [Router], all at once: the shared examples that
 * every rule must agree with, both what each must catch and what it must leave alone. A failure
 * lists every message that ended up in the wrong place, not just the first.
 */
class RouterExamplesTest {

    private val now = ZonedDateTime.of(2026, 6, 15, 12, 30, 0, 0, ZoneId.of("America/New_York"))

    private fun file(): File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "eval/routes.tsv") }.first { it.exists() }

    private fun before(column: String?): Router.Before = when {
        column == null -> Router.Before()
        column == "command" -> Router.Before(lastCall = ToolCall("flashlight", mapOf("state" to "on")), lastIsCommand = true)
        column.startsWith("after:") -> Router.Before(lastCall = CommandParser.parseAll(column.removePrefix("after:").trim()).last(), lastIsCommand = true)
        column.startsWith("model:") -> Router.Before(lastModelText = column.removePrefix("model:").trim())
        column.startsWith("instant:") -> Router.Before(lastInstantAsked = column.removePrefix("instant:").trim())
        else -> error("Unknown context: $column")
    }

    /** Why [route] isn't [expected], or null when it is. */
    private fun mismatch(expected: String, route: Router.Route): String? {
        val words = expected.split(' ').filter { it.isNotBlank() }
        val kind = words.first()
        val wanted = words.drop(1)
        return when (kind) {
            "run" -> {
                val got = (route as? Router.Route.Run)?.calls?.map { it.name } ?: return "got $route"
                if (got == wanted) null else "ran $got"
            }
            "search" -> if (route is Router.Route.Search) null else "got $route"
            "instant" -> if (route is Router.Route.Instant) null else "got $route"
            "chat" -> if (route is Router.Route.Chat) null else "got $route"
            "poison" -> if (route == Router.Route.Safety(HealthSafety.POISON)) null else "got $route"
            "pet" -> if (route == Router.Route.Safety(HealthSafety.PET)) null else "got $route"
            "model" -> {
                val m = route as? Router.Route.Model ?: return "got $route"
                val flags = mapOf("think" to m.think, "remind" to m.remind, "presearch" to (m.presearch != null), "dose" to m.doseNote, "recheck" to m.recheck)
                wanted.firstNotNullOfOrNull { w ->
                    val name = w.removePrefix("!")
                    val value = flags[name] ?: error("Unknown flag $w")
                    if (value == !w.startsWith("!")) null else "got $m"
                }
            }
            else -> error("Unknown outcome: $expected")
        }
    }

    @Test
    fun everyExampleEndsUpWhereItShould() {
        val lines = file().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("No examples found", lines.size > 50)
        val wrong = lines.mapNotNull { line ->
            val cols = line.split('\t')
            assertTrue("Needs a tab: $line", cols.size >= 2)
            val route = Router.route(cols[0], before(cols.getOrNull(2)), now)
            mismatch(cols[1].trim(), route)?.let { "${cols[0]} — wanted ${cols[1]}, $it" }
        }
        assertTrue("${wrong.size} of ${lines.size} in the wrong place:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }
}
