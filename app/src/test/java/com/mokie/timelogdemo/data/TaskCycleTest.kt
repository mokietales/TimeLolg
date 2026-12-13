package com.mokie.timelogdemo.data

import com.mokie.timelogdemo.data.TaskEntryState.Done
import com.mokie.timelogdemo.data.TaskEntryState.DoneEarly
import com.mokie.timelogdemo.data.TaskEntryState.IdleSkipped
import com.mokie.timelogdemo.data.TaskEntryState.Passed
import com.mokie.timelogdemo.data.TaskEntryState.Pending
import com.mokie.timelogdemo.data.TaskEntryState.Skipped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCycleTest {

    private val a = 1L
    private val b = 2L
    private val c = 3L

    /** A fresh cycle whose slots get entry ids 1, 2, 3… in order. */
    private fun cycle(vararg tracks: Long) = TaskCycle(
        completedCycles = 0,
        slots = tracks.mapIndexed { i, trackId -> TaskCycle.Slot(entryId = i + 1L, trackId = trackId) }
    )

    private fun TaskCycle.states() = slots.map { it.state }
    private fun TaskCycle.record(vararg tracks: Long) = recorded(tracks.toSet()).cycle
    private fun TaskCycle.skip() = skipNext().cycle

    // ----- Doing things in and out of turn -----

    @Test
    fun recordingTheNextTask_marksItDoneAndMovesOn() {
        val after = cycle(a, b).record(a)
        assertEquals(listOf(Done, Pending), after.states())
        assertEquals(b, after.next?.trackId)
    }

    @Test
    fun recordingOutOfTurn_marksOneWaitingSlotPerRecord_andNeverMoreThanTheListHolds() {
        var cur = cycle(a, b, c, b, b)
        cur = cur.record(b)
        assertEquals(listOf(Pending, DoneEarly, Pending, Pending, Pending), cur.states())
        cur = cur.record(b)
        assertEquals(listOf(Pending, DoneEarly, Pending, DoneEarly, Pending), cur.states())
        cur = cur.record(b)
        val full = listOf(Pending, DoneEarly, Pending, DoneEarly, DoneEarly)
        assertEquals(full, cur.states())
        // No waiting slot of b is left, so a fourth record marks nothing.
        assertEquals(full, cur.record(b).states())
        assertEquals(a, cur.next?.trackId)
    }

    @Test
    fun aRecordForATrackNotInTheList_changesNothing() {
        val start = cycle(a, b)
        assertEquals(start, start.record(c))
    }

    @Test
    fun aSessionThatCoversTheNextTask_finishesThatSlotAndTouchesNothingFurtherDown() {
        val after = cycle(a, b, c, a).record(a, c)
        assertEquals(listOf(Done, Pending, Pending, Pending), after.states())
        assertEquals(b, after.next?.trackId)
    }

    @Test
    fun aSessionAcrossSeveralTracksOutOfTurn_marksEachOfThemEarly() {
        val after = cycle(a, b, c).record(b, c)
        assertEquals(listOf(Pending, DoneEarly, DoneEarly), after.states())
    }

    @Test
    fun aDoneEarlySlot_canBeWavedThroughForFree() {
        val atEarly = cycle(a, b, a).record(b).record(a)
        assertEquals(DoneEarly, atEarly.next?.state)
        val after = atEarly.skip()
        assertEquals(listOf(Done, Passed, Pending), after.states())
        assertTrue(after.standing.isEmpty())
    }

    @Test
    fun aDoneEarlySlot_canBeDoneAgainInPlace() {
        val after = cycle(a, b, a).record(b).record(a).record(b)
        assertEquals(listOf(Done, Done, Pending), after.states())
    }

    // ----- Wrapping -----

    @Test
    fun finishingTheLastSlot_rollsIntoTheNextCycle() {
        val outcome = cycle(a, b).record(a).recorded(setOf(b))
        assertTrue(outcome.wrapped)
        assertEquals(1, outcome.cycle.completedCycles)
        assertEquals(listOf(Pending, Pending), outcome.cycle.states())
        assertEquals(a, outcome.cycle.next?.trackId)
    }

    @Test
    fun anEmptyList_hasNothingNextAndNeverWraps() {
        val outcome = cycle().settled()
        assertNull(outcome.cycle.next)
        assertFalse(outcome.wrapped)
        assertEquals(cycle(), cycle().skip())
    }

    // ----- Skipping and the idle zone -----

    @Test
    fun threeSkipsInARow_sendTheTrackIdle_andItsSlotsArePassedOver() {
        var cur = cycle(a, b)
        repeat(2) { cur = cur.skip().record(b) }       // a skipped in two cycles running
        assertEquals(TaskCycle.Standing(skipStreak = 2), cur.standing[a])

        val third = cur.skipNext()
        assertEquals(listOf(a), third.newlyIdle)
        assertTrue(third.cycle.isIdle(a))

        // Next cycle: a's slot is still in the list but the cursor goes straight to b.
        val nextCycle = third.cycle.record(b)
        assertEquals(listOf(IdleSkipped, Pending), nextCycle.states())
        assertEquals(b, nextCycle.next?.trackId)
    }

    @Test
    fun aTrackThatGoesIdleMidCycle_hasItsRemainingSlotsPassedOver() {
        val outcome = cycle(a, a, a, a, b).skip().skip().skipNext()
        assertEquals(listOf(a), outcome.newlyIdle)
        assertEquals(listOf(Skipped, Skipped, Skipped, IdleSkipped, Pending), outcome.cycle.states())
        assertEquals(b, outcome.cycle.next?.trackId)
    }

    @Test
    fun aRecordClearsTheSkipStreak() {
        var cur = cycle(a, b)
        repeat(2) { cur = cur.skip().record(b) }
        cur = cur.record(a).record(b)                  // a done: streak back to zero
        val outcome = cur.skipNext()
        assertTrue(outcome.newlyIdle.isEmpty())
        assertEquals(TaskCycle.Standing(skipStreak = 1), outcome.cycle.standing[a])
    }

    @Test
    fun aRecordBringsAnIdleTrackBack() {
        var cur = cycle(a, b)
        repeat(3) { cur = cur.skip().record(b) }
        assertTrue(cur.isIdle(a))
        assertEquals(listOf(IdleSkipped, Pending), cur.states())

        // Its slot this cycle was already passed, so there is nothing to mark early…
        val revived = cur.record(a)
        assertFalse(revived.isIdle(a))
        assertEquals(listOf(IdleSkipped, Pending), revived.states())
        // …but it is back in the queue from the next cycle on.
        assertEquals(a, revived.record(b).next?.trackId)
    }

    @Test
    fun recordingAnIdleTrack_marksEarlyASlotTheCursorHasNotReached() {
        val idleA = TaskCycle(
            completedCycles = 0,
            slots = cycle(b, c, a).slots,
            standing = mapOf(a to TaskCycle.Standing(skipStreak = 3, idle = true))
        )
        val after = idleA.record(a)
        assertFalse(after.isIdle(a))
        assertEquals(listOf(Pending, Pending, DoneEarly), after.states())
        assertEquals(b, after.next?.trackId)
    }

    @Test
    fun aListWhereEverythingIsIdle_staysPutInsteadOfLoopingForever() {
        var cur = cycle(a)
        repeat(3) { cur = cur.skip() }
        assertTrue(cur.isIdle(a))
        assertNull(cur.next)
        assertEquals(2, cur.completedCycles)           // the third skip had nowhere to roll to

        val revived = cur.recorded(setOf(a))
        assertTrue(revived.wrapped)
        assertEquals(a, revived.cycle.next?.trackId)
    }

    // ----- Reset and restart -----

    @Test
    fun reset_countsOneSkipForEveryTaskNotDoneThisCycle() {
        val outcome = cycle(a, b, c, c).record(a).skip().reset()
        val after = outcome.cycle
        assertEquals(listOf(Pending, Pending, Pending, Pending), after.states())
        assertEquals(0, after.completedCycles)
        assertNull(after.standing[a])                                   // done this cycle
        assertEquals(TaskCycle.Standing(skipStreak = 2), after.standing[b])   // skipped by hand, then again by the reset
        assertEquals(TaskCycle.Standing(skipStreak = 1), after.standing[c])   // one skip, however many slots it has
        assertTrue(outcome.newlyIdle.isEmpty())
    }

    @Test
    fun reset_doesNotChargeATaskDoneEarly_evenOnceItsSlotWasWavedThrough() {
        val marked = cycle(a, b, c).record(b)
        assertNull(marked.reset().cycle.standing[b])

        val waved = marked.record(a).skip()
        assertEquals(listOf(Done, Passed, Pending), waved.states())
        val after = waved.reset().cycle
        assertNull(after.standing[b])
        assertEquals(TaskCycle.Standing(skipStreak = 1), after.standing[c])
    }

    @Test
    fun reset_ofAnUntouchedCycle_stillCountsASkipForEveryTask() {
        var cur = cycle(a, b)
        repeat(2) { cur = cur.reset().cycle }
        assertEquals(TaskCycle.Standing(skipStreak = 2), cur.standing[a])
        assertEquals(TaskCycle.Standing(skipStreak = 2), cur.standing[b])

        val third = cur.reset()
        assertEquals(listOf(a, b), third.newlyIdle)
        assertNull(third.cycle.next)
    }

    @Test
    fun reset_leavesAnIdleTaskAlone() {
        val idleA = TaskCycle(
            completedCycles = 0,
            slots = cycle(a, b).slots,
            standing = mapOf(a to TaskCycle.Standing(skipStreak = 3, idle = true))
        )
        val outcome = idleA.reset()
        assertEquals(TaskCycle.Standing(skipStreak = 3, idle = true), outcome.cycle.standing[a])
        assertTrue(outcome.newlyIdle.isEmpty())
    }

    @Test
    fun reset_canTipATaskIntoTheIdleZone() {
        var cur = cycle(a, b)
        repeat(2) { cur = cur.skip().record(b) }
        val outcome = cur.record(b).reset()            // b done early, a still waiting
        assertEquals(listOf(a), outcome.newlyIdle)
        assertEquals(b, outcome.cycle.next?.trackId)
    }

    @Test
    fun restart_clearsProgressButKeepsStreaksAndCostsNothing() {
        val progressed = cycle(a, b, c).skip().record(b)
        val after = progressed.restart().cycle
        assertEquals(listOf(Pending, Pending, Pending), after.states())
        assertEquals(progressed.standing, after.standing)
        assertEquals(TaskCycle.Standing(skipStreak = 1), after.standing[a])
    }

    // ----- Weighted order -----

    @Test
    fun spreadByWeight_spacesRepeatsEvenly() {
        assertEquals(listOf(a, b, a, c, b, a), spreadByWeight(listOf(a to 3, b to 2, c to 1)))
        assertEquals(listOf(a, b, a, b), spreadByWeight(listOf(a to 2, b to 2)))
        assertEquals(listOf(a, b, c), spreadByWeight(listOf(a to 1, b to 1, c to 1)))
    }

    @Test
    fun spreadByWeight_keepsEveryCountAndNeverPutsAHeavyTaskBackToBackWhenItCanBeAvoided() {
        val order = spreadByWeight(listOf(a to 4, b to 3, c to 1))
        assertEquals(mapOf(a to 4, b to 3, c to 1), order.groupingBy { it }.eachCount())
        assertTrue(order.zipWithNext().none { (x, y) -> x == y })
    }

    @Test
    fun spreadByWeight_dropsZeroWeights() {
        assertEquals(listOf(a), spreadByWeight(listOf(a to 1, b to 0)))
        assertTrue(spreadByWeight(emptyList()).isEmpty())
    }
}
