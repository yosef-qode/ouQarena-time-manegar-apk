package com.timemanager.android.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Port of app/core/scheduling/schedule_import.py — a weekly timetable written
 * once in a file and applied to the rules it names.
 *
 * JSON, one entry per rule:
 * ```
 * {"version": 1,
 *  "rules": {"Instagram": {"days": ["MON","WED"], "windows": [["08:00","12:00"]]},
 *            "YouTube":   {"days": "EVERYDAY", "windows": []}}}
 * ```
 * JSON, a single schedule (applies to every rule):
 * ```
 * {"days": "WEEKDAYS", "windows": [["08:00","10:00"], ["16:00","18:00"]]}
 * ```
 * CSV, one row per window (`rule` may be `*` for every rule):
 * ```
 * rule,day,start,end
 * Instagram,MON,08:00,12:00
 * YouTube,WED,18:00,22:00
 * ```
 *
 * Days accept MON..SUN, WEEKDAYS, WEEKENDS, EVERYDAY, a comma list or the
 * Arabic day names; times are 24h HH:MM and may cross midnight. Everything is
 * validated by the same [Schedule] the engine runs.
 */
object ScheduleImport {

    const val ALL_RULES = "*"

    private val DAY_ALIASES: Map<String, DayOfWeek> = mapOf(
        "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY,
        "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
        "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
        // Arabic day names, as typed on an Arabic keyboard.
        "الاثنين" to DayOfWeek.MONDAY, "الإثنين" to DayOfWeek.MONDAY, "الاتنين" to DayOfWeek.MONDAY,
        "الثلاثاء" to DayOfWeek.TUESDAY,
        "الأربعاء" to DayOfWeek.WEDNESDAY, "الاربعاء" to DayOfWeek.WEDNESDAY,
        "الخميس" to DayOfWeek.THURSDAY,
        "الجمعة" to DayOfWeek.FRIDAY,
        "السبت" to DayOfWeek.SATURDAY,
        "الأحد" to DayOfWeek.SUNDAY, "الاحد" to DayOfWeek.SUNDAY
    )

    private val EVERY_DAY_WORDS = setOf(
        "everyday", "every day", "every_day", "all", "daily", "all days",
        "كل يوم", "يوميًا", "يوميا", "كل الأيام", "كل الايام"
    )
    private val WEEKDAY_WORDS = setOf(
        "weekdays", "weekday", "workdays", "mon-fri", "mon to fri",
        "أيام الأسبوع", "ايام الاسبوع", "أيام العمل", "ايام العمل"
    )
    private val WEEKEND_WORDS = setOf(
        "weekends", "weekend", "sat-sun", "sat to sun",
        "عطلة", "نهاية الأسبوع", "نهاية الاسبوع", "ويك اند"
    )

    private val RULE_COLUMNS = setOf(
        "rule", "rules", "name", "app", "rule name", "target",
        "القاعدة", "التطبيق", "الاسم", "اسم القاعدة"
    )
    private val DAY_COLUMNS = setOf("day", "days", "weekday", "اليوم", "الأيام", "الايام")
    private val START_COLUMNS = setOf("start", "from", "start time", "بداية", "من", "وقت البداية")
    private val END_COLUMNS = setOf("end", "to", "end time", "نهاية", "إلى", "الى", "وقت النهاية")

    private val WEEKDAYS = setOf(
        DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
    )

    /** Parse a JSON or CSV schedule file into `rule key -> schedule` (null = always active). */
    fun parse(text: String, fileName: String = ""): Map<String, Schedule?> {
        val cleaned = text.removePrefix("\uFEFF")
        val trimmed = cleaned.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("The file is empty.")
        return when {
            trimmed.startsWith("{") || trimmed.startsWith("[") -> parseJson(trimmed)
            fileName.lowercase().endsWith(".json") ->
                throw IllegalArgumentException("The JSON file must start with { or [.")
            else -> parseCsv(cleaned)
        }
    }

