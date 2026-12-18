package app.shuttle.assistant.llm

import java.io.File

/**
 * The phone's processor cores, and how many threads the model should use on them.
 *
 * Phones mix fast and slow cores. All the model's threads wait for each other many times per
 * word, so a thread on a slow core holds up the rest. Measured with Shuttle Debug's speed
 * test: a Pixel 10 Pro XL reads fastest with 6 threads (its cores minus the slow ones) and gets
 * slower with all 8; a Pixel 8 is fastest with 5, the same rule. Writing is limited by memory
 * more than by cores, and gains nothing past 4 threads on either.
 *
 * Android lets apps read each core's top speed; where it doesn't, four threads are a safe guess.
 */
object Cores {

    /** Each core's top speed in kHz, by core number; empty when the phone doesn't say. */
    fun speeds(): List<Long> {
        val speeds = (0 until Runtime.getRuntime().availableProcessors()).map { i ->
            runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
        return if (speeds.any { it == null }) emptyList() else speeds.filterNotNull()
    }

    /** How many cores aren't the slowest kind; all of them when they're alike. */
    private fun fast(speeds: List<Long>): Int = speeds.count { it > speeds.min() }.let { if (it == 0) speeds.size else it }

    /** Threads for reading prompts. */
    fun reading(speeds: List<Long>): Int = if (speeds.isEmpty()) 4 else fast(speeds).coerceIn(2, 6)

    /** Threads for writing replies. */
    fun writing(speeds: List<Long>): Int = reading(speeds).coerceAtMost(4)

    /** "1×3780, 5×3050, 2×2250 MHz", for the speed test. */
    fun describe(speeds: List<Long>): String =
        if (speeds.isEmpty()) "unknown speeds"
        else speeds.groupingBy { it / 1000 }.eachCount().toSortedMap(compareByDescending { it }).map { (mhz, n) -> "$n×$mhz" }.joinToString(", ") + " MHz"
}
