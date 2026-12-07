package dev.focusdown.app.data.repository

import dev.focusdown.app.data.local.AppDatabase
import dev.focusdown.app.data.local.CategoryEntity
import dev.focusdown.app.data.local.GoalDayEntity
import dev.focusdown.app.data.local.PresetEntity
import dev.focusdown.app.data.local.SessionEntity
import dev.focusdown.app.domain.model.DefaultCategories
import dev.focusdown.app.domain.model.SessionCategory
import dev.focusdown.app.domain.model.SessionRecord
import dev.focusdown.app.domain.model.SessionResult
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Bridges Room's entities and the domain layer. Every caller (service, view models, backup)
 * holds its own instance, all backed by the same [AppDatabase] singleton, so a write from one
 * shows up immediately as a Flow emission everywhere else.
 *
 * Also owns first-run seeding: default categories and presets are inserted once, the first
 * time [ensureSeeded] finds either table empty.
 */
class SessionRepository(private val database: AppDatabase) {

    private val categoryDao = database.categoryDao()
    private val presetDao = database.presetDao()
    private val sessionDao = database.sessionDao()
    private val goalDayDao = database.goalDayDao()

    val categories: Flow<List<SessionCategory>> =
        categoryDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    val presetMinutes: Flow<List<Int>> = presetDao.observeAll()

    /** Full history, newest first, with categories resolved to their current labels. */
    val sessions: Flow<List<SessionRecord>> =
        combine(sessionDao.observeAll(), categories) { entities, categoryList ->
            val byId = categoryList.associateBy { it.id }
            entities.map { it.toRecord(byId) }
        }

    suspend fun ensureSeeded() {
        if (categoryDao.count() == 0) {
            categoryDao.insertAll(DefaultCategories.all.mapIndexed { index, it -> it.toEntity(index) })
        }
        if (presetDao.count() == 0) {
            presetDao.insertAll(DEFAULT_PRESET_MINUTES.map { PresetEntity(it) })
        }
    }

    /** Adds a user-defined category and returns it, ready to be selected immediately. */
    suspend fun addCategory(label: String): SessionCategory {
        val category = SessionCategory(id = "custom_${System.nanoTime()}", label = label)
        categoryDao.insert(category.toEntity(position = categoryDao.nextPosition()))
        return category
    }

    suspend fun addPreset(minutes: Int) {
        presetDao.insert(PresetEntity(minutes))
    }

    /** Changes a preset's value. If [newMinutes] already exists the two simply merge. */
    suspend fun replacePreset(oldMinutes: Int, newMinutes: Int) = database.withTransaction {
        presetDao.delete(oldMinutes)
        presetDao.insert(PresetEntity(newMinutes))
    }

    suspend fun deletePreset(minutes: Int) = presetDao.delete(minutes)

    suspend fun renameCategory(id: String, label: String) = categoryDao.rename(id, label)

    /** Saves a new display order: [orderedIds] first to last. */
    suspend fun reorderCategories(orderedIds: List<String>) = database.withTransaction {
        orderedIds.forEachIndexed { index, id -> categoryDao.setPosition(id, index) }
    }

    /**
     * Deletes a category. Its past sessions are kept and become uncategorized — done
     * explicitly rather than relying on the foreign key's SET_NULL, which only fires when
     * SQLite foreign-key enforcement is switched on.
     */
    suspend fun deleteCategory(id: String) = database.withTransaction {
        sessionDao.clearCategory(id)
        categoryDao.delete(id)
    }

    /** Persists a completed session, a round of Pomodoro [pomodoroId] if given. Returns the new row id. */
    suspend fun recordSession(result: SessionResult, pomodoroId: Long? = null, notes: String? = null): Long =
        sessionDao.insert(
            SessionEntity(
                startedAtEpochMillis = result.startedAtEpochMillis,
                focusedSeconds = result.focusedSeconds,
                pickupCount = result.pickupCount,
                categoryId = result.category.id,
                notes = notes?.takeIf { it.isNotBlank() },
                endedAtEpochMillis = result.endedAtEpochMillis.takeIf { it > 0 },
                pomodoroId = pomodoroId,
            ),
        )

    /** Edits a past session from history: category, duration, pickups and notes. */
    suspend fun updateSession(record: SessionRecord) {
        val existing = sessionDao.getById(record.id) ?: return
        sessionDao.update(
            existing.copy(
                focusedSeconds = record.focusedSeconds.coerceAtLeast(0),
                pickupCount = record.pickupCount.coerceAtLeast(0),
                categoryId = record.category?.id,
                notes = record.notes?.takeIf { it.isNotBlank() },
            ),
        )
    }

    suspend fun deleteSession(id: Long) = sessionDao.deleteById(id)