    /** Match the file's rule keys against real rules (no writes). */
    fun plan(rules: List<Rule>, schedules: Map<String, Schedule?>): ScheduleImportPlan {
        if (schedules.isEmpty()) throw IllegalArgumentException("The file has no schedule entries.")
        if (schedules.containsKey(ALL_RULES)) {
            val schedule = schedules[ALL_RULES]
            return ScheduleImportPlan(rules.map { it to schedule }, emptyList(), everyRule = true)
        }
        val updates = mutableListOf<Pair<Rule, Schedule?>>()
        val unmatched = mutableListOf<String>()
        for ((key, schedule) in schedules) {
            val rule = findRule(rules, key)
            if (rule == null) unmatched.add(key) else updates.add(rule to schedule)
        }
        return ScheduleImportPlan(updates, unmatched, everyRule = false)
    }

    /** Find the rule a file key names: by name, then target, domain or package. */
    fun findRule(rules: List<Rule>, key: String): Rule? {
        val wanted = normalize(key)
        if (wanted.isEmpty()) return null
        rules.firstOrNull { normalize(it.name) == wanted }?.let { return it }
        return rules.firstOrNull { rule ->
            val candidates = listOfNotNull(rule.target, rule.domain, rule.packageName, rule.executable) +
                rule.extraPackages + rule.extraExecutables
            candidates.any { normalize(it) == wanted }
        }
    }

    /** Plain-text summary, for previews and result messages. */
    fun describe(schedule: Schedule?): String {
        if (schedule == null) return "always"
        val days = schedule.days
        val dayText = when {
            days == null || days.size == 7 -> "every day"
            days == WEEKDAYS -> "Mon-Fri"
            days == setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "Sat-Sun"
            else -> days.sortedBy { it.value }.joinToString(",") { it.name.take(3) }
        }
        val spans = schedule.windows.joinToString(", ") { (start, end) ->
            "%02d:%02d-%02d:%02d".format(start.hour, start.minute, end.hour, end.minute)
        }
        return "$dayText $spans".trim()
    }

