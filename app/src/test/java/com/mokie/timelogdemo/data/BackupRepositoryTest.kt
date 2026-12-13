package com.mokie.timelogdemo.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mokie.timelogdemo.tracking.TrackingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupRepositoryTest {
    private lateinit var db: TimeLogDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repo: TimeLogRepository
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, TimeLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(SupervisorJob() + dispatcher)
        repo = TimeLogRepository(db, TrackingSession(context).also { it.clear() }, scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun exportImport_roundTripThroughRepository() = runBlocking {
        val read = repo.ensureTrack("Read")!!
        val write = repo.ensureTrack("Write")!!
        repo.addParent(childId = write.id, parentId = read.id)
        assertTrue(
            repo.insertManualSession(
                startMs = 1_000L,
                durationMs = 120_000L,
                note = "session",
                allocMs = mapOf(read.id to 120_000L)
            )
        )
        val listId = repo.createTaskList("Day")!!
        repo.activateTaskList(listId)
        repo.addTasks(listId, listOf(read.id))

        val json = repo.exportBackupJson()
        db.clearAllTables()
        assertEquals(0, db.trackDao().getAllTracks().size)

        assertTrue(repo.importBackupJson(json).isSuccess)
        assertEquals(listOf("Read", "Write"), db.trackDao().getAllTracks().map { it.name })
        assertEquals(1, db.sessionDao().getAllSessions().size)
        assertEquals(1, db.taskListDao().getLists().size)
        assertEquals(1, db.taskListDao().getAllEntries().size)
    }
}
