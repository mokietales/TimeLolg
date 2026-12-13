package com.mokie.timelogdemo.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Production baseline is version 7 (喵时 launch).
 *
 * From here on, every schema bump must ship an explicit [Migration] and a
 * migration test. Pre-7 installs (dev/demo phones) may still be wiped once via
 * [fallbackToDestructiveMigrationFrom]; never extend that list past 6.
 */
@Database(
    entities = [
        TrackEntity::class,
        TrackInheritanceEntity::class,
        SessionEntity::class,
        SessionTrackAllocationEntity::class,
        TaskListEntity::class,
        TaskListEntryEntity::class,
        TaskListTrackStateEntity::class
    ],
    version = 7,
    exportSchema = true
)
abstract class TimeLogDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun sessionDao(): SessionDao
    abstract fun taskListDao(): TaskListDao

    companion object {
        @Volatile
        private var INSTANCE: TimeLogDatabase? = null

        fun getInstance(context: Context): TimeLogDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TimeLogDatabase::class.java,
                    "time_log.db"
                )
                    // Wipe only pre-launch schemas. v7+ must migrate explicitly.
                    .fallbackToDestructiveMigrationFrom(true, 1, 2, 3, 4, 5, 6)
                    .addMigrations(*TimeLogMigrations.ALL)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
