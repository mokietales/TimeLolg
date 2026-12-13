package com.mokie.timelogdemo.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** One slot joined with its track's name. */
data class TaskEntryRow(
    val entryId: Long,
    val listId: Long,
    val trackId: Long,
    val trackName: String,
    val state: TaskEntryState
)

@Dao
interface TaskListDao {
    // ----- Lists -----

    @Query("SELECT * FROM task_lists ORDER BY createdAtMs ASC, id ASC")
    fun observeLists(): Flow<List<TaskListEntity>>

    @Query("SELECT * FROM task_lists ORDER BY createdAtMs ASC, id ASC")
    suspend fun getLists(): List<TaskListEntity>

    @Query("SELECT * FROM task_list_entries ORDER BY id ASC")
    suspend fun getAllEntries(): List<TaskListEntryEntity>

    @Query("SELECT * FROM task_list_track_state")
    suspend fun getAllTrackStates(): List<TaskListTrackStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLists(lists: List<TaskListEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntries(entries: List<TaskListEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackStates(states: List<TaskListTrackStateEntity>)

    @Query("SELECT * FROM task_lists WHERE id = :listId LIMIT 1")
    suspend fun getList(listId: Long): TaskListEntity?

    @Query("SELECT * FROM task_lists WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveList(): TaskListEntity?

    @Insert
    suspend fun insertList(list: TaskListEntity): Long

    @Query("UPDATE task_lists SET name = :name WHERE id = :listId")
    suspend fun renameList(listId: Long, name: String)

    @Query("UPDATE task_lists SET completedCycles = :completedCycles WHERE id = :listId")
    suspend fun setCompletedCycles(listId: Long, completedCycles: Int)

    /** Entries and per-track state cascade via foreign keys. */
    @Query("DELETE FROM task_lists WHERE id = :listId")
    suspend fun deleteList(listId: Long)

    /** Makes [listId] the one active list. */
    @Query("UPDATE task_lists SET isActive = (id = :listId)")
    suspend fun setActive(listId: Long)

    /** Leaves no list active. */
    @Query("UPDATE task_lists SET isActive = 0")
    suspend fun clearActive()

    // ----- Entries -----

    @Query(
        """
        SELECT e.id      AS entryId,
               e.listId  AS listId,
               e.trackId AS trackId,
               t.name    AS trackName,
               e.state   AS state
        FROM task_list_entries e
        JOIN tracks t ON t.id = e.trackId
        ORDER BY e.listId ASC, e.position ASC, e.id ASC
        """
    )
    fun observeEntryRows(): Flow<List<TaskEntryRow>>

    @Query("SELECT * FROM task_list_entries WHERE listId = :listId ORDER BY position ASC, id ASC")
    suspend fun getEntries(listId: Long): List<TaskListEntryEntity>

    @Query("SELECT * FROM task_list_entries WHERE id = :entryId LIMIT 1")
    suspend fun getEntry(entryId: Long): TaskListEntryEntity?

    @Insert
    suspend fun insertEntries(entries: List<TaskListEntryEntity>)

    @Update
    suspend fun updateEntries(entries: List<TaskListEntryEntity>)

    @Query("DELETE FROM task_list_entries WHERE id = :entryId")
    suspend fun deleteEntry(entryId: Long)

    @Query("DELETE FROM task_list_entries WHERE listId = :listId")
    suspend fun deleteEntriesOf(listId: Long)

    // ----- Per-list track state -----

    @Query("SELECT * FROM task_list_track_state")
    fun observeTrackStates(): Flow<List<TaskListTrackStateEntity>>

    @Query("SELECT * FROM task_list_track_state WHERE listId = :listId")
    suspend fun getTrackStates(listId: Long): List<TaskListTrackStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrackStates(states: List<TaskListTrackStateEntity>)

    @Query("DELETE FROM task_list_track_state WHERE listId = :listId")
    suspend fun deleteTrackStatesOf(listId: Long)

    /** Drops these tracks' streaks and idle flags in every list. */
    @Query("DELETE FROM task_list_track_state WHERE trackId IN (:trackIds)")
    suspend fun clearTrackStates(trackIds: List<Long>)
}