    suspend fun clearHistory() = sessionDao.deleteAll()

    /** Re-categorizes session [id], e.g. from the session-complete dialog. */
    suspend fun updateSessionCategory(id: Long, category: SessionCategory) = sessionDao.updateCategory(id, category.id)

    /** Same idea as [updateSessionCategory], for the optional notes field. */
    suspend fun updateSessionFocus(id: Long, seconds: Long, pickups: Int) = sessionDao.updateFocusAndPickups(id, seconds, pickups)

    suspend fun updateSessionNotes(id: Long, notes: String) = sessionDao.updateNotes(id, notes)

    // ---- Backup support ----------------------------------------------------------------

    suspend fun snapshot(): BackupSnapshot = BackupSnapshot(
        categories = categoryDao.getAll().map { it.toDomain() },
        presetMinutes = presetDao.getAll(),
        sessions = sessionDao.getAll().map {
            BackupSession(it.startedAtEpochMillis, it.focusedSeconds, it.pickupCount, it.categoryId, it.notes, it.endedAtEpochMillis, it.pomodoroId)
        },
        goalDays = goalDayDao.getAll().map { BackupGoalDay(it.date, it.goalSeconds) },
    )

    /**
     * Merges a backup into the current data. Categories and presets are added if missing;
     * sessions are skipped when one with the same start time and duration already exists,
     * so importing the same file twice doesn't duplicate anything.
     *
     * @return how many sessions were actually added.
     */
    suspend fun mergeBackup(snapshot: BackupSnapshot): Int {
        // New categories from the backup go after the existing ones, in the backup's order.
        val existingIds = categoryDao.getAll().map { it.id }.toSet()
        val firstNewPosition = categoryDao.nextPosition()
        categoryDao.insertAll(
            snapshot.categories
                .filter { it.id !in existingIds }
                .mapIndexed { index, it -> it.toEntity(firstNewPosition + index) },
        )
        presetDao.insertAll(snapshot.presetMinutes.filter { it > 0 }.map { PresetEntity(it) })

        val knownCategoryIds = categoryDao.getAll().map { it.id }.toSet()
        val existingKeys = sessionDao.getAll().map { it.startedAtEpochMillis to it.focusedSeconds }.toSet()
        val toInsert = snapshot.sessions
            .filter { (it.startedAtEpochMillis to it.focusedSeconds) !in existingKeys }
            .distinctBy { it.startedAtEpochMillis to it.focusedSeconds }
            .map {
                SessionEntity(
                    startedAtEpochMillis = it.startedAtEpochMillis,
                    focusedSeconds = it.focusedSeconds,
                    pickupCount = it.pickupCount,
                    categoryId = it.categoryId?.takeIf { id -> id in knownCategoryIds },
                    notes = it.notes,
                    endedAtEpochMillis = it.endedAtEpochMillis,
                    pomodoroId = it.pomodoroId,
                )
            }
        sessionDao.insertAll(toInsert)
        // Days already saved here keep their goal.
        goalDayDao.insertMissing(snapshot.goalDays.map { GoalDayEntity(it.date, it.goalSeconds) })
        return toInsert.size
    }

    private fun SessionEntity.toRecord(categoriesById: Map<String, SessionCategory>) = SessionRecord(
        id = id,
        startedAtEpochMillis = startedAtEpochMillis,
        focusedSeconds = focusedSeconds,
        pickupCount = pickupCount,
        category = categoryId?.let { categoriesById[it] },
        notes = notes,
        endedAtEpochMillis = endedAtEpochMillis,
        pomodoroId = pomodoroId,
    )

    private fun CategoryEntity.toDomain() = SessionCategory(id = id, label = label)
    private fun SessionCategory.toEntity(position: Int) = CategoryEntity(id = id, label = label, position = position)

    private companion object {
        val DEFAULT_PRESET_MINUTES = listOf(15, 25, 30, 45, 60)
    }
}

/** Everything a backup file contains, independent of its on-disk format. */
data class BackupSnapshot(
    val categories: List<SessionCategory>,
    val presetMinutes: List<Int>,
    val sessions: List<BackupSession>,
    /** The goal each day had; older backups have none. */
    val goalDays: List<BackupGoalDay> = emptyList(),
)

/** [date] is ISO (yyyy-MM-dd); [goalSeconds] is 0 for a day without a goal. */
data class BackupGoalDay(val date: String, val goalSeconds: Long)

data class BackupSession(
    val startedAtEpochMillis: Long,
    val focusedSeconds: Long,
    val pickupCount: Int,
    val categoryId: String?,
    val notes: String?,
    /** Both `null` in older backups. */
    val endedAtEpochMillis: Long? = null,
    val pomodoroId: Long? = null,
)
