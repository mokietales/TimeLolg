package com.mokie.timelogdemo.data

import androidx.room.migration.Migration

/**
 * Ordered Room migrations for post-launch schema bumps.
 *
 * Baseline: version 7. When bumping the @Database version, add Migration(from, to)
 * here and cover it with a MigrationTest. Do not re-enable destructive migration
 * for versions ≥ 7.
 */
object TimeLogMigrations {
    val ALL: Array<Migration> = emptyArray()
}
