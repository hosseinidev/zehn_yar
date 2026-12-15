package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.SyncState
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.FirestoreNoteRecord
import com.example.core.data.remote.FirestoreTaskRecord
import com.example.core.data.remote.RemoteSyncClient
import com.example.core.data.repo.ZehnYarRepository
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3CloudSyncRegressionTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val trackedRepos = mutableListOf<ZehnYarRepository>()

    private fun trackRepo(repo: ZehnYarRepository): ZehnYarRepository {
        trackedRepos.add(repo)
        return repo
    }

    private class FakeRemoteSyncClient : RemoteSyncClient {
        val tasks = ConcurrentHashMap<String, TaskEntity>()
        val notes = ConcurrentHashMap<String, NoteEntity>()
        val failNextOps = AtomicBoolean(false)
        val simulateDelayMs = AtomicInteger(0)
        val opLog = mutableListOf<String>()

        override suspend fun taskExists(docId: String, expectedUid: String): Result<Boolean> {
            if (failNextOps.get()) return Result.failure(RuntimeException("Offline"))
            return Result.success(tasks["$expectedUid:$docId"] != null)
        }

        override suspend fun noteExists(docId: String, expectedUid: String): Result<Boolean> {
            if (failNextOps.get()) return Result.failure(RuntimeException("Offline"))
            return Result.success(notes["$expectedUid:$docId"] != null)
        }

        override suspend fun createTask(task: TaskEntity, expectedUid: String): Result<Unit> {
            val d = simulateDelayMs.get()
            if (d > 0) delay(d.toLong())
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            synchronized(opLog) { opLog.add("createTask:${task.syncId}:rev${task.syncRevision}") }
            tasks["$expectedUid:${task.syncId}"] = task
            return Result.success(Unit)
        }

        override suspend fun updateTask(task: TaskEntity, expectedUid: String): Result<Unit> {
            val d = simulateDelayMs.get()
            if (d > 0) delay(d.toLong())
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            synchronized(opLog) { opLog.add("updateTask:${task.syncId}:rev${task.syncRevision}") }
            val key = "$expectedUid:${task.syncId}"
            if (!tasks.containsKey(key)) {
                return Result.failure(FirebaseFirestoreException("Missing", FirebaseFirestoreException.Code.NOT_FOUND))
            }
            tasks[key] = task
            return Result.success(Unit)
        }

        override suspend fun deleteTask(docId: String, expectedUid: String): Result<Unit> {
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            synchronized(opLog) { opLog.add("deleteTask:$docId") }
            tasks.remove("$expectedUid:$docId")
            return Result.success(Unit)
        }

        override suspend fun createNote(note: NoteEntity, expectedUid: String): Result<Unit> {
            val d = simulateDelayMs.get()
            if (d > 0) delay(d.toLong())
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            notes["$expectedUid:${note.syncId}"] = note
            return Result.success(Unit)
        }

        override suspend fun updateNote(note: NoteEntity, expectedUid: String): Result<Unit> {
            val d = simulateDelayMs.get()
            if (d > 0) delay(d.toLong())
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            notes["$expectedUid:${note.syncId}"] = note
            return Result.success(Unit)
        }

        override suspend fun deleteNote(docId: String, expectedUid: String): Result<Unit> {
            if (failNextOps.get()) return Result.failure(RuntimeException("Network down"))
            notes.remove("$expectedUid:$docId")
            return Result.success(Unit)
        }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        trackedRepos.forEach { it.close() }
        trackedRepos.clear()
        db.close()
    }

    @Test
    fun `FIX-02 cache or pending snapshot never deletes newly edited local Task or Note and tombstone survives`() = runBlocking {
        val fakeRemote = FakeRemoteSyncClient()
        val prefs = UserPreferencesRepository(context, "uid_1")
        val repo = trackRepo(ZehnYarRepository(db, prefs, ownerId = "uid_1", remoteSync = fakeRemote, autoTriggerBackgroundSync = false))

        val taskId = repo.createTask(TaskEntity(title = "تسک مهم من"))
        repo.addSubStep(taskId, "زیرمرحله اول")
        repo.createReminder(ReminderEntity(taskId = taskId, title = "یادآور مهم", triggerAtUtc = 9_999_999_999_999L))

        val noteId = repo.createNote(NoteEntity(title = "یادداشت مهم", content = "نسخه اولیه"))
        assertTrue(repo.flushPendingCloudSync())

        val syncedTask = repo.getTaskById(taskId)!!
        val syncedNote = db.noteDao().getNoteByIdForOwner(noteId, "uid_1")!!

        // 1. Stale cache snapshot missing both records MUST NOT delete local records
        repo.applyCloudTasksSnapshot(emptyList(), isFromCache = true, hasPendingWrites = false)
        repo.applyCloudNotesSnapshot(emptyList(), isFromCache = true, hasPendingWrites = false)
        assertNotNull(repo.getTaskById(taskId))
        assertNotNull(db.noteDao().getNoteByIdForOwner(noteId, "uid_1"))

        // 2. Local edit increments syncRevision -> even server-confirmed empty snapshot preserves new edit (CAS revision guard)
        fakeRemote.failNextOps.set(true)
        repo.updateTask(syncedTask.copy(title = "ویرایش محلی جدید تسک"))
        repo.updateNote(syncedNote.copy(content = "ویرایش محلی جدید یادداشت"))

        // Server says record absent with old snapshot while local is PENDING_UPSERT -> preserved!
        repo.applyCloudTasksSnapshot(emptyList(), isFromCache = false, hasPendingWrites = false)
        repo.applyCloudNotesSnapshot(emptyList(), isFromCache = false, hasPendingWrites = false)
        assertEquals("ویرایش محلی جدید تسک", repo.getTaskById(taskId)?.title)
        assertEquals("ویرایش محلی جدید یادداشت", db.noteDao().getNoteByIdForOwner(noteId, "uid_1")?.content)
        fakeRemote.failNextOps.set(false)

        // 3. Offline deletion creates tombstone that prevents stale cloud snapshot resurrection and then deletes remotely on reconnect
        val currentTask = repo.getTaskById(taskId)!!
        fakeRemote.failNextOps.set(true)
        repo.deleteTaskById(currentTask.id)
        repo.applyCloudTasksSnapshot(
            listOf(FirestoreTaskRecord(id = currentTask.syncId, userId = "uid_1", title = "تسک قدیمی", isDeleted = false)),
            isFromCache = false,
            hasPendingWrites = false
        )
        assertNull(repo.getTaskById(taskId))

        // Reconnect flushes delete tombstone and cleans up reminders cleanly
        fakeRemote.failNextOps.set(false)
        assertTrue(repo.flushPendingCloudSync())
        assertNull(fakeRemote.tasks["uid_1:${currentTask.syncId}"])
        assertNull(db.taskDao().getTaskByIdIncludingDeletedForOwner(taskId, "uid_1"))
    }

    @Test
    fun `FIX-03 cross-device numeric ID 1 on Device A and Device B stay independent without overwrite or cross-delete`() = runBlocking {
        val prefs = UserPreferencesRepository(context, "same_user")
        val repoA = ZehnYarRepository(db, prefs, ownerId = "same_user")

        // Local Device A has Task id=1 with UUID t_deviceA_1
        val localId = repoA.createTask(TaskEntity(title = "کار دستگاه A", syncId = "t_deviceA_1"))
        val localNoteId = repoA.createNote(NoteEntity(title = "یادداشت دستگاه A", content = "محتوای A", syncId = "n_deviceA_1"))
        assertEquals(1L, localId)
        assertEquals(1L, localNoteId)
        // Mark local as SYNCED as if it came from device A sync
        db.taskDao().updateTask(repoA.getTaskById(localId)!!.copy(syncState = SyncState.SYNCED.name, hasSyncedRemotely = true))
        db.noteDao().updateNote(db.noteDao().getNoteByIdForOwner(localNoteId, "same_user")!!.copy(syncState = SyncState.SYNCED.name, hasSyncedRemotely = true))

        // Remote Device B had an unrelated legacy doc "task_1" and "note_1" -> MUST NOT collide with local numeric id=1!
        repoA.applyCloudTasksSnapshot(
            listOf(
                FirestoreTaskRecord(id = "t_deviceA_1", userId = "same_user", title = "کار دستگاه A"),
                FirestoreTaskRecord(id = "task_1", userId = "same_user", title = "کار دستگاه B (شناسه ۱)")
            )
        )
        repoA.applyCloudNotesSnapshot(
            listOf(
                FirestoreNoteRecord(id = "n_deviceA_1", userId = "same_user", title = "یادداشت دستگاه A", content = "محتوای A"),
                FirestoreNoteRecord(id = "note_1", userId = "same_user", title = "یادداشت دستگاه B", content = "محتوای B")
            )
        )

        val allTasks = repoA.getActiveTasksOnce()
        val allNotes = db.noteDao().getAllNotesIncludingDeletedOnce("same_user")
        assertEquals(2, allTasks.size)
        assertEquals(2, allNotes.size)
        assertTrue(allTasks.any { it.title == "کار دستگاه A" && it.syncId == "t_deviceA_1" })
        assertTrue(allTasks.any { it.title == "کار دستگاه B (شناسه ۱)" && it.syncId == "task_1" })

        // Deleting Device B's doc on cloud does NOT delete Device A's doc
        repoA.applyCloudTasksSnapshot(
            listOf(FirestoreTaskRecord(id = "t_deviceA_1", userId = "same_user", title = "کار دستگاه A"))
        )
        assertEquals(1, repoA.getActiveTasksOnce().size)
        assertEquals("کار دستگاه A", repoA.getActiveTasksOnce().first().title)
    }

    @Test
    fun `FIX-03 unknown remote presence after migration checks existence before create and promotes legacyRemoteDocId`() = runBlocking {
        val fakeRemote = FakeRemoteSyncClient()
        val prefs = UserPreferencesRepository(context, "uid_mig")
        val repo = ZehnYarRepository(db, prefs, ownerId = "uid_mig", remoteSync = fakeRemote)

        // Pre-populate legacy doc "task_77" remotely
        val legacyRemote = TaskEntity(
            id = 77L,
            ownerId = "uid_mig",
            syncId = "task_77",
            title = "قدیمی اما موجود در سرور"
        )
        fakeRemote.tasks["uid_mig:task_77"] = legacyRemote

        // Local record migrated offline from v3->v4->v5 with remotePresenceUnknown=true & legacyRemoteDocId="task_77"
        val insertedId = db.taskDao().insertTask(
            TaskEntity(
                ownerId = "uid_mig",
                syncId = "legacy-task-77-1000",
                legacyRemoteDocId = "task_77",
                title = "نسخه آفلاین ویرایش‌شده",
                syncState = SyncState.PENDING_UPSERT.name,
                hasSyncedRemotely = false,
                remotePresenceUnknown = true
            )
        )

        assertTrue(repo.flushPendingCloudSync())
        val resolved = repo.getTaskById(insertedId)!!
        assertEquals("task_77", resolved.syncId)
        assertTrue(resolved.hasSyncedRemotely)
        assertFalse(resolved.remotePresenceUnknown)
        assertEquals("نسخه آفلاین ویرایش‌شده", fakeRemote.tasks["uid_mig:task_77"]?.title)
        assertTrue(fakeRemote.opLog.contains("updateTask:task_77:rev1"))
    }

    @Test
    fun `FIX-04 SyncLockRegistry serializes concurrent ViewModel and Worker syncs without overwriting new edit`() = runBlocking {
        val fakeRemote = FakeRemoteSyncClient().apply { simulateDelayMs.set(120) }
        val prefs = UserPreferencesRepository(context, "uid_race")
        val viewModelRepo = trackRepo(ZehnYarRepository(db, prefs, ownerId = "uid_race", remoteSync = fakeRemote, autoTriggerBackgroundSync = false))
        val workerRepo = trackRepo(ZehnYarRepository(db, prefs, ownerId = "uid_race", remoteSync = fakeRemote, autoTriggerBackgroundSync = false))

        val taskId = viewModelRepo.createTask(TaskEntity(title = "عنوان اولیه"))
        val initialTask = viewModelRepo.getTaskById(taskId)!!

        // Launch concurrent flushes on two separate repository instances (ViewModel + Worker)
        val syncJob = async { workerRepo.flushPendingCloudSync() }
        delay(30)
        // Edit locally while createTask upload is in flight (syncRevision bumps from 1 -> 2)
        viewModelRepo.updateTask(initialTask.copy(title = "عنوان ویرایش‌شده حین همگام‌سازی"))

        awaitAll(syncJob)

        // Because CAS checked revision==1 against rev==2, the record remained PENDING_UPSERT!
        // A follow-up sync uploads the latest revision 2 title cleanly.
        val afterFirstFlush = viewModelRepo.getTaskById(taskId)!!
        assertEquals(SyncState.PENDING_UPSERT.name, afterFirstFlush.syncState)
        assertTrue(afterFirstFlush.hasSyncedRemotely)

        assertTrue(viewModelRepo.flushPendingCloudSync())
        val finalLocal = viewModelRepo.getTaskById(taskId)!!
        assertEquals(SyncState.SYNCED.name, finalLocal.syncState)
        assertEquals("عنوان ویرایش‌شده حین همگام‌سازی", fakeRemote.tasks["uid_race:${finalLocal.syncId}"]?.title)
    }

    @Test
    fun `FIX-10 completedAtUtc roundtrips across cloud sync even for unscheduled tasks`() = runBlocking {
        val fakeRemote = FakeRemoteSyncClient()
        val prefsA = UserPreferencesRepository(context, "uid_comp")
        val deviceARepo = trackRepo(ZehnYarRepository(db, prefsA, ownerId = "uid_comp", remoteSync = fakeRemote, autoTriggerBackgroundSync = false))

        val completedAt = 1_765_432_100_000L
        val t1 = deviceARepo.createTask(TaskEntity(title = "کار بدون ساعت زمان‌بندی"))
        deviceARepo.completeTaskById(t1)
        val doneLocal = deviceARepo.getTaskById(t1)!!.copy(completedAtUtc = completedAt)
        db.taskDao().updateTask(doneLocal)
        assertTrue(deviceARepo.flushPendingCloudSync())

        val uploaded = fakeRemote.tasks["uid_comp:${doneLocal.syncId}"]!!
        assertEquals(completedAt, uploaded.completedAtUtc)
        assertEquals(TaskStatus.DONE.name, uploaded.status)

        // Device B (fresh in-memory Room DB) pulls cloud snapshot and preserves completedAtUtc accurately
        val dbB = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val deviceBRepo = trackRepo(ZehnYarRepository(dbB, prefsA, ownerId = "uid_comp"))
        deviceBRepo.applyCloudTasksSnapshot(
            listOf(
                FirestoreTaskRecord(
                    id = uploaded.syncId,
                    userId = "uid_comp",
                    title = uploaded.title,
                    status = TaskStatus.DONE.name,
                    scheduledAtUtc = null,
                    completedAtUtc = completedAt,
                    syncRevision = uploaded.syncRevision,
                    updatedAt = Timestamp(Date(completedAt))
                )
            )
        )
        val restoredOnDeviceB = deviceBRepo.getAllTasksOnce().first()
        assertEquals(TaskStatus.DONE.name, restoredOnDeviceB.status)
        assertEquals(completedAt, restoredOnDeviceB.completedAtUtc)
        assertNull(restoredOnDeviceB.scheduledAtUtc)
        deviceBRepo.close()
        dbB.close()
    }
}
