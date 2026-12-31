package com.timemanager.android.domain

/**
 * Where a sitting stands, from the plan and from what was actually run.
 *
 * The rule the desktop app follows: a sitting is never "done" because its time
 * passed. It is done when he pressed start and spent its length on it; a
 * sitting he skipped is spent, not deleted; one he never touched is missed.
 */
enum class SessionStatus { UPCOMING, DUE, DONE, PARTIAL, SKIPPED, MISSED }

object StudyClock {

    const val OUTCOME_RUNNING = "RUNNING"
    const val OUTCOME_DONE = "DONE"
    const val OUTCOME_PARTIAL = "PARTIAL"
    const val OUTCOME_SKIPPED = "SKIPPED"

    /**
     * The status of one sitting on [day].
     *
     * @param runOutcome the outcome of the run recorded for this sitting and
     *   day, or null when it was never started.
     */
    fun status(
        startMinuteOfDay: Int,
        durationSeconds: Int,
        minutesNow: Int,
        runOutcome: String?
    ): SessionStatus = when (runOutcome) {
        OUTCOME_DONE -> SessionStatus.DONE
        OUTCOME_PARTIAL -> SessionStatus.PARTIAL
        OUTCOME_SKIPPED -> SessionStatus.SKIPPED
        OUTCOME_RUNNING -> SessionStatus.DUE
        else -> when {
            minutesNow < startMinuteOfDay -> SessionStatus.UPCOMING
            minutesNow < startMinuteOfDay + durationSeconds / 60 -> SessionStatus.DUE
            else -> SessionStatus.MISSED
        }
    }

    /**
     * Studied seconds for a run at [nowMillis].
     *
     * A run is a sum of segments: [accumulatedSeconds] holds the segments that
     * already ended, and [segmentStartedAtMillis] is the one still running (null
     * while paused). Reading the clock instead of counting ticks is what keeps
     * the time honest when the app is closed, the phone sleeps or the process
     * is killed.
     */
    fun studiedSeconds(
        accumulatedSeconds: Int,
        segmentStartedAtMillis: Long?,
        plannedSeconds: Int,
        nowMillis: Long
    ): Int {
        val running = segmentStartedAtMillis
            ?.let { maxOf(0L, (nowMillis - it) / 1000L).toInt() }
            ?: 0
        return (accumulatedSeconds + running).coerceIn(0, plannedSeconds)
    }

    /** `m:ss`, or `h:mm:ss` past the hour. Used for the countdown. */
    fun formatClock(seconds: Int): String {
        val safe = maxOf(0, seconds)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val rest = safe % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest)
        else "%d:%02d".format(minutes, rest)
    }

    /** `1:40` style length, for a list row. */
    fun formatLength(seconds: Int): String {
        val safe = maxOf(0, seconds)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        return if (hours > 0) {
            if (minutes > 0) "%dh %02dm".format(hours, minutes) else "%dh".format(hours)
        } else "%dm".format(minutes)
    }
}

/** Reads the page a sitting's name carries: "صفحة 29 لصفحة 56", "page 29 to 56". */
object PageRange {

    private val arabicRange = Regex("صفحة\\s*(\\d+)\\s*(?:لصفحة|إلى|الى|ل|ـ|-)\\s*(\\d+)")
    private val englishRange = Regex("pages?\\s*(\\d+)\\s*(?:to|-|–|—)\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val arabicSingle = Regex("صفحة\\s*(\\d+)")
    private val englishSingle = Regex("pages?\\s*(\\d+)", RegexOption.IGNORE_CASE)

    /** First and last page the name names, or null when it names none. */
    fun parse(name: String): Pair<Int, Int>? {
        for (pattern in listOf(arabicRange, englishRange)) {
            val match = pattern.find(name) ?: continue
            val first = match.groupValues[1].toIntOrNull() ?: continue
            val last = match.groupValues[2].toIntOrNull() ?: first
            if (first < 1) continue
            return first to maxOf(first, last)
        }
        for (pattern in listOf(arabicSingle, englishSingle)) {
            val match = pattern.find(name) ?: continue
            val first = match.groupValues[1].toIntOrNull() ?: continue
            if (first >= 1) return first to first
        }
        return null
    }

    /** The page to open at: where he stopped for this subject, else the plan's first page. */
    fun openingPage(name: String, lastPage: Int?): Int {
        if (lastPage != null && lastPage >= 1) return lastPage
        return parse(name)?.first ?: 1
    }
}
