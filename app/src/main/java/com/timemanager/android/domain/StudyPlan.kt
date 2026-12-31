package com.timemanager.android.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.security.MessageDigest
import java.time.LocalDate

/**
 * The dated study plan the desktop app imports (`instinct-study-plan/1`).
 *
 * One entry is one real sitting: a date, a start time, a length, a subject and
 * the book that belongs to it. Nothing here touches Android, so the importer,
 * the screens and the JVM tests all read the same rules.
 *
 * The whole document is read and checked before a single row is written, which
 * is the promise the weekly schedule importer already makes: a typo names the
 * entry instead of half-importing a plan he will then trust.
 */
object StudyPlanFormat {
    const val ID = "instinct-study-plan/1"
}

/** Recurrences the desktop format knows. Anything else is refused. */
object Recurrence {
    const val ONCE = "ONCE"
    const val WEEKLY = "WEEKLY"
}

data class PlannedSession(
    val planKey: String,
    val name: String,
    val subject: String,
    val pdfPath: String,
    /** First date this sitting may fall on: the date itself for ONCE. */
    val date: String,
    /** Local wall clock, `HH:MM`. */
    val startTime: String,
    val durationSeconds: Int,
    val recurrence: String,
    /** ISO weekdays, Monday = 1. Empty for ONCE. */
    val weekdays: List<Int>,
    val endDate: String?,
    val allowedApps: List<String>,
    val allowedDomains: List<String>,
    val enabled: Boolean
) {
    val start: java.time.LocalTime get() = java.time.LocalTime.parse(startTime)
    val startMinute: Int get() = start.hour * 60 + start.minute
    val endMinute: Int get() = startMinute + durationSeconds / 60

    /** True when this sitting falls on [day] (a weekly one repeats). */
    fun fallsOn(day: LocalDate): Boolean {
        val first = runCatching { LocalDate.parse(date) }.getOrNull() ?: return false
        if (day.isBefore(first)) return false
        if (recurrence == Recurrence.ONCE) return day == first
        val last = endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (last != null && day.isAfter(last)) return false
        return weekdays.contains(day.dayOfWeek.value)
    }
}

/** One thing the importer could not read. Both languages, because the screen is either. */
data class PlanProblem(
    val index: Int,
    val name: String,
    val reasonEn: String,
    val reasonAr: String
) {
    fun reason(arabic: Boolean): String = if (arabic) reasonAr else reasonEn
}

data class ParsedPlan(
    val sessions: List<PlannedSession> = emptyList(),
    val problems: List<PlanProblem> = emptyList(),
    val excludedDates: List<String> = emptyList(),
    /** Readable, but two sittings share a minute on the same day. */
    val overlaps: List<String> = emptyList()
) {
    val ok: Boolean get() = problems.isEmpty()
}

object StudyPlan {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private class Refused(val en: String, val ar: String) : Exception(en)

