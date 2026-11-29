package com.timemanager.android

import com.timemanager.android.domain.Action
import com.timemanager.android.domain.Rule
import com.timemanager.android.domain.RuleType
import com.timemanager.android.domain.Schedule
import com.timemanager.android.domain.ScheduleImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.DayOfWeek

/** The import file formats are the feature's contract, so they are tested directly. */
class ScheduleImportTest {

    private val csv = """
        rule,day,start,end
        Instagram,MON,08:00,12:00
        Instagram,MON,16:00,18:00
        YouTube,WED,18:00,22:00
    """.trimIndent()

    private fun appRule(name: String, packageName: String = "com.example.app") = Rule(
        name = name,
        type = RuleType.APPLICATION,
        target = packageName,
        action = Action.BLOCK,
        packageName = packageName,
        dailyLimitSeconds = 3600
    )

    @Test
    fun csvGroupsRowsIntoOneSchedulePerRule() {
        val schedules = ScheduleImport.parse(csv, "study.csv")
        assertEquals(setOf("Instagram", "YouTube"), schedules.keys)
        val instagram = schedules["Instagram"]!!
        assertEquals(setOf(DayOfWeek.MONDAY), instagram.days)
        assertEquals(2, instagram.windows.size)
    }

    @Test
    fun csvAcceptsSemicolonsAndArabicDayNames() {
        val text = "name;days;from;to\nInstagram;السبت;09:00;13:00\n"
        val schedules = ScheduleImport.parse(text, "arabic.csv")
        assertEquals(setOf(DayOfWeek.SATURDAY), schedules["Instagram"]!!.days)
    }

    @Test
    fun csvEmptyTimesMeanTheWholeDay() {
        val schedules = ScheduleImport.parse("rule,day,start,end\nInstagram,SAT,,\n", "whole.csv")
        val schedule = schedules["Instagram"]!!
        assertTrue(schedule.windows.isEmpty())
        assertEquals(setOf(DayOfWeek.SATURDAY), schedule.days)
    }

    @Test
    fun csvStarAppliesToEveryRule() {
        val schedules = ScheduleImport.parse("rule,day,start,end\n*,WEEKDAYS,18:00,22:00\n", "all.csv")
        assertTrue(schedules.containsKey(ScheduleImport.ALL_RULES))
    }

    @Test
    fun jsonNamedRules() {
        val text = """{"version": 1, "rules": {
            "Instagram": {"days": ["MON", "WED"], "windows": [["08:00", "12:00"]]},
            "TikTok": {"days": "EVERYDAY", "windows": []}}}"""
        val schedules = ScheduleImport.parse(text, "timetable.json")
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), schedules["Instagram"]!!.days)
        assertNull(schedules["TikTok"])  // every day, all day == no schedule
    }

    @Test
    fun jsonSingleScheduleTargetsEveryRule() {
        val text = """{"days": "WEEKDAYS", "windows": [["08:00", "10:00"], ["16:00", "18:00"]]}"""
        val schedules = ScheduleImport.parse(text, "one.json")
        assertEquals(listOf(ScheduleImport.ALL_RULES), schedules.keys.toList())
        assertEquals(2, schedules[ScheduleImport.ALL_RULES]!!.windows.size)
    }

    @Test
    fun jsonSingleDayNameIsAccepted() {
        val schedules = ScheduleImport.parse("""{"days": "MON"}""", "one.json")
        assertEquals(setOf(DayOfWeek.MONDAY), schedules[ScheduleImport.ALL_RULES]!!.days)
    }

    @Test
    fun jsonRowsListMatchesTheCsvShape() {
        val text = """[{"rule": "Instagram", "day": "SAT", "start": "09:00", "end": "13:00"},
                       {"rule": "*", "days": "WEEKENDS", "start": "20:00", "end": "23:00"}]"""
        val schedules = ScheduleImport.parse(text, "rows.json")
        assertEquals(setOf(DayOfWeek.SATURDAY), schedules["Instagram"]!!.days)
        assertEquals(
            setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
            schedules[ScheduleImport.ALL_RULES]!!.days
        )
    }

    @Test
    fun badFilesSayWhatIsWrong() {
        assertFails("The file is empty") { ScheduleImport.parse("   ", "x.csv") }
        assertFails("unknown day") {
            ScheduleImport.parse("rule,day,start,end\nInstagram,FUNDAY,08:00,09:00\n", "x.csv")
        }
        assertFails("both start and end") {
            ScheduleImport.parse("rule,day,start,end\nInstagram,MON,08:00,\n", "x.csv")
        }
        assertFails("empty window") {
            ScheduleImport.parse("""{"days": "MON", "windows": [["08:00", "08:00"]]}""", "x.json")
        }
        assertFails("no schedule entries") { ScheduleImport.parse("""{"rules": {}}""", "x.json") }
        assertFails("Invalid JSON") { ScheduleImport.parse("""{"rules": {""", "x.json") }
    }

    @Test
    fun planMatchesByNamePackageAndReportsUnknownNames() {
        val rules = listOf(appRule("Instagram", "com.instagram.android"), appRule("Discord", "com.discord"))
        val schedules = ScheduleImport.parse(
            "rule,day,start,end\ninstagram,MON,08:00,12:00\ncom.discord,MON,20:00,22:00\nSteam,MON,20:00,22:00\n",
            "s.csv"
        )
        val plan = ScheduleImport.plan(rules, schedules)
        assertEquals(2, plan.count)
        assertEquals(listOf("Steam"), plan.unmatched)
        assertEquals(setOf("Instagram", "Discord"), plan.updates.map { it.first.name }.toSet())
    }

    @Test
    fun planStarCoversEveryRule() {
        val rules = listOf(appRule("Instagram"), appRule("Discord"))
        val schedules = ScheduleImport.parse("""{"days": "WEEKENDS"}""", "all.json")
        val plan = ScheduleImport.plan(rules, schedules)
        assertTrue(plan.everyRule)
        assertEquals(2, plan.count)
        assertEquals(0, ScheduleImport.plan(emptyList(), schedules).count)
    }

    @Test
    fun describeSummarisesASchedule() {
        val schedules = ScheduleImport.parse(csv, "study.csv")
        assertEquals("WED 18:00-22:00", ScheduleImport.describe(schedules["YouTube"]))
        assertEquals("always", ScheduleImport.describe(null))
        assertEquals(
            "Mon-Fri 08:00-10:00",
            ScheduleImport.describe(
                Schedule(
                    days = setOf(
                        DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                        DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
                    ),
                    windows = listOf(java.time.LocalTime.of(8, 0) to java.time.LocalTime.of(10, 0))
                )
            )
        )
    }

    @Test
    fun parsedScheduleIsActiveAtTheRightMoment() {
        val schedules = ScheduleImport.parse(csv, "study.csv")
        val instagram = schedules["Instagram"]!!
        // 2026-11-30 is a Monday.
        val mondayMorning = java.time.ZonedDateTime.of(
            2026, 11, 30, 9, 0, 0, 0, java.time.ZoneId.systemDefault()
        )
        val mondayAfternoonGap = mondayMorning.withHour(13)
        assertTrue(instagram.isActive(mondayMorning))
        assertFalse(instagram.isActive(mondayAfternoonGap))
    }

    private fun assertFails(fragment: String, block: () -> Unit) {
        try {
            block()
            fail("expected an IllegalArgumentException mentioning '$fragment'")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                "message was: ${e.message}",
                e.message!!.lowercase().contains(fragment.lowercase())
            )
        }
    }
}
