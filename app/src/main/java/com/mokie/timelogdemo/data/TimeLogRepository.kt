package com.mokie.timelogdemo.data

import android.util.Log
import androidx.room.withTransaction
import com.mokie.timelogdemo.tracking.TrackingSession
import com.mokie.timelogdemo.tracking.TrackingSession.TrackRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * The only entry point for reads and writes from the UI. Owns the data rules that
 * span tables (allocation invariant, track deletion, keeping the running timer in
 * sync with track renames/deletes).
 *
 * Writes run in [appScope], so a screen leaving composition mid-write can't cancel
 * them halfway; callers still suspend until the write finishes.
 */
class TimeLogRepository(
    private val db: TimeLogDatabase,
    private val tracking: TrackingSession,
    private val appScope: CoroutineScope
) {
    private val trackDao = db.trackDao()
    private val sessionDao = db.sessionDao()
    private val taskListDao = db.taskListDao()

    // ----- Reads -----

    /** Shared, recomputed off the main thread whenever tracks, edges or allocations change. */
    val trackTree: StateFlow<TrackTree?> = combine(
        trackDao.observeTracks(),
        trackDao.observeInheritance(),
        sessionDao.observeAllocationsLight()
    ) { tracks, edges, allocs ->
        TrackTree(tracks = tracks, inheritance = edges, allocations = allocs)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(appScope, SharingStarted.WhileSubscribed(5_000), null)

    val tracks: Flow<List<TrackEntity>> = trackDao.observeTracks()
    val trackSummaries: Flow<List<TrackSummary>> = trackDao.observeTrackSummaries()
    val sessionRows: Flow<List<SessionAllocationRow>> = sessionDao.observeAllAllocations()

    fun contributionsFor(trackId: Long): Flow<List<SessionContribution>> =
        sessionDao.observeContributionsForTrack(trackId)

    suspend fun findTrack(id: Long): TrackEntity? = trackDao.findTrackById(id)

    data class SessionForEdit(
        val session: SessionEntity,
        val allocations: List<SessionAllocationOf>
    )

    suspend fun sessionForEdit(sessionId: Long): SessionForEdit? {
        val session = sessionDao.getSession(sessionId) ?: return null
        return SessionForEdit(session, sessionDao.getAllocationsForSession(sessionId))
    }

    /** Sessions whose span intersects [startMs, endMs), other than [excludeSessionId]. */
    suspend fun overlapping(startMs: Long, endMs: Long, excludeSessionId: Long = 0L): List<OverlapRow> =
        if (endMs <= startMs) emptyList()
        else sessionDao.findOverlapping(startMs, endMs, excludeSessionId)

    /** What deleting a track will do, for the confirmation dialog. */
    data class DeleteImpact(val sessionsRemoved: Int, val sessionsRebalanced: Int)

    suspend fun deleteImpact(trackId: Long): DeleteImpact {
        val bySession = sessionDao.getAllocationsOfSessionsTouching(trackId).groupBy { it.sessionId }
        val removed = bySession.values.count { rows -> rows.all { it.trackId == trackId } }
        return DeleteImpact(sessionsRemoved = removed, sessionsRebalanced = bySession.size - removed)
    }

    // ----- Tracks -----

    /** Find a track by name, creating it if needed. Null for a blank name. */
    suspend fun ensureTrack(name: String): TrackRef? = write {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@write null
        val id = trackDao.findTrackIdByName(trimmed) ?: run {
            trackDao.insertTrack(TrackEntity(name = trimmed, createdAtMs = System.currentTimeMillis()))
            trackDao.findTrackIdByName(trimmed)
        }
        id?.let { TrackRef(it, trimmed) }
    }

    enum class RenameResult { Ok, Blank, NameTaken }

    suspend fun renameTrack(trackId: Long, newName: String): RenameResult = write {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return@write RenameResult.Blank
        val holder = trackDao.findTrackIdByName(trimmed)
        if (holder != null && holder != trackId) return@write RenameResult.NameTaken
        trackDao.renameTrack(trackId, trimmed)
        onMain { tracking.onTrackRenamed(trackId, trimmed) }
        RenameResult.Ok
    }

    /**
     * Delete a track without breaking the allocation invariant:
     *  - sessions allocated only to this track are deleted;
     *  - shared sessions hand this track's share to their other tracks, proportionally.
     * Inheritance edges go via the foreign-key cascade; children survive (possibly as roots).
     */
    suspend fun deleteTrack(trackId: Long) = write {
        db.withTransaction {
            val bySession = sessionDao.getAllocationsOfSessionsTouching(trackId)
                .groupBy { it.sessionId }
            for ((sessionId, rows) in bySession) {
                val remaining = rows.filter { it.trackId != trackId }
                if (remaining.isEmpty()) {
                    sessionDao.deleteSession(sessionId)
                    continue
                }
                val session = sessionDao.getSession(sessionId) ?: continue
                val scaled = Allocation.scaleMsToTotal(
                    remaining.map { it.durationMs },
                    session.durationMs
                )
                sessionDao.updateSessionWithAllocations(
                    session,
                    remaining.mapIndexed { i, a -> a.copy(durationMs = scaled[i]) }
                )
            }
            trackDao.deleteTrack(trackId)
            // Its slots are gone from every task list; a cycle left with nothing open rolls over.
            taskListDao.getLists().forEach { settleCycle(it.id) }
        }
        onMain { tracking.onTrackDeleted(trackId) }
    }

    suspend fun addParent(childId: Long, parentId: Long) = write {
        trackDao.insertInheritance(TrackInheritanceEntity(childTrackId = childId, parentTrackId = parentId))
    }

    suspend fun removeParent(childId: Long, parentId: Long) = write {
        trackDao.removeInheritance(childId, parentId)
    }

    // ----- Sessions -----

    suspend fun insertManualSession(
        startMs: Long,
        durationMs: Long,
        note: String,
        allocMs: Map<Long, Long>
    ): Boolean = write {
        if (durationMs <= 0L || allocMs.isEmpty()) return@write false
        val ok = runCatching {
            sessionDao.insertSessionWithAllocations(
                session = SessionEntity(
                    startMs = startMs,
                    endMs = startMs + durationMs,
                    note = note.trim(),
                    createdAtMs = System.currentTimeMillis()
                ),
                allocations = allocMs.toAllocations()
            )
        }.logFailure("insertManualSession").isSuccess
        if (ok) noteRecorded(allocMs.keys)
        ok
    }

    suspend fun updateSession(session: SessionEntity, allocMs: Map<Long, Long>): Boolean = write {
        runCatching {
            sessionDao.updateSessionWithAllocations(
                session.copy(note = session.note.trim()),
                allocMs.toAllocations()
            )
        }.logFailure("updateSession").isSuccess
    }

    suspend fun deleteSession(sessionId: Long) = write {
        sessionDao.deleteSession(sessionId)
    }

    /**
     * Persist the stopped timer, then clear it — and, for a switch, immediately start
     * timing [thenStart]. The running session is cleared only after the row is safely
     * written, so a failed write never loses the time.
     * Returns false if nothing was written (the timer is left running).
     */
    suspend fun commitTimer(
        snap: TrackingSession.StopSnapshot,
        allocMs: Map<Long, Long>,
        thenStart: TrackRef? = null
    ): Boolean =
        write {
            fun finish() {
                if (tracking.startMs != snap.startMs) return
                tracking.clear()
                thenStart?.let(tracking::start)
            }
            if (snap.effectiveDurationMs <= 0L) {
                onMain { finish() }
                return@write true
            }
            val live = trackDao.existingIds(allocMs.keys.toList()).toSet()
            if (live != allocMs.keys) return@write false
            val ok = runCatching {
                sessionDao.insertSessionWithAllocations(
                    session = SessionEntity(
                        startMs = snap.sessionStartMs,
                        endMs = snap.sessionEndMs,
                        pausedMs = snap.sessionPausedMs,
                        note = snap.note.trim(),
                        createdAtMs = System.currentTimeMillis()
                    ),
                    allocations = allocMs.toAllocations()
                )
            }.logFailure("commitTimer").isSuccess
            if (ok) {
                noteRecorded(allocMs.keys)
                onMain { finish() }
            }
            ok
        }

    // ----- Task lists -----

    /** Every list with its current cycle, oldest first. */
    val taskLists: Flow<List<TaskListView>> = combine(
        taskListDao.observeLists(),
        taskListDao.observeEntryRows(),
        taskListDao.observeTrackStates()
    ) { lists, rows, states ->
        val rowsByList = rows.groupBy { it.listId }
        val statesByList = states.groupBy { it.listId }
        lists.map { list ->
            val listRows = rowsByList[list.id].orEmpty()
            val cycle = TaskCycle(
                completedCycles = list.completedCycles,
                slots = listRows.map { TaskCycle.Slot(it.entryId, it.trackId, it.state) },
                standing = statesByList[list.id].orEmpty().toStanding()
            )
            TaskListView(
                id = list.id,
                name = list.name,
                isActive = list.isActive,
                round = cycle.completedCycles + 1,
                slots = listRows.map {
                    TaskSlotView(it.entryId, TrackRef(it.trackId, it.trackName), it.state, cycle.isIdle(it.trackId))
                },
                nextEntryId = if (list.isActive) cycle.next?.entryId else null,
                idleTracks = listRows
                    .filter { cycle.isIdle(it.trackId) }
                    .distinctBy { it.trackId }
                    .map { TrackRef(it.trackId, it.trackName) }
            )
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Creates a list. It is never put in use here — that is always the user's call,
     * and having no list in use at all is fine. Null for a blank name.
     */
    suspend fun createTaskList(name: String): Long? = write {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@write null
        taskListDao.insertList(TaskListEntity(name = trimmed, createdAtMs = System.currentTimeMillis()))
    }

    suspend fun renameTaskList(listId: Long, name: String): Boolean = write {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@write false
        taskListDao.renameList(listId, trimmed)
        true
    }

    /** Copies a list's slots in order. The copy starts with no streaks and nothing idle. */
    suspend fun duplicateTaskList(listId: Long): Long? = write {
        db.withTransaction {
            val source = taskListDao.getList(listId) ?: return@withTransaction null
            val id = taskListDao.insertList(
                TaskListEntity(name = "${source.name} 副本", createdAtMs = System.currentTimeMillis())
            )
            taskListDao.insertEntries(
                taskListDao.getEntries(listId).mapIndexed { i, entry ->
                    TaskListEntryEntity(listId = id, trackId = entry.trackId, position = i)
                }
            )
            id
        }
    }

    /** Deleting the list in use leaves no list in use; nothing else takes over. */
    suspend fun deleteTaskList(listId: Long) = write {
        taskListDao.deleteList(listId)
    }

    /**
     * Put a list in use. It starts its cycle from the top, and the list it replaces
     * drops its progress — but each keeps its own skip streaks and idle zone.
     */
    suspend fun activateTaskList(listId: Long) = write {
        db.withTransaction {
            val list = taskListDao.getList(listId)
            if (list != null && !list.isActive) activate(listId)
        }
    }

    /**
     * Take a list out of use, leaving none in use. Like being switched away from, it
     * drops its progress and keeps its skip streaks and idle zone.
     */
    suspend fun deactivateTaskList(listId: Long) = write {
        db.withTransaction {
            if (taskListDao.getList(listId)?.isActive != true) return@withTransaction
            stepCycle(listId) { TaskCycle.Outcome(it.cleared()) }
            taskListDao.clearActive()
        }
    }

    /** Append one slot per track, in the order given. A track may be added again and again. */
    suspend fun addTasks(listId: Long, trackIds: List<Long>) = write {
        db.withTransaction {
            if (taskListDao.getList(listId) == null) return@withTransaction
            val live = trackDao.existingIds(trackIds).toSet()
            val first = (taskListDao.getEntries(listId).maxOfOrNull { it.position } ?: -1) + 1
            taskListDao.insertEntries(
                trackIds.filter { it in live }.mapIndexed { i, trackId ->
                    TaskListEntryEntity(listId = listId, trackId = trackId, position = first + i)
                }
            )
            settleCycle(listId)
        }
    }

    suspend fun removeTask(entryId: Long) = write {
        db.withTransaction {
            val entry = taskListDao.getEntry(entryId) ?: return@withTransaction
            taskListDao.deleteEntry(entryId)
            settleCycle(entry.listId)
        }
    }

    /** Move a slot one place earlier or later. */
    suspend fun moveTask(entryId: Long, earlier: Boolean) = write {
        db.withTransaction {
            val entry = taskListDao.getEntry(entryId) ?: return@withTransaction
            val entries = taskListDao.getEntries(entry.listId)
            val from = entries.indexOfFirst { it.id == entryId }
            val to = if (earlier) from - 1 else from + 1
            if (to !in entries.indices) return@withTransaction
            val reordered = entries.toMutableList().apply { add(to, removeAt(from)) }
            taskListDao.updateEntries(reordered.mapIndexed { i, e -> e.copy(position = i) })
            settleCycle(entry.listId)
        }
    }

    /**
     * Rebuild the list so each track fills as many slots as its weight, spread evenly.
     * The slots are new, so the cycle starts over; streaks and idle flags are kept.
     */
    suspend fun arrangeTasksByWeight(listId: Long, weights: List<Pair<Long, Int>>) = write {
        db.withTransaction {
            if (taskListDao.getList(listId) == null) return@withTransaction
            val live = trackDao.existingIds(weights.map { it.first }).toSet()
            val order = spreadByWeight(weights.filter { it.first in live })
            taskListDao.deleteEntriesOf(listId)
            taskListDao.insertEntries(
                order.mapIndexed { i, trackId ->
                    TaskListEntryEntity(listId = listId, trackId = trackId, position = i)
                }
            )
            settleCycle(listId)
        }
    }

    /** Skip whatever is next in the list. Only the list in use has a next. */
    suspend fun skipNextTask(listId: Long): TaskListChange = write {
        db.withTransaction { stepCycleInUse(listId) { it.skipNext() } }
    }

    /** Start the list's cycle again, counting a skip for every task not done this cycle. */
    suspend fun resetTaskList(listId: Long): TaskListChange = write {
        db.withTransaction { stepCycleInUse(listId) { it.reset() } }
    }

    private suspend fun stepCycleInUse(
        listId: Long,
        op: (TaskCycle) -> TaskCycle.Outcome
    ): TaskListChange {
        if (taskListDao.getList(listId)?.isActive != true) return TaskListChange()
        return stepCycle(listId, op).toChange()
    }

    private suspend fun activate(listId: Long) {
        taskListDao.getActiveList()?.let { old ->
            stepCycle(old.id) { TaskCycle.Outcome(it.cleared()) }
        }
        taskListDao.setActive(listId)
        stepCycle(listId) { it.restart() }
    }

    /** After the slots of a list changed. Only the list in use has a cycle to move along. */
    private suspend fun settleCycle(listId: Long) {
        val inUse = taskListDao.getList(listId)?.isActive == true
        stepCycle(listId) { if (inUse) it.settled() else TaskCycle.Outcome(it) }
    }

    /**
     * A session was just written against [trackIds]. That clears those tracks' skip
     * streaks and idle flags in every list, and counts toward the active list's cycle.
     * Best effort: the session is already saved and must not be lost over this.
     */
    private suspend fun noteRecorded(trackIds: Set<Long>) {
        runCatching {
            db.withTransaction {
                taskListDao.clearTrackStates(trackIds.toList())
                taskListDao.getActiveList()?.let { active ->
                    stepCycle(active.id) { it.recorded(trackIds) }
                }
            }
        }.logFailure("noteRecorded")
    }

    /** Runs [op] on a list's cycle and stores what changed. Call inside a transaction. */
    private suspend fun stepCycle(
        listId: Long,
        op: (TaskCycle) -> TaskCycle.Outcome
    ): TaskCycle.Outcome? {
        val list = taskListDao.getList(listId) ?: return null
        val entries = taskListDao.getEntries(listId)
        val outcome = op(
            TaskCycle(
                completedCycles = list.completedCycles,
                slots = entries.map { TaskCycle.Slot(it.id, it.trackId, it.state) },
                standing = taskListDao.getTrackStates(listId).toStanding()
            )
        )
        val after = outcome.cycle
        if (after.completedCycles != list.completedCycles) {
            taskListDao.setCompletedCycles(listId, after.completedCycles)
        }
        val stateOf = after.slots.associate { it.entryId to it.state }
        val changed = entries.mapNotNull { entry ->
            stateOf[entry.id]?.takeIf { it != entry.state }?.let { entry.copy(state = it) }
        }
        if (changed.isNotEmpty()) taskListDao.updateEntries(changed)
        // Rewritten whole, which also drops state for tracks no longer in the list.
        val inList = entries.mapTo(HashSet()) { it.trackId }
        taskListDao.deleteTrackStatesOf(listId)
        taskListDao.insertTrackStates(
            after.standing
                .filter { (trackId, s) -> trackId in inList && (s.idle || s.skipStreak > 0) }
                .map { (trackId, s) -> TaskListTrackStateEntity(listId, trackId, s.skipStreak, s.idle) }
        )
        return outcome
    }

    private suspend fun TaskCycle.Outcome?.toChange(): TaskListChange {
        if (this == null) return TaskListChange()
        return TaskListChange(
            newlyIdle = newlyIdle.mapNotNull { trackDao.findTrackById(it)?.name },
            startedRound = if (wrapped) cycle.completedCycles + 1 else null
        )
    }

    private fun List<TaskListTrackStateEntity>.toStanding(): Map<Long, TaskCycle.Standing> =
        associate { it.trackId to TaskCycle.Standing(it.skipStreak, it.idle) }

    // ----- Backup -----

    /** Full local dump for export / phone migration. Safe while a timer is running. */
    suspend fun exportBackupJson(): String = write {
        BackupCodec.encode(
            BackupCodec.Snapshot(
                exportedAtMs = System.currentTimeMillis(),
                tracks = trackDao.getAllTracks(),
                inheritance = trackDao.getAllInheritance(),
                sessions = sessionDao.getAllSessions(),
                allocations = sessionDao.getAllAllocations(),
                taskLists = taskListDao.getLists(),
                taskEntries = taskListDao.getAllEntries(),
                taskTrackStates = taskListDao.getAllTrackStates()
            )
        )
    }

    /**
     * Replaces every row with the backup. Caller must stop any running timer first;
     * this does not touch [tracking].
     */
    suspend fun importBackupJson(json: String): Result<Unit> = runCatching {
        write {
            val snap = BackupCodec.decode(json)
            db.withTransaction {
                db.clearAllTables()
                if (snap.tracks.isNotEmpty()) trackDao.upsertTracks(snap.tracks)
                if (snap.inheritance.isNotEmpty()) trackDao.upsertInheritance(snap.inheritance)
                if (snap.sessions.isNotEmpty()) sessionDao.upsertSessions(snap.sessions)
                if (snap.allocations.isNotEmpty()) sessionDao.upsertAllocations(snap.allocations)
                if (snap.taskLists.isNotEmpty()) taskListDao.upsertLists(snap.taskLists)
                if (snap.taskEntries.isNotEmpty()) taskListDao.upsertEntries(snap.taskEntries)
                if (snap.taskTrackStates.isNotEmpty()) taskListDao.upsertTrackStates(snap.taskTrackStates)
            }
        }
    }.logFailure("importBackup")

    // ----- Plumbing -----

    private suspend fun <T> write(block: suspend () -> T): T =
        appScope.async(Dispatchers.IO) { block() }.await()

    private suspend fun onMain(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private fun Map<Long, Long>.toAllocations() = map { (trackId, ms) ->
        SessionTrackAllocationEntity(sessionId = 0L, trackId = trackId, durationMs = ms)
    }

    private fun <T> Result<T>.logFailure(op: String): Result<T> =
        onFailure { Log.e("TimeLogRepository", "$op failed", it) }
}
