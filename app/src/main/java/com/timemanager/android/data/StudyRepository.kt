package com.timemanager.android.data

import androidx.room.withTransaction
import com.timemanager.android.data.entity.PdfDocumentEntity
import com.timemanager.android.data.entity.SettingEntity
import com.timemanager.android.data.entity.StudyRunEntity
import com.timemanager.android.data.entity.StudySessionEntity
import com.timemanager.android.data.entity.SubjectBookEntity
import com.timemanager.android.domain.PlanProblem
import com.timemanager.android.domain.PlannedSession
import com.timemanager.android.domain.Recurrence
import com.timemanager.android.domain.SessionStatus
import com.timemanager.android.domain.StudyClock
import com.timemanager.android.domain.StudyPlan
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** What one import of a plan file did. */
data class StudyImportOutcome(
    val total: Int,
    val imported: Int,
    val duplicates: Int,
    val problems: List<PlanProblem>,
    val overlaps: List<String>,
    val linkedBooks: Int,
    val sourceName: String?
) {
    val ok: Boolean get() = problems.isEmpty()
}

/** One sitting as the study screen shows it: the plan, the run, the book. */
data class StudyRow(
    val session: StudySessionEntity,
    val status: SessionStatus,
    val run: StudyRunEntity?,
    val book: PdfDocumentEntity?,
    val studiedSeconds: Int
) {
    val plannedSeconds: Int get() = run?.plannedSeconds ?: session.durationSeconds
}

data class StudyDay(
    val day: String,
    val rows: List<StudyRow>,
    val plannedSeconds: Int,
    val studiedSeconds: Int,
    val finishedCount: Int
) {
    val isEmpty: Boolean get() = rows.isEmpty()
}

/** One finished run, for the history list. */
data class StudyHistoryRow(
    val day: String,
    val subject: String,
    val name: String,
    val studiedSeconds: Int,
    val plannedSeconds: Int,
    val outcome: String,
    val note: String?
)

private const val EXCLUDED_DATES_KEY = "study_excluded_dates"

/** True when this sitting falls on [day]. A weekly one repeats until its end date. */
fun StudySessionEntity.fallsOn(day: LocalDate): Boolean {
    val first = runCatching { LocalDate.parse(date) }.getOrNull() ?: return false
    if (day.isBefore(first)) return false
    if (recurrence == Recurrence.ONCE) return day == first
    val last = endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if (last != null && day.isAfter(last)) return false
    return weekdays.split(",").mapNotNull { it.trim().toIntOrNull() }.contains(day.dayOfWeek.value)
}

// ---------------------------------------------------------------- importing
/**
 * Read a plan file and write the sittings it carries.
 *
 * Nothing is written when any entry is unreadable, so a typo names the entry
 * instead of leaving a half-imported plan he will then trust. Re-importing the
 * same file adds nothing: [StudySessionEntity.planKey] is unique.
 */
suspend fun AppRepository.importStudyPlan(text: String, sourceName: String?): StudyImportOutcome {
    val parsed = StudyPlan.parse(text)
    if (parsed.problems.isNotEmpty()) {
        return StudyImportOutcome(
            total = parsed.sessions.size + parsed.problems.size,
            imported = 0,
            duplicates = 0,
            problems = parsed.problems,
            overlaps = parsed.overlaps,
            linkedBooks = 0,
            sourceName = sourceName
        )
    }
    val nowIso = Instant.now().toString()
    val rows = parsed.sessions.map { it.toEntity(sourceName, nowIso) }
    val inserted = db.withTransaction { db.studyDao().insertSessions(rows) }
    val imported = inserted.count { it != -1L }

    if (parsed.excludedDates.isNotEmpty()) {
        db.settingsDao().set(
            SettingEntity(EXCLUDED_DATES_KEY, Json.encodeToString(parsed.excludedDates), nowIso)
        )
    }

    val linked = linkBooksByFileName()
    return StudyImportOutcome(
        total = parsed.sessions.size,
        imported = imported,
        duplicates = parsed.sessions.size - imported,
        problems = emptyList(),
        overlaps = parsed.overlaps,
        linkedBooks = linked,
        sourceName = sourceName
    )
}

/**
 * Point each subject at a PDF already in the library when the plan's own file
 * name matches one. Nothing is guessed past an exact name: opening the wrong
 * book silently is worse than asking once.
 */
