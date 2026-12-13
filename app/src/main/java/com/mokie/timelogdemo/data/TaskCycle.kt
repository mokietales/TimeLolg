package com.mokie.timelogdemo.data

/** Where one slot of a task list stands in the current cycle. */
enum class TaskEntryState {
    /** Not reached yet. */
    Pending,

    /** 提前做过: its track was recorded before the cycle got here. Still waiting on a choice. */
    DoneEarly,

    /** Its track was recorded while this slot was next. */
    Done,

    /** The user skipped it. Counts toward the track's skip streak. */
    Skipped,

    /** A [DoneEarly] slot the user waved through. Costs nothing. */
    Passed,

    /** Passed over automatically because its track is idle. */
    IdleSkipped;

    /** The cycle has not moved past this slot. */
    val isOpen: Boolean get() = this == Pending || this == DoneEarly
}

/**
 * The rules of working through a task list, as pure data in and out.
 *
 * A cycle walks the slots in order. The first open slot whose track is not idle is
 * "next". Every operation returns a settled cycle: idle slots in front of the cursor
 * are passed over, and a cycle with nothing left open rolls into the next one.
 *
 * Skip streaks and idle flags ([standing]) belong to the list, not the cycle, so they
 * survive a wrap, a reset and a switch away.
 */
data class TaskCycle(
    val completedCycles: Int,
    val slots: List<Slot>,
    val standing: Map<Long, Standing> = emptyMap()
) {
    data class Slot(
        val entryId: Long,
        val trackId: Long,
        val state: TaskEntryState = TaskEntryState.Pending
    )

    data class Standing(val skipStreak: Int = 0, val idle: Boolean = false)

    data class Outcome(
        val cycle: TaskCycle,
        /** Tracks this operation pushed into the idle zone. */
        val newlyIdle: List<Long> = emptyList(),
        /** The operation ended a cycle and began the next. */
        val wrapped: Boolean = false
    )

    fun isIdle(trackId: Long): Boolean = standing[trackId]?.idle == true

    val next: Slot? get() = slots.firstOrNull { it.state.isOpen && !isIdle(it.trackId) }

    /**
     * Skip the next slot. Skipping a [TaskEntryState.DoneEarly] slot is free; any other
     * skip extends the track's streak, and [IDLE_AFTER_SKIPS] in a row sends it idle.
     */
    fun skipNext(): Outcome {
        val target = next ?: return Outcome(this)
        if (target.state == TaskEntryState.DoneEarly) {
            return withState(target.entryId, TaskEntryState.Passed).settled()
        }
        val streak = (standing[target.trackId]?.skipStreak ?: 0) + 1
        val idle = streak >= IDLE_AFTER_SKIPS
        return withState(target.entryId, TaskEntryState.Skipped)
            .copy(standing = standing + (target.trackId to Standing(streak, idle)))
            .settled(newlyIdle = if (idle) listOf(target.trackId) else emptyList())
    }

    /**
     * A new session was recorded against [trackIds], by any route.
     *
     * A fresh record clears those tracks' streaks and brings them out of the idle zone.
     * If the next slot is one of them, that slot is done and nothing further down the
     * list is touched. Otherwise the work was done out of turn: each recorded track
     * marks its first slot still pending as done early — one slot per record, never
     * more than the list holds.
     */
    fun recorded(trackIds: Set<Long>): Outcome {
        val revived = copy(standing = standing - trackIds)
        val done = revived.next?.takeIf { it.trackId in trackIds }
        val early = if (done != null) emptySet() else trackIds.mapNotNull { trackId ->
            revived.slots.firstOrNull { it.trackId == trackId && it.state == TaskEntryState.Pending }?.entryId
        }.toSet()
        val marked = revived.slots.map { slot ->
            when (slot.entryId) {
                done?.entryId -> slot.copy(state = TaskEntryState.Done)
                in early -> slot.copy(state = TaskEntryState.DoneEarly)
                else -> slot
            }
        }
        return revived.copy(slots = marked).settled()
    }

    /**
     * Abandon the cycle and start it again. Every track that was not done even once
     * this cycle takes one skip for it, on top of any skips it already took. Done early
     * counts as done, so a slot waved through for free costs nothing here either.
     */
    fun reset(): Outcome {
        var updated = standing
        val newlyIdle = mutableListOf<Long>()
        for ((trackId, group) in slots.groupBy { it.trackId }) {
            val was = standing[trackId] ?: Standing()
            if (was.idle) continue
            val done = group.any {
                it.state == TaskEntryState.Done ||
                    it.state == TaskEntryState.DoneEarly ||
                    it.state == TaskEntryState.Passed
            }
            if (done) continue
            val streak = was.skipStreak + 1
            val idle = streak >= IDLE_AFTER_SKIPS
            updated = updated + (trackId to Standing(streak, idle))
            if (idle) newlyIdle += trackId
        }
        return copy(slots = slots.map { it.copy(state = TaskEntryState.Pending) }, standing = updated)
            .settled(newlyIdle)
    }

    /** Start the cycle again at no cost, e.g. when this list is made the active one. */
    fun restart(): Outcome = cleared().settled()

    /** No cycle in progress: every slot back to pending. How a list rests while not in use. */
    fun cleared(): TaskCycle = copy(slots = slots.map { it.copy(state = TaskEntryState.Pending) })

    /** Apply the standing rules without any other change, e.g. after the slots were edited. */
    fun settled(newlyIdle: List<Long> = emptyList()): Outcome {
        var current = passIdleSlots(slots)
        var wrapped = false
        // A list whose tasks are all idle has nothing to roll over into, so it stays put.
        if (current.isNotEmpty() && current.none { it.state.isOpen } && current.any { !isIdle(it.trackId) }) {
            current = passIdleSlots(current.map { it.copy(state = TaskEntryState.Pending) })
            wrapped = true
        }
        return Outcome(
            cycle = copy(
                completedCycles = completedCycles + if (wrapped) 1 else 0,
                slots = current
            ),
            newlyIdle = newlyIdle,
            wrapped = wrapped
        )
    }

    /** Idle slots ahead of the first slot the cycle can actually stop on are passed over. */
    private fun passIdleSlots(slots: List<Slot>): List<Slot> {
        val out = slots.toMutableList()
        for (i in out.indices) {
            val slot = out[i]
            if (!slot.state.isOpen) continue
            if (!isIdle(slot.trackId)) break
            out[i] = slot.copy(state = TaskEntryState.IdleSkipped)
        }
        return out
    }

    private fun withState(entryId: Long, state: TaskEntryState): TaskCycle =
        copy(slots = slots.map { if (it.entryId == entryId) it.copy(state = state) else it })

    companion object {
        /** Consecutive skips after which a track goes idle in a list. */
        const val IDLE_AFTER_SKIPS = 3
    }
}

/**
 * Lay tracks out so each appears [weight][Pair.second] times, spread as evenly as the
 * counts allow (smooth weighted round-robin). Ties go to the track listed first.
 * `[(A, 3), (B, 2), (C, 1)]` gives `A B A C B A`.
 */
fun spreadByWeight(weights: List<Pair<Long, Int>>): List<Long> {
    val live = weights.filter { it.second > 0 }
    val total = live.sumOf { it.second }
    val credit = IntArray(live.size)
    return List(total) {
        for (i in live.indices) credit[i] += live[i].second
        val pick = credit.indices.maxByOrNull { credit[it] }!!
        credit[pick] -= total
        live[pick].first
    }
}
