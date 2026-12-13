package com.mokie.timelogdemo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupCodecTest {
    @Test
    fun roundTrip_preservesRows() {
        val snap = BackupCodec.Snapshot(
            exportedAtMs = 1_700_000_000_000L,
            tracks = listOf(
                TrackEntity(id = 1, name = "Read", createdAtMs = 10),
                TrackEntity(id = 2, name = "Write", createdAtMs = 20)
            ),
            inheritance = listOf(TrackInheritanceEntity(childTrackId = 2, parentTrackId = 1)),
            sessions = listOf(
                SessionEntity(
                    id = 9,
                    startMs = 1000,
                    endMs = 1000 + 60_000,
                    note = "hi",
                    createdAtMs = 30,
                    pausedMs = 0
                )
            ),
            allocations = listOf(
                SessionTrackAllocationEntity(sessionId = 9, trackId = 1, durationMs = 60_000)
            ),
            taskLists = listOf(
                TaskListEntity(id = 3, name = "Day", createdAtMs = 40, isActive = true, completedCycles = 1)
            ),
            taskEntries = listOf(
                TaskListEntryEntity(
                    id = 5,
                    listId = 3,
                    trackId = 1,
                    position = 0,
                    state = TaskEntryState.DoneEarly
                )
            ),
            taskTrackStates = listOf(
                TaskListTrackStateEntity(listId = 3, trackId = 1, skipStreak = 2, idle = true)
            )
        )
        val back = BackupCodec.decode(BackupCodec.encode(snap))
        assertEquals(snap.exportedAtMs, back.exportedAtMs)
        assertEquals(snap.tracks, back.tracks)
        assertEquals(snap.inheritance, back.inheritance)
        assertEquals(snap.sessions, back.sessions)
        assertEquals(snap.allocations, back.allocations)
        assertEquals(snap.taskLists, back.taskLists)
        assertEquals(snap.taskEntries, back.taskEntries)
        assertEquals(snap.taskTrackStates, back.taskTrackStates)
    }

    @Test
    fun decode_rejectsWrongFormat() {
        val err = runCatching { BackupCodec.decode("""{"format":"nope","formatVersion":1}""") }
        assertTrue(err.exceptionOrNull() is IllegalArgumentException)
    }
}
