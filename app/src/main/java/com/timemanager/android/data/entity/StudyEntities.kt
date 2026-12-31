package com.timemanager.android.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One dated sitting imported from a study plan.
 *
 * [planKey] is a digest of the entry's own fields, unique per row: importing
 * the same plan file twice adds nothing the second time, which is what makes
 * "import again after an edit" safe.
 */
@Entity(
    tableName = "study_sessions",
    indices = [
        Index(value = ["planKey"], unique = true),
        Index("date"),
        Index("subject")
    ]
)
data class StudySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val planKey: String,
    val name: String,
    val subject: String,
    /** The plan's own file name, e.g. "المنطق.pdf". A name, not a path. */
    val pdfPath: String,
    /** First date: the date itself for ONCE, the first allowed day for WEEKLY. */
    val date: String,
    val startTime: String,
    val durationSeconds: Int,
    val recurrence: String,
    /** ISO weekdays, Monday = 1, comma separated. Empty for ONCE. */
    val weekdays: String,
    val endDate: String? = null,
    val allowedApps: String = "[]",
    val allowedDomains: String = "[]",
    val enabled: Int = 1,
    val sourceFile: String? = null,
    val importedAt: String
)

/** The book he pointed at a subject. One per subject, and only one. */
@Entity(tableName = "subject_books")
data class SubjectBookEntity(
    @PrimaryKey val subject: String,
    val pdfId: Long? = null,
    val updatedAt: String
)

/**
 * What actually happened in one sitting on one day.
 *
 * A run is a sum of segments: [accumulatedSeconds] counts the segments that
 * already ended, and [segmentStartedAt] is the one still running (null while
 * paused). Storing the segment start rather than ticking a counter is what
 * makes the clock survive the app being closed or the phone sleeping.
 */
@Entity(
    tableName = "study_runs",
    indices = [Index("sessionId"), Index("day"), Index("outcome")]
)
data class StudyRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val day: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val plannedSeconds: Int,
    val accumulatedSeconds: Int = 0,
    val segmentStartedAt: Long? = null,
    val outcome: String = "RUNNING",
    val note: String? = null,
    val updatedAt: Long
)
