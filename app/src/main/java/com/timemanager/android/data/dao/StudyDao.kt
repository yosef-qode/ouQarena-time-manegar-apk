package com.timemanager.android.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.timemanager.android.data.entity.StudyRunEntity
import com.timemanager.android.data.entity.StudySessionEntity
import com.timemanager.android.data.entity.SubjectBookEntity

@Dao
interface StudyDao {

    // ---- planned sittings -------------------------------------------------
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSessions(rows: List<StudySessionEntity>): List<Long>

    @Query("SELECT * FROM study_sessions ORDER BY date, startTime")
    suspend fun allSessions(): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions WHERE enabled = 1 ORDER BY date, startTime")
    suspend fun enabledSessions(): List<StudySessionEntity>

    @Query("SELECT * FROM study_sessions WHERE id = :id")
    suspend fun sessionById(id: Long): StudySessionEntity?

    @Query("SELECT DISTINCT subject FROM study_sessions ORDER BY subject")
    suspend fun subjects(): List<String>

    @Query("SELECT COUNT(*) FROM study_sessions")
    suspend fun sessionCount(): Int

    @Query("DELETE FROM study_sessions")
    suspend fun deleteAllSessions()

    // ---- subject → book ----------------------------------------------------
    @Query("SELECT * FROM subject_books")
    suspend fun allBooks(): List<SubjectBookEntity>

    @Query("SELECT * FROM subject_books WHERE subject = :subject")
    suspend fun bookFor(subject: String): SubjectBookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBook(row: SubjectBookEntity)

    @Query("DELETE FROM subject_books WHERE subject = :subject")
    suspend fun clearBook(subject: String)

    // ---- runs --------------------------------------------------------------
    @Insert
    suspend fun insertRun(row: StudyRunEntity): Long

    @Update
    suspend fun updateRun(row: StudyRunEntity)

    @Query("SELECT * FROM study_runs WHERE id = :id")
    suspend fun runById(id: Long): StudyRunEntity?

    @Query("SELECT * FROM study_runs WHERE sessionId = :sessionId AND day = :day ORDER BY startedAt DESC LIMIT 1")
    suspend fun runFor(sessionId: Long, day: String): StudyRunEntity?

    @Query("SELECT * FROM study_runs WHERE outcome = 'RUNNING' ORDER BY startedAt DESC LIMIT 1")
    suspend fun openRun(): StudyRunEntity?

    @Query("SELECT * FROM study_runs WHERE day = :day ORDER BY startedAt")
    suspend fun runsForDay(day: String): List<StudyRunEntity>

    @Query("SELECT * FROM study_runs WHERE outcome != 'RUNNING' ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recentFinishedRuns(limit: Int): List<StudyRunEntity>

    @Query("SELECT COUNT(*) FROM study_runs WHERE day = :day AND outcome IN ('DONE','PARTIAL')")
    suspend fun finishedRunCountForDay(day: String): Int
}
