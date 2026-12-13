package com.mokie.timelogdemo.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mokie.timelogdemo.data.TaskEntryState.Done
import com.mokie.timelogdemo.data.TaskEntryState.DoneEarly
import com.mokie.timelogdemo.data.TaskEntryState.Passed
import com.mokie.timelogdemo.data.TaskEntryState.Pending
import com.mokie.timelogdemo.tracking.TrackingSession
import com.mokie.timelogdemo.tracking.TrackingSession.StopSnapshot
import com.mokie.timelogdemo.tracking.TrackingSession.TrackRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TaskListRepositoryTest {

    private lateinit var db: TimeLogDatabase
    private lateinit var tracking: TrackingSession
    private lateinit var scope: CoroutineScope
    private lateinit var repo: TimeLogRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, TimeLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tracking = TrackingSession(context).also { it.clear() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        repo = TimeLogRepository(db, tracking, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun newTrack(name: String): TrackRef = repo.ensureTrack(name)!!

    /** A new list holding one slot per given track, in order. Not in use. */
    private suspend fun newList(name: String, vararg tracks: TrackRef): Long {
        val id = repo.createTaskList(name)!!
        repo.addTasks(id, tracks.map { it.id })
        return id
    }

    /** [newList], then put in use. */
    private suspend fun listInUse(name: String, vararg tracks: TrackRef): Long =
        newList(name, *tracks).also { repo.activateTaskList(it) }

    private var clock = 0L

    /** Record a minute against [tracks], split evenly. */
    private suspend fun record(vararg tracks: TrackRef) {
        val each = 60_000L
        clock += 1_000_000L
        assertTrue(
            repo.insertManualSession(
                startMs = clock,
                durationMs = each * tracks.size,
                note = "",
                allocMs = tracks.associate { it.id to each }
            )
        )
    }

    private suspend fun list(id: Long): TaskListView = repo.taskLists.first().single { it.id == id }
    private suspend fun states(id: Long) = list(id).slots.map { it.state }

    // ----- Lists -----

    @Test
    fun createTaskList_neverPutsAListInUse_andRejectsBlankNames() = runBlocking {
        val first = repo.createTaskList(" weekday ")!!
        assertEquals("weekday", list(first).name)
        assertFalse(list(first).isActive)             // not even the very first list

        repo.activateTaskList(first)
        val second = repo.createTaskList("weekend")!!
        assertTrue(list(first).isActive)
        assertFalse(list(second).isActive)
        assertNull(repo.createTaskList("   "))
    }

    @Test
    fun withNoListInUse_recordsStillSaveAndNoListMoves() = runBlocking {
        val work = newTrack("work")
        val id = newList("day", work, work)
        record(work)
        assertEquals(listOf(Pending, Pending), states(id))
        assertNull(list(id).nextEntryId)
        assertEquals(1, repo.sessionRows.first().size)
    }

    @Test
    fun aListNotInUse_canBeEditedWithoutDisturbingTheOneThatIs() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val day = listInUse("day", work, play)
        record(work)

        val other = newList("other", play, work)
        repo.moveTask(list(other).slots.last().entryId, earlier = true)
        repo.arrangeTasksByWeight(other, listOf(work.id to 2, play.id to 1))
        assertEquals(listOf("work", "play", "work"), list(other).slots.map { it.track.name })
        assertNull(list(other).nextEntryId)

        // Records keep counting toward the list in use, and only that one.
        record(play)
        assertEquals(2, list(day).round)
        assertEquals(listOf(Pending, Pending, Pending), states(other))
        assertEquals(TaskListChange(), repo.skipNextTask(other))
        assertEquals(TaskListChange(), repo.resetTaskList(other))
    }

    @Test
    fun addTasks_keepsOrderAndAllowsTheSameTrackSeveralTimes() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play, work)
        repo.addTasks(id, listOf(work.id))
        assertEquals(listOf("work", "play", "work", "work"), list(id).slots.map { it.track.name })
        assertEquals(list(id).slots.first().entryId, list(id).nextEntryId)
    }

    @Test
    fun moveAndRemove_changeTheOrder() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val read = newTrack("read")
        val id = newList("day", work, play, read)
        val readSlot = list(id).slots.last().entryId

        repo.moveTask(readSlot, earlier = true)
        assertEquals(listOf("work", "read", "play"), list(id).slots.map { it.track.name })
        repo.moveTask(readSlot, earlier = true)
        repo.moveTask(readSlot, earlier = true)           // already first: no-op
        assertEquals(listOf("read", "work", "play"), list(id).slots.map { it.track.name })

        repo.removeTask(readSlot)
        assertEquals(listOf("work", "play"), list(id).slots.map { it.track.name })
    }

    @Test
    fun arrangeTasksByWeight_rebuildsTheListEvenlySpread() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val read = newTrack("read")
        val id = newList("day", work, play, read)
        repo.arrangeTasksByWeight(id, listOf(work.id to 3, play.id to 2, read.id to 1))
        assertEquals(
            listOf("work", "play", "work", "read", "play", "work"),
            list(id).slots.map { it.track.name }
        )
    }

    @Test
    fun duplicateTaskList_copiesTheSlotsButNotTheIdleZone() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play)
        repeat(3) {
            repo.skipNextTask(id)
            record(play)
        }
        assertEquals(listOf(work), list(id).idleTracks)

        val copy = repo.duplicateTaskList(id)!!
        assertEquals("day 副本", list(copy).name)
        assertFalse(list(copy).isActive)
        assertEquals(listOf("work", "play"), list(copy).slots.map { it.track.name })
        assertTrue(list(copy).idleTracks.isEmpty())
    }

    @Test
    fun deleteTaskList_ofTheListInUse_leavesNoListInUse() = runBlocking {
        val work = newTrack("work")
        val first = listInUse("first", work)
        val second = newList("second", work)
        val third = newList("third", work)
        repo.deleteTaskList(third)                     // not in use: nothing else changes
        assertTrue(list(first).isActive)
        repo.deleteTaskList(first)                     // in use: nothing takes its place
        assertEquals(listOf(second), repo.taskLists.first().map { it.id })
        assertFalse(list(second).isActive)
    }

    // ----- The cycle -----

    @Test
    fun aNewRecord_movesTheActiveListAlong() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play, work)

        record(play)                                   // not next: marked done early
        assertEquals(listOf(Pending, DoneEarly, Pending), states(id))
        record(work)                                   // next: done
        assertEquals(listOf(Done, DoneEarly, Pending), states(id))
        assertEquals(DoneEarly, list(id).next?.state)

        val change = repo.skipNextTask(id)             // free pass over the early slot
        assertTrue(change.newlyIdle.isEmpty())
        assertEquals(listOf(Done, Passed, Pending), states(id))
        assertTrue(list(id).idleTracks.isEmpty())
    }

    @Test
    fun aTimerCommit_countsLikeAnyOtherRecord() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play)
        tracking.start(work)
        val start = tracking.startMs!!
        val snap = StopSnapshot(
            startMs = start,
            endMs = start + 60_000,
            note = "",
            tracks = tracking.tracks,
            pausedAccumulatedMs = 0
        )
        assertTrue(repo.commitTimer(snap, mapOf(work.id to snap.effectiveDurationMs)))
        assertEquals(listOf(Done, Pending), states(id))
    }

    @Test
    fun finishingTheList_startsTheNextRound() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play)
        assertEquals(1, list(id).round)
        record(work)
        record(play)
        assertEquals(2, list(id).round)
        assertEquals(listOf(Pending, Pending), states(id))
    }

    @Test
    fun threeSkips_idleTheTaskInThatListOnly_untilItIsRecordedAgain() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val other = newList("other", work, play)
        val id = listInUse("day", work, play)

        repeat(2) {
            assertTrue(repo.skipNextTask(id).newlyIdle.isEmpty())
            record(play)
        }
        val change = repo.skipNextTask(id)
        assertEquals(listOf("work"), change.newlyIdle)
        assertEquals(listOf(work), list(id).idleTracks)
        assertEquals(play.id, list(id).next?.track?.id)
        assertTrue(list(other).idleTracks.isEmpty())

        record(work)                                   // any new record brings it back
        assertTrue(list(id).idleTracks.isEmpty())
    }

    @Test
    fun switchingLists_restartsTheCycleButKeepsTheIdleZone() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val read = newTrack("read")
        val id = listInUse("day", work, play, read)
        repeat(3) {
            repo.skipNextTask(id)                      // work
            record(play)
            record(read)
        }
        record(play)
        assertEquals(listOf(work), list(id).idleTracks)
        assertEquals(listOf(TaskEntryState.IdleSkipped, Done, Pending), states(id))

        val other = newList("other", read)
        repo.activateTaskList(other)
        assertTrue(list(other).isActive)
        assertFalse(list(id).isActive)
        // The list left behind drops its progress but not its idle zone.
        assertEquals(listOf(Pending, Pending, Pending), states(id))
        assertEquals(listOf(work), list(id).idleTracks)

        repo.activateTaskList(id)
        assertTrue(list(id).isActive)
        assertEquals(listOf(work), list(id).idleTracks)
        assertEquals(play.id, list(id).next?.track?.id)
        assertTrue(list(id).slots.none { it.state == Done || it.state == DoneEarly })
    }

    @Test
    fun deactivateTaskList_leavesNoListInUse_andKeepsOnlyTheIdleZone() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play, play)
        val other = newList("other", work)
        repeat(3) {
            repo.skipNextTask(id)                      // work
            record(play)
            record(play)
        }
        record(play)
        assertEquals(listOf(TaskEntryState.IdleSkipped, Done, Pending), states(id))

        repo.deactivateTaskList(other)                 // not the one in use: no-op
        assertTrue(list(id).isActive)

        repo.deactivateTaskList(id)
        assertTrue(repo.taskLists.first().none { it.isActive })
        assertEquals(listOf(Pending, Pending, Pending), states(id))
        assertEquals(listOf(work), list(id).idleTracks)
        assertEquals(4, list(id).round)

        record(play)                                   // nothing in use, so nothing moves
        assertEquals(listOf(Pending, Pending, Pending), states(id))
    }

    @Test
    fun resetTaskList_restartsAndCountsASkipForEveryTaskNotDone() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play)

        repeat(2) {
            record(work)
            assertTrue(repo.resetTaskList(id).newlyIdle.isEmpty())
        }
        record(work)
        assertEquals(listOf("play"), repo.resetTaskList(id).newlyIdle)
        assertEquals(listOf(play), list(id).idleTracks)
        assertEquals(1, list(id).round)
    }

    @Test
    fun resetTaskList_countsEvenWhenNothingWasDone() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play)
        repeat(2) { assertTrue(repo.resetTaskList(id).newlyIdle.isEmpty()) }
        assertEquals(listOf("work", "play"), repo.resetTaskList(id).newlyIdle)
        assertNull(list(id).nextEntryId)
    }

    @Test
    fun aSessionAcrossSeveralTracks_onlyFinishesTheNextSlot() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play, work)
        record(work, play)
        assertEquals(listOf(Done, Pending, Pending), states(id))
        assertEquals(play.id, list(id).next?.track?.id)
    }

    @Test
    fun deletingATrack_takesItsSlotsOutOfEveryList() = runBlocking {
        val work = newTrack("work")
        val play = newTrack("play")
        val id = listInUse("day", work, play, work)
        record(work)
        repo.deleteTrack(play.id)
        // The one open slot left is work's second; nothing was lost from the cycle.
        assertEquals(listOf("work", "work"), list(id).slots.map { it.track.name })
        assertEquals(listOf(Done, Pending), states(id))

        repo.deleteTrack(work.id)
        assertTrue(list(id).slots.isEmpty())
        assertNull(list(id).nextEntryId)
    }
}