    fun parse(text: String): ParsedPlan {
        if (text.isBlank()) {
            return ParsedPlan(problems = listOf(documentProblem(
                "The file is empty.", "الملف فاضي."
            )))
        }
        val root = try {
            json.parseToJsonElement(text.trimStart('\uFEFF'))
        } catch (e: Exception) {
            return ParsedPlan(problems = listOf(documentProblem(
                "This is not valid JSON: ${e.message}",
                "الملف مش JSON صحيح: ${e.message}"
            )))
        }
        val obj = root as? JsonObject ?: return ParsedPlan(problems = listOf(documentProblem(
            "The file must contain one JSON object.", "الملف لازم يكون كائن JSON واحد."
        )))

        val format = obj.string("format")
        if (format != StudyPlanFormat.ID) {
            return ParsedPlan(problems = listOf(documentProblem(
                "This is not a study plan: expected format \"${StudyPlanFormat.ID}\"" +
                    if (format == null) "." else ", found \"$format\".",
                "ده مش ملف خطة مذاكرة: المفروض \"${StudyPlanFormat.ID}\"" +
                    if (format == null) "." else "، والموجود \"$format\"."
            )))
        }

        val entries = obj["sessions"] as? JsonArray
            ?: return ParsedPlan(problems = listOf(documentProblem(
                "The file has no \"sessions\" list.", "الملف مفيهوش قائمة \"sessions\"."
            )))
        if (entries.isEmpty()) {
            return ParsedPlan(problems = listOf(documentProblem(
                "The plan has no sessions.", "الخطة مفيهاش جلسات."
            )))
        }

        val excluded = (obj["excluded_dates"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

        val sessions = mutableListOf<PlannedSession>()
        val problems = mutableListOf<PlanProblem>()
        entries.forEachIndexed { position, element ->
            val index = position + 1
            val entry = element as? JsonObject
            val rawName = (element as? JsonObject)?.string("name").orEmpty()
            if (entry == null) {
                problems += PlanProblem(index, rawName,
                    "This entry is not a JSON object.", "الإدخال ده مش كائن JSON.")
                return@forEachIndexed
            }
            try {
                sessions += readEntry(entry)
            } catch (refused: Refused) {
                problems += PlanProblem(index, rawName, refused.en, refused.ar)
            }
        }

        // A plan day the file says is off: skipped, and said so, not a failure.
        val kept = sessions.filterNot { excluded.contains(it.date) }
        val excludedCount = sessions.size - kept.size
        val overlaps = findOverlaps(kept)

        return ParsedPlan(
            sessions = kept,
            problems = problems,
            excludedDates = excluded,
            overlaps = if (excludedCount > 0) overlaps + listOf(
                "$excludedCount " + (if (excludedCount == 1) "entry falls on an excluded day and was skipped."
                else "entries fall on excluded days and were skipped.")
            ) else overlaps
        )
    }

    private fun readEntry(entry: JsonObject): PlannedSession {
        val name = entry.string("name")?.trim().orEmpty()
        val subject = entry.string("subject")?.trim().orEmpty()
        val pdfPath = entry.string("pdf_path")?.trim().orEmpty()
        val startTime = entry.string("start_time")?.trim().orEmpty()
        val recurrence = (entry.string("recurrence")?.trim()?.uppercase())
            ?: if (entry.string("one_time_date") != null) Recurrence.ONCE else Recurrence.WEEKLY

        if (name.isEmpty()) throw Refused("The entry has no name.", "الإدخال مالوش اسم.")
        if (name.length > 120) throw Refused("The name is longer than 120 characters.", "الاسم أطول من ١٢٠ حرف.")
        if (subject.isEmpty()) throw Refused("The entry has no subject.", "الإدخال مالوش مادة.")
        if (subject.length > 120) throw Refused("The subject is longer than 120 characters.", "اسم المادة أطول من ١٢٠ حرف.")
        if (pdfPath.isEmpty()) throw Refused("The entry does not name its PDF.", "الإدخال مش محدد ملف PDF.")
        if (!pdfPath.lowercase().endsWith(".pdf")) {
            throw Refused("The session file must be a PDF.", "ملف الجلسة لازم يكون PDF.")
        }
        if (!TIME_PATTERN.matches(startTime)) {
            throw Refused("Start time must be HH:MM.", "وقت البداية لازم يكون HH:MM.")
        }
        val normalisedStart = "%02d:%02d".format(
            startTime.substringBefore(":").toInt(),
            startTime.substringAfter(":").toInt()
        )
        val duration = entry.int("duration_seconds")
            ?: throw Refused("The entry has no duration.", "الإدخال مالوش مدة.")
        if (duration < 60 || duration > 24 * 3600) {
            throw Refused(
                "Duration must be between 1 minute and 24 hours.",
                "المدة لازم تكون بين دقيقة و٢٤ ساعة."
            )
        }

        val firstDate = entry.string("one_time_date")?.trim().orEmpty()
        val parsedFirst = runCatching { LocalDate.parse(firstDate) }.getOrNull()
            ?: throw Refused(
                "The entry needs a date as YYYY-MM-DD.",
                "الإدخال محتاج تاريخ بصيغة YYYY-MM-DD."
            )

        val weekdays = when (recurrence) {
            Recurrence.ONCE -> emptyList()
            Recurrence.WEEKLY -> {
                val raw = entry["weekdays"] as? JsonArray ?: throw Refused(
                    "A weekly entry needs weekdays 1-7 (Monday is 1).",
                    "الإدخال الأسبوعي محتاج أيام من ١ لـ٧ (الاتنين = ١)."
                )
                val days = raw.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.distinct().sorted()
                if (days.isEmpty() || days.any { it < 1 || it > 7 }) throw Refused(
                    "Weekdays must be numbers 1-7 (Monday is 1).",
                    "الأيام لازم تكون أرقام من ١ لـ٧ (الاتنين = ١)."
                )
                days
            }
            else -> throw Refused(
                "Recurrence must be ONCE or WEEKLY.",
                "التكرار لازم يكون ONCE أو WEEKLY."
            )
        }

        val endDate: String? = entry.string("end_date")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { LocalDate.parse(raw) }.getOrNull()?.toString() ?: throw Refused(
                "End date must be YYYY-MM-DD.",
                "تاريخ النهاية لازم يكون YYYY-MM-DD."
            )
        }

        val allowed = entry.stringList("allowed_apps")
        val counted = entry.stringList("counted_apps")
        val outside = counted.filterNot { allowed.contains(it) }
        if (outside.isNotEmpty()) throw Refused(
            "Studying apps must also be allowed: ${outside.joinToString(", ")}",
            "التطبيقات اللي بتتحسب لازم تكون مسموحة كمان: ${outside.joinToString(", ")}"
        )
        val allowedDomains = entry.stringList("allowed_domains")
        val countedDomains = entry.stringList("counted_domains")
        val outsideDomains = countedDomains.filterNot { allowedDomains.contains(it) }
        if (outsideDomains.isNotEmpty()) throw Refused(
            "Counted websites must also be allowed: ${outsideDomains.joinToString(", ")}",
            "المواقع اللي بتتحسب لازم تكون مسموحة كمان: ${outsideDomains.joinToString(", ")}"
        )

        val enabled = (entry["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true

        return PlannedSession(
            planKey = planKey(
                name, subject, pdfPath, parsedFirst.toString(), normalisedStart, duration, recurrence, weekdays
            ),
            name = name,
            subject = subject,
            pdfPath = pdfPath,
            date = parsedFirst.toString(),
            startTime = normalisedStart,
            durationSeconds = duration,
            recurrence = recurrence,
            weekdays = weekdays,
            endDate = endDate,
            allowedApps = allowed,
            allowedDomains = allowedDomains,
            enabled = enabled
        )
    }

    private fun findOverlaps(sessions: List<PlannedSession>): List<String> {
        val out = mutableListOf<String>()
        val once = sessions.filter { it.recurrence == Recurrence.ONCE }
        for (i in once.indices) {
            for (j in i + 1 until once.size) {
                val a = once[i]
                val b = once[j]
                if (a.date != b.date) continue
                if (a.startMinute < b.endMinute && b.startMinute < a.endMinute) {
                    out += "${a.date} ${a.startTime} ${a.subject} / ${b.startTime} ${b.subject}"
                }
            }
        }
        return out
    }

    /** Stable identity of a plan entry, so importing the same file twice adds nothing. */
    fun planKey(
        name: String,
        subject: String,
        pdfPath: String,
        date: String,
        startTime: String,
        durationSeconds: Int,
        recurrence: String,
        weekdays: List<Int>
    ): String {
        val material = listOf(
            name, subject, pdfPath, date, startTime,
            durationSeconds.toString(), recurrence, weekdays.joinToString(",")
        ).joinToString("\u0000")
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun documentProblem(en: String, ar: String) = PlanProblem(0, "", en, ar)

    private val TIME_PATTERN = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$")

    private fun JsonObject.string(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (!value.isString) return null
        return value.content
    }

    private fun JsonObject.int(key: String): Int? {
        val value = this[key] as? JsonPrimitive ?: return null
        return value.intOrNull
    }

    private fun JsonObject.stringList(key: String): List<String> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }.filter { it.isNotEmpty() }
    }

    /** Local wall-clock minutes for a stored `HH:MM`, or null when unreadable. */
    fun minutesOf(startTime: String): Int? {
        val parts = startTime.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }
}
