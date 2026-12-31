package com.timemanager.android

import com.timemanager.android.domain.PageRange
import com.timemanager.android.domain.SessionStatus
import com.timemanager.android.domain.StudyClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StudyClockTest {

    @Test
    fun `a sitting before its time is upcoming, inside it is due, after it is missed`() {
        // 18:00, one hour.
        assertEquals(SessionStatus.UPCOMING, StudyClock.status(18 * 60, 3600, 17 * 60, null))
        assertEquals(SessionStatus.DUE, StudyClock.status(18 * 60, 3600, 18 * 60 + 5, null))
        assertEquals(SessionStatus.DUE, StudyClock.status(18 * 60, 3600, 18 * 60 + 59, null))
        assertEquals(SessionStatus.MISSED, StudyClock.status(18 * 60, 3600, 19 * 60 + 1, null))
    }

    @Test
    fun `a recorded run decides the status whatever the clock says`() {
        assertEquals(
            SessionStatus.DONE,
            StudyClock.status(18 * 60, 3600, 12 * 60, StudyClock.OUTCOME_DONE)
        )
        assertEquals(
            SessionStatus.PARTIAL,
            StudyClock.status(18 * 60, 3600, 23 * 60, StudyClock.OUTCOME_PARTIAL)
        )
        assertEquals(
            SessionStatus.SKIPPED,
            StudyClock.status(18 * 60, 3600, 12 * 60, StudyClock.OUTCOME_SKIPPED)
        )
        assertEquals(
            SessionStatus.DUE,
            StudyClock.status(18 * 60, 3600, 12 * 60, StudyClock.OUTCOME_RUNNING)
        )
    }

    @Test
    fun `studied time is the ended segments plus the one still running`() {
        val started = 1_000_000L
        // 90 seconds already banked, the current segment began 30 s ago.
        assertEquals(
            120,
            StudyClock.studiedSeconds(90, started, 3600, started + 30_000)
        )
        // Paused: the running segment is null, so only what was banked counts.
        assertEquals(
            90,
            StudyClock.studiedSeconds(90, null, 3600, started + 30_000)
        )
    }

    @Test
    fun `studied time never runs past the planned length`() {
        assertEquals(
            3600,
            StudyClock.studiedSeconds(0, 1_000_000L, 3600, 1_000_000L + 10_000_000L)
        )
    }

    @Test
    fun `the countdown reads m ss, then h mm ss`() {
        assertEquals("0:00", StudyClock.formatClock(0))
        assertEquals("0:45", StudyClock.formatClock(45))
        assertEquals("12:05", StudyClock.formatClock(725))
        assertEquals("1:00:00", StudyClock.formatClock(3600))
    }

    @Test
    fun `a length reads in minutes or hours`() {
        assertEquals("45m", StudyClock.formatLength(2700))
        assertEquals("1h", StudyClock.formatLength(3600))
        assertEquals("1h 40m", StudyClock.formatLength(6000))
    }

    @Test
    fun `the page range is read out of the sitting's name`() {
        assertEquals(29 to 56, PageRange.parse("فلسفة عامة · صفحة 29 لصفحة 56"))
        assertEquals(29 to 56, PageRange.parse("فلسفة · صفحة 29 إلى 56"))
        assertEquals(12 to 12, PageRange.parse("منطق · صفحة 12"))
        assertEquals(3 to 9, PageRange.parse("Logic, page 3 to 9"))
        assertNull(PageRange.parse("منطق · مراجعة"))
    }

    @Test
    fun `the reader opens where he stopped, else where the plan starts`() {
        assertEquals(40, PageRange.openingPage("صفحة 29 لصفحة 56", 40))
        assertEquals(29, PageRange.openingPage("صفحة 29 لصفحة 56", null))
        assertEquals(1, PageRange.openingPage("مراجعة", null))
    }
}