    // ------------------------------------------------------------------ JSON
    private fun parseJson(text: String): Map<String, Schedule?> {
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON: ${e.message}")
        }
        if (element is JsonArray) {
            val rows = element.mapIndexed { index, row -> rowToMap(row, index + 1) }
            return groupRows(rows)
        }
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("Expected a JSON object.")
        val entries: Map<String, JsonElement?> = when {
            obj["rules"] is JsonObject -> (obj["rules"] as JsonObject).mapValues { it.value }
            obj.containsKey("schedule") -> mapOf(ALL_RULES to obj["schedule"])
            obj.containsKey("days") || obj.containsKey("windows") -> mapOf(ALL_RULES to obj)
            else -> throw IllegalArgumentException(
                "Expected {\"rules\": {name: schedule}} or a schedule with \"days\"/\"windows\"."
            )
        }
        val result = mutableMapOf<String, Schedule?>()
        for ((rawKey, payload) in entries) {
            val name = rawKey.trim()
            if (name.isEmpty()) throw IllegalArgumentException("A rule name in the file is empty.")
            result[name] = parsePayload(name, payload)
        }
        if (result.isEmpty()) throw IllegalArgumentException("The file has no schedule entries.")
        return result
    }

    private fun parsePayload(name: String, payload: JsonElement?): Schedule? {
        if (payload == null || payload is JsonNull) return null
        val obj = when (payload) {
            is JsonArray -> JsonObject(mapOf("windows" to payload))
            is JsonObject -> payload
            is JsonPrimitive ->
                if (payload.content.isBlank()) return null
                else throw IllegalArgumentException("$name: expected an object with days/windows.")
            else -> throw IllegalArgumentException("$name: expected an object with days/windows.")
        }
        val coerced = coerceDays(obj, name)
        val schedule = try {
            Schedule.parseJsonObject(coerced)
        } catch (e: Exception) {
            throw IllegalArgumentException("$name: ${e.message}")
        }
        return normalize(schedule)
    }

    /** Turn `"days": "MON,WED"` into the array form [Schedule.parseJsonObject] expects. */
    private fun coerceDays(obj: JsonObject, name: String): JsonObject {
        val raw = obj["days"] as? JsonPrimitive ?: return obj
        if (!raw.isString) return obj
        val value = raw.content.trim()
        val lowered = value.lowercase()
        if (lowered in setOf("everyday", "every_day", "all", "weekdays", "weekends")) return obj
        val (days, every) = daysFromText(value, name)
        val daysJson: JsonElement = if (every) {
            JsonPrimitive("EVERYDAY")
        } else {
            JsonArray(days.sortedBy { it.value }.map { JsonPrimitive(it.name.take(3)) })
        }
        return JsonObject(obj.toMutableMap().apply { put("days", daysJson) })
    }

    // ------------------------------------------------------------------- CSV
    private fun parseCsv(text: String): Map<String, Schedule?> {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) throw IllegalArgumentException("The file is empty.")
        val header = lines.first()
        val delimiter = listOf(',', ';', '\t').maxByOrNull { candidate -> header.count { it == candidate } } ?: ','
        val headerCells = splitRow(header, delimiter).map { it.trim().lowercase() }
        fun column(aliases: Set<String>): Int? = headerCells.indexOfFirst { it in aliases }.takeIf { it >= 0 }

        val ruleColumn = column(RULE_COLUMNS)
        val dayColumn = column(DAY_COLUMNS)
        val startColumn = column(START_COLUMNS)
        val endColumn = column(END_COLUMNS)
        if (dayColumn == null && startColumn == null && endColumn == null) {
            throw IllegalArgumentException(
                "No usable columns found. The first row needs headers such as rule,day,start,end."
            )
        }
        val rows = mutableListOf<Map<String, String>>()
        lines.drop(1).forEachIndexed { index, line ->
            val cells = splitRow(line, delimiter)
            fun cell(column: Int?): String =
                column?.let { cells.getOrNull(it)?.trim()?.trim('"') ?: "" } ?: ""
            rows.add(
                mapOf(
                    "rule" to cell(ruleColumn),
                    "day" to cell(dayColumn),
                    "start" to cell(startColumn),
                    "end" to cell(endColumn),
                    "line" to (index + 2).toString()
                )
            )
        }
        if (rows.isEmpty()) throw IllegalArgumentException("The file has a header but no rows.")
        return groupRows(rows)
    }

    private fun splitRow(line: String, delimiter: Char): List<String> {
        val cells = mutableListOf<String>()
        val buffer = StringBuilder()
        var quoted = false
        for (character in line) {
            when {
                character == '"' -> quoted = !quoted
                character == delimiter && !quoted -> {
                    cells.add(buffer.toString())
                    buffer.clear()
                }
                else -> buffer.append(character)
            }
        }
        cells.add(buffer.toString())
        return cells
    }

    private fun rowToMap(element: JsonElement, line: Int): Map<String, String> {
        val obj = element as? JsonObject
            ?: throw IllegalArgumentException("Row $line is not an object.")
        fun pick(aliases: Set<String>): String {
            for ((key, value) in obj) {
                if (key.trim().lowercase() !in aliases) continue
                val text = (value as? JsonPrimitive)?.content ?: continue
                if (text.isNotBlank()) return text
            }
            return ""
        }
        return mapOf(
            "rule" to pick(RULE_COLUMNS),
            "day" to pick(DAY_COLUMNS),
            "start" to pick(START_COLUMNS),
            "end" to pick(END_COLUMNS),
            "line" to line.toString()
        )
    }

    /** Fold (rule, day, start, end) rows into one schedule per rule key. */
    private fun groupRows(rows: List<Map<String, String>>): Map<String, Schedule?> {
        class Bucket {
            val days = mutableSetOf<DayOfWeek>()
            var every = false
            val windows = mutableListOf<Pair<LocalTime, LocalTime>>()
        }

        val groups = linkedMapOf<String, Bucket>()
        for (row in rows) {
            val line = row["line"] ?: "?"
            val key = row["rule"]?.trim().orEmpty().ifEmpty { ALL_RULES }
            val dayText = row["day"]?.trim().orEmpty()
            val startText = row["start"]?.trim().orEmpty()
            val endText = row["end"]?.trim().orEmpty()

            val bucket = groups.getOrPut(key) { Bucket() }
            if (dayText.isNotEmpty()) {
                val (days, every) = daysFromText(dayText, "$key (row $line)")
                if (every) bucket.every = true
                bucket.days.addAll(days)
            }
            if (startText.isNotEmpty() != endText.isNotEmpty()) {
                throw IllegalArgumentException(
                    "$key (row $line): give both start and end, or leave both empty."
                )
            }
            if (startText.isNotEmpty() && endText.isNotEmpty()) {
                val start = parseTime(startText, "$key (row $line)")
                val end = parseTime(endText, "$key (row $line)")
                if (start == end) throw IllegalArgumentException("$key (row $line): empty window.")
                bucket.windows.add(start to end)
            }
        }

        val result = linkedMapOf<String, Schedule?>()
        for ((key, bucket) in groups) {
            val days: Set<DayOfWeek>? = when {
                bucket.every -> null
                bucket.days.isEmpty() -> null
                else -> bucket.days.toSet()
            }
            result[key] = normalize(Schedule(days = days, windows = bucket.windows.toList()))
        }
        return result
    }

    // --------------------------------------------------------------- helpers
    private fun daysFromText(text: String, where: String = ""): Pair<Set<DayOfWeek>, Boolean> {
        val lowered = text.trim().lowercase()
        if (lowered in EVERY_DAY_WORDS) return emptySet<DayOfWeek>() to true
        if (lowered in WEEKDAY_WORDS) return WEEKDAYS to false
        if (lowered in WEEKEND_WORDS) return setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) to false

        val days = mutableSetOf<DayOfWeek>()
        for (chunk in text.replace("|", ",").replace("/", ",").split(",")) {
            val token = chunk.trim()
            if (token.isEmpty()) continue
            val loweredToken = token.lowercase()
            when {
                loweredToken in EVERY_DAY_WORDS -> return emptySet<DayOfWeek>() to true
                loweredToken in WEEKDAY_WORDS -> days.addAll(WEEKDAYS)
                loweredToken in WEEKEND_WORDS -> days.addAll(listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
                else -> {
                    val day = DAY_ALIASES[loweredToken]
                        ?: throw IllegalArgumentException(
                            "$where: unknown day '$token' (use MON..SUN, WEEKDAYS, WEEKENDS or EVERYDAY)."
                        )
                    days.add(day)
                }
            }
        }
        return days to false
    }

    private fun parseTime(text: String, where: String): LocalTime {
        val parts = text.trim().split(":")
        if (parts.size != 2) throw IllegalArgumentException("$where: invalid time '$text', expected HH:MM.")
        val hour = parts[0].toIntOrNull()
        val minute = parts[1].toIntOrNull()
        if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) {
            throw IllegalArgumentException("$where: invalid time '$text', expected HH:MM.")
        }
        return LocalTime.of(hour, minute)
    }

    /** A schedule that covers everything is the same as no schedule. */
    private fun normalize(schedule: Schedule?): Schedule? =
        if (schedule != null && schedule.days == null && schedule.windows.isEmpty()) null else schedule

    private fun normalize(value: String?): String =
        (value ?: "").trim().lowercase().removeSuffix(".exe")
}

/** What an import would change, computed before anything is written. */
data class ScheduleImportPlan(
    val updates: List<Pair<Rule, Schedule?>>,
    val unmatched: List<String> = emptyList(),
    val everyRule: Boolean = false
) {
    val count: Int get() = updates.size
}

/** Result of restoring a backup file. */
data class RestoreOutcome(val rules: Int, val dailyRows: Int)
