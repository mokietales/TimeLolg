package com.mokie.timelogdemo.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mokie.timelogdemo.tracking.TrackingSession.TrackRef

/**
 * A task list is a playlist of Tracks: an ordered queue the user works through in
 * cycles. At most one list is active (in use) at a time, and only it has a cycle in
 * progress. Other lists can be created and edited freely without disturbing it;
 * putting one in use starts that list from the top. A list is only ever put in use by
 * the user, so there may be none in use at all.
 */
@Entity(tableName = "task_lists")
data class TaskListEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAtMs: Long,
    val isActive: Boolean = false,
    /** Passes through the list that have ended; the current round is this + 1. */
    val completedCycles: Int = 0
)

/** One slot of a list. The same track may fill several slots. */
@Entity(
    tableName = "task_list_entries",
    foreignKeys = [
        ForeignKey(
            entity = TaskListEntity::class,
            parentColumns = ["id"],
            childColumns = ["listId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["listId"]),
        Index(value = ["trackId"])
    ]
)
data class TaskListEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val listId: Long,
    val trackId: Long,
    val position: Int,
    /** Where this slot stands in the list's current cycle. */
    val state: TaskEntryState = TaskEntryState.Pending
)

/** A track's skip streak and idle flag within one list. Each list keeps its own. */
@Entity(
    tableName = "task_list_track_state",
    primaryKeys = ["listId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = TaskListEntity::class,
            parentColumns = ["id"],
            childColumns = ["listId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["trackId"])]
)
data class TaskListTrackStateEntity(
    val listId: Long,
    val trackId: Long,
    val skipStreak: Int,
    val idle: Boolean
)

// ----- What the UI reads -----

data class TaskSlotView(
    val entryId: Long,
    val track: TrackRef,
    val state: TaskEntryState,
    /** The track is in this list's idle zone, so the cycle passes over the slot. */
    val idle: Boolean
)

data class TaskListView(
    val id: Long,
    val name: String,
    val isActive: Boolean,
    /** 1-based number of the cycle in progress. */
    val round: Int,
    val slots: List<TaskSlotView>,
    /** The slot the cycle is waiting on; null when the list is empty or every task is idle. */
    val nextEntryId: Long?,
    /** Tracks in the idle zone, in list order. */
    val idleTracks: List<TrackRef>
) {
    val next: TaskSlotView? get() = slots.firstOrNull { it.entryId == nextEntryId }
}

/** What a skip or reset did beyond moving the cycle along. */
data class TaskListChange(
    /** Names of tracks this change pushed into the idle zone. */
    val newlyIdle: List<String> = emptyList(),
    /** Set when the change ended a cycle: the round that just began. */
    val startedRound: Int? = null
)