private suspend fun AppRepository.linkBooksByFileName(): Int {
    val pdfs = db.pdfDao().listAll()
    if (pdfs.isEmpty()) return 0
    val existing = db.studyDao().allBooks().associateBy { it.subject }
    val subjects = db.studyDao().subjects()
    var linked = 0
    val nowIso = Instant.now().toString()
    for (subject in subjects) {
        if (existing[subject]?.pdfId != null) continue
        val wanted = db.studyDao().enabledSessions()
            .firstOrNull { it.subject == subject }?.pdfPath?.trim()?.lowercase()
            ?: continue
        val match = pdfs.firstOrNull { it.displayName.trim().lowercase() == wanted } ?: continue
        db.studyDao().upsertBook(
            SubjectBookEntity(subject = subject, pdfId = match.id, updatedAt = nowIso)
        )
        linked++
    }
    return linked
}

private fun PlannedSession.toEntity(
    sourceName: String?,
    importedAt: String
) = StudySessionEntity(
    planKey = planKey,
    name = name,
    subject = subject,
    pdfPath = pdfPath,
    date = date,
    startTime = startTime,
    durationSeconds = durationSeconds,
    recurrence = recurrence,
    weekdays = weekdays.joinToString(","),
    endDate = endDate,
    allowedApps = Json.encodeToString(allowedApps),
    allowedDomains = Json.encodeToString(allowedDomains),
    enabled = if (enabled) 1 else 0,
    sourceFile = sourceName,
    importedAt = importedAt
)

// ------------------------------------------------------------------- reading
suspend fun AppRepository.studyExcludedDates(): Set<String> {
    val raw = db.settingsDao().get(EXCLUDED_DATES_KEY) ?: return emptySet()
    return runCatching { Json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList()).toSet()
}

suspend fun AppRepository.studySessionsFor(day: LocalDate): List<StudySessionEntity> {
    if (studyExcludedDates().contains(day.toString())) return emptyList()
    return db.studyDao().enabledSessions().filter { it.fallsOn(day) }
}

suspend fun AppRepository.studyDay(day: LocalDate, now: ZonedDateTime = ZonedDateTime.now()): StudyDay {
    val sessions = studySessionsFor(day)
    val books = db.studyDao().allBooks().associateBy { it.subject }
    val pdfs = db.pdfDao().listAll().associateBy { it.id }
    val isToday = day == now.toLocalDate()
    val minutesNow = if (isToday) now.hour * 60 + now.minute else 24 * 60
    val wall = System.currentTimeMillis()

    val rows = sessions.map { session ->
        val run = db.studyDao().runFor(session.id, day.toString())
        val bookRow = books[session.subject]
        val book = bookRow?.pdfId?.let { pdfs[it] }
        val studied = run?.let {
            StudyClock.studiedSeconds(
                it.accumulatedSeconds, it.segmentStartedAt, it.plannedSeconds, wall
            )
        } ?: 0
        StudyRow(
            session = session,
            status = StudyClock.status(
                startMinuteOfDay = StudyPlan.minutesOf(session.startTime) ?: 0,
                durationSeconds = session.durationSeconds,
                minutesNow = minutesNow,
                runOutcome = run?.outcome
            ),
            run = run,
            book = book,
            studiedSeconds = studied
        )
    }

    return StudyDay(
        day = day.toString(),
        rows = rows,
        plannedSeconds = rows.sumOf { it.plannedSeconds },
        studiedSeconds = rows.sumOf { it.studiedSeconds },
        finishedCount = rows.count {
            it.status == SessionStatus.DONE || it.status == SessionStatus.PARTIAL
        }
    )
}

suspend fun AppRepository.studySubjectsWithBooks(): List<Pair<String, SubjectBookEntity?>> {
    val books = db.studyDao().allBooks().associateBy { it.subject }
    return db.studyDao().subjects().map { it to books[it] }
}

suspend fun AppRepository.studyHistory(limit: Int = 12): List<StudyHistoryRow> {
    val runs = db.studyDao().recentFinishedRuns(limit)
    if (runs.isEmpty()) return emptyList()
    val sessions = db.studyDao().allSessions().associateBy { it.id }
    return runs.mapNotNull { run ->
        val session = sessions[run.sessionId] ?: return@mapNotNull null
        StudyHistoryRow(
            day = run.day,
            subject = session.subject,
            name = session.name,
            studiedSeconds = run.accumulatedSeconds,
            plannedSeconds = run.plannedSeconds,
            outcome = run.outcome,
            note = run.note
        )
    }
}

