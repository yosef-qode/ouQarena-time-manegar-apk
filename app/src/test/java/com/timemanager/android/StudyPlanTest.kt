package com.timemanager.android

import com.timemanager.android.domain.Recurrence
import com.timemanager.android.domain.StudyPlan
import com.timemanager.android.domain.StudyPlanFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StudyPlanTest {

    private fun plan(vararg entries: String, extraTop: String = "") =
        """
        {"format": "${StudyPlanFormat.ID}",$extraTop "sessions": [${entries.joinToString(",")}]}
        """.trimIndent()

    private fun once(
        name: String = "منطق · صفحة 1 لصفحة 21",
        subject: String = "منطق",
        date: String = "2026-12-21",
        start: String = "18:29",
        duration: Int = 3780
    ) = """
        {"name": "$name", "subject": "$subject", "pdf_path": "المنطق.pdf",
         "start_time": "$start", "duration_seconds": $duration,
         "recurrence": "ONCE", "one_time_date": "$date",
         "allowed_apps": ["TimeManagerTray.exe"], "counted_apps": ["TimeManagerTray.exe"],
         "allowed_domains": [], "counted_domains": [], "enabled": true}
    """.trimIndent()

    @Test
    fun `a one-time entry reads its date, start, length and subject`() {
        val parsed = StudyPlan.parse(plan(once()))
        assertTrue(parsed.problems.toString(), parsed.ok)
        assertEquals(1, parsed.sessions.size)
        val session = parsed.sessions.first()
        assertEquals("2026-12-21", session.date)
        assertEquals("18:29", session.startTime)
        assertEquals(3780, session.durationSeconds)
        assertEquals("منطق", session.subject)
        assertEquals(Recurrence.ONCE, session.recurrence)
        assertTrue(session.fallsOn(LocalDate.of(2026, 12, 21)))
        assertFalse(session.fallsOn(LocalDate.of(2026, 12, 22)))
    }

    @Test
    fun `a weekly entry repeats on its weekdays inside its range`() {
        val weekly = """
            {"name": "فلسفة", "subject": "فلسفة", "pdf_path": "الفلسفة.pdf",
             "start_time": "09:00", "duration_seconds": 3600,
             "recurrence": "WEEKLY", "weekdays": [1, 3],
             "one_time_date": "2026-12-21", "end_date": "2027-01-10"}
        """.trimIndent()
        val parsed = StudyPlan.parse(plan(weekly))
        assertTrue(parsed.problems.toString(), parsed.ok)
        val session = parsed.sessions.single()
        assertTrue(session.fallsOn(LocalDate.of(2026, 12, 21))) // Monday
        assertFalse(session.fallsOn(LocalDate.of(2026, 12, 22))) // Tuesday
        assertTrue(session.fallsOn(LocalDate.of(2026, 12, 23))) // Wednesday
        assertFalse(session.fallsOn(LocalDate.of(2027, 1, 11))) // past the end date
    }

    @Test
    fun `the same entry imports under the same key`() {
        val a = StudyPlan.parse(plan(once())).sessions.single()
        val b = StudyPlan.parse(plan(once())).sessions.single()
        assertEquals(a.planKey, b.planKey)
        val different = StudyPlan.parse(plan(once(date = "2026-12-22"))).sessions.single()
        assertTrue(a.planKey != different.planKey)
    }

    @Test
    fun `a wrong format is refused and nothing is returned`() {
        val parsed = StudyPlan.parse("""{"format": "something-else/9", "sessions": []}""")
        assertFalse(parsed.ok)
        assertTrue(parsed.sessions.isEmpty())
        assertNotNull(parsed.problems.firstOrNull())
    }

    @Test
    fun `a bad start time names its entry`() {
        val parsed = StudyPlan.parse(plan(once(start = "25:99")))
        assertFalse(parsed.ok)
        assertEquals(1, parsed.problems.first().index)
    }

    @Test
    fun `studying apps outside the allow list are refused`() {
        val entry = """
            {"name": "ن", "subject": "ن", "pdf_path": "ن.pdf", "start_time": "10:00",
             "duration_seconds": 1800, "recurrence": "ONCE", "one_time_date": "2026-12-21",
             "allowed_apps": ["a.exe"], "counted_apps": ["b.exe"]}
        """.trimIndent()
        val parsed = StudyPlan.parse(plan(entry))
        assertFalse(parsed.ok)
        assertTrue(parsed.problems.first().reasonEn.contains("b.exe"))
    }

    @Test
    fun `a duration outside a minute to a day is refused`() {
        assertFalse(StudyPlan.parse(plan(once(duration = 30))).ok)
        assertFalse(StudyPlan.parse(plan(once(duration = 90000))).ok)
    }

    @Test
    fun `an excluded day is dropped and counted`() {
        val parsed = StudyPlan.parse(
            plan(once(date = "2026-12-25"), extraTop = """"excluded_dates": ["2026-12-25"],""")
        )
        assertTrue(parsed.ok)
        assertTrue(parsed.sessions.isEmpty())
        assertTrue(parsed.overlaps.any { it.contains("excluded") })
    }

    @Test
    fun `two sittings sharing a minute are reported, not refused`() {
        val parsed = StudyPlan.parse(
            plan(once(subject = "أ", start = "10:00"), once(subject = "ب", start = "10:30"))
        )
        assertTrue(parsed.ok)
        assertEquals(2, parsed.sessions.size)
        assertEquals(1, parsed.overlaps.size)
    }

    @Test
    fun `an empty file says so instead of throwing`() {
        val parsed = StudyPlan.parse("   ")
        assertFalse(parsed.ok)
        assertTrue(parsed.problems.isNotEmpty())
    }
}
