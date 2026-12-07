package dev.focusdown.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Insert
    suspend fun insertAll(sessions: List<SessionEntity>)

    @Update
    suspend fun update(session: SessionEntity)

    @Query("SELECT * FROM sessions ORDER BY startedAtEpochMillis DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY startedAtEpochMillis DESC")
    suspend fun getAll(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getById(id: Long): SessionEntity?


    /** Re-categorizes a past session — the "change what this counts as" edit. */
    @Query("UPDATE sessions SET categoryId = :categoryId WHERE id = :sessionId")
    suspend fun updateCategory(sessionId: Long, categoryId: String)

    /** Edits a finished session's focused time and pickup count. */
    @Query("UPDATE sessions SET focusedSeconds = :seconds, pickupCount = :pickups WHERE id = :sessionId")
    suspend fun updateFocusAndPickups(sessionId: Long, seconds: Long, pickups: Int)

    @Query("UPDATE sessions SET notes = :notes WHERE id = :sessionId")
    suspend fun updateNotes(sessionId: Long, notes: String)

    /** Detaches sessions from a category that's about to be deleted (they become uncategorized). */
    @Query("UPDATE sessions SET categoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: String)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sessions")
    suspend fun deleteAll()
}