// --------------------------------------------------------------------- runs
suspend fun AppRepository.startStudyRun(session: StudySessionEntity, day: LocalDate): Long {
    val now = System.currentTimeMillis()
    return db.withTransaction {
        db.studyDao().openRun()?.let { open ->
            closeRunRow(open, now, StudyClock.OUTCOME_PARTIAL, open.note)
        }
        db.studyDao().insertRun(
            StudyRunEntity(
                sessionId = session.id,
                day = day.toString(),
                startedAt = now,
                plannedSeconds = session.durationSeconds,
                accumulatedSeconds = 0,
                segmentStartedAt = now,
                outcome = StudyClock.OUTCOME_RUNNING,
                updatedAt = now
            )
        )
    }
}

suspend fun AppRepository.pauseStudyRun(run: StudyRunEntity) {
    val now = System.currentTimeMillis()
    val accumulated = StudyClock.studiedSeconds(
        run.accumulatedSeconds, run.segmentStartedAt, run.plannedSeconds, now
    )
    db.studyDao().updateRun(
        run.copy(accumulatedSeconds = accumulated, segmentStartedAt = null, updatedAt = now)
    )
}

suspend fun AppRepository.resumeStudyRun(run: StudyRunEntity) {
    val now = System.currentTimeMillis()
    db.studyDao().updateRun(run.copy(segmentStartedAt = now, updatedAt = now))
}

suspend fun AppRepository.finishStudyRun(
    run: StudyRunEntity,
    outcome: String,
    note: String?
) {
    val now = System.currentTimeMillis()
    closeRunRow(run, now, outcome, note)
}

suspend fun AppRepository.skipStudySession(session: StudySessionEntity, day: LocalDate) {
    val now = System.currentTimeMillis()
    db.studyDao().insertRun(
        StudyRunEntity(
            sessionId = session.id,
            day = day.toString(),
            startedAt = now,
            endedAt = now,
            plannedSeconds = session.durationSeconds,
            accumulatedSeconds = 0,
            segmentStartedAt = null,
            outcome = StudyClock.OUTCOME_SKIPPED,
            updatedAt = now
        )
    )
}

suspend fun AppRepository.openStudyRun(): StudyRunEntity? = db.studyDao().openRun()

suspend fun AppRepository.studyRun(id: Long): StudyRunEntity? = db.studyDao().runById(id)

suspend fun AppRepository.studySession(id: Long): StudySessionEntity? = db.studyDao().sessionById(id)

private suspend fun AppRepository.closeRunRow(
    run: StudyRunEntity,
    now: Long,
    outcome: String,
    note: String?
) {
    val accumulated = StudyClock.studiedSeconds(
        run.accumulatedSeconds, run.segmentStartedAt, run.plannedSeconds, now
    )
    db.studyDao().updateRun(
        run.copy(
            accumulatedSeconds = accumulated,
            segmentStartedAt = null,
            endedAt = now,
            outcome = outcome,
            note = note ?: run.note,
            updatedAt = now
        )
    )
}

// -------------------------------------------------------------------- books
suspend fun AppRepository.setSubjectBook(subject: String, pdfId: Long?) {
    val now = Instant.now().toString()
    if (pdfId == null) {
        db.studyDao().clearBook(subject)
        return
    }
    db.studyDao().upsertBook(
        SubjectBookEntity(subject = subject, pdfId = pdfId, updatedAt = now)
    )
}

suspend fun AppRepository.clearStudyPlan() {
    db.withTransaction {
        db.studyDao().deleteAllSessions()
        db.settingsDao().delete(EXCLUDED_DATES_KEY)
    }
}

/** The book a subject points at, with the page he last reached. */
suspend fun AppRepository.studyBookFor(subject: String) = db.studyDao().bookFor(subject)

suspend fun AppRepository.pdfById(id: Long) = db.pdfDao().getById(id)

/** Remember where he stopped in a book, so the next sitting opens there. */
suspend fun AppRepository.setPdfPage(pdfId: Long, page: Int) {
    val doc = db.pdfDao().getById(pdfId) ?: return
    if (doc.lastPage == page) return
    db.pdfDao().updatePage(pdfId, page)
}
