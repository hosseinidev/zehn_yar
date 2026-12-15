package com.example

import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3AccountIsolationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `FIX-01 cross-owner CRUD mutations are strictly rejected for all entities`() = runBlocking {
        val prefsA = UserPreferencesRepository(context, "owner_a")
        val prefsB = UserPreferencesRepository(context, "owner_b")
        val repoA = ZehnYarRepository(db, prefsA, ownerId = "owner_a")
        val repoB = ZehnYarRepository(db, prefsB, ownerId = "owner_b")

        val taskIdA = repoA.createTask(TaskEntity(title = "کار خصوصی الف", priority = TaskPriority.HIGH.name))
        val noteIdA = repoA.createNote(NoteEntity(title = "یادداشت خصوصی الف", content = "محرمانه"))
        val remIdA = repoA.createReminder(
            ReminderEntity(
                taskId = taskIdA,
                title = "یادآوری خصوصی الف",
                triggerAtUtc = System.currentTimeMillis() + 3_600_000L
            )
        )
        val catIdA = repoA.createCategory("دسته الف", 0xFF112233L)
        val listIdA = repoA.createCustomList("لیست الف", "زیرعنوان الف", 0xFF445566L)
        val subIdA = repoA.addSubStep(taskIdA, "زیرمرحله الف")
        db.dailyPlanDao().insertSlots(
            listOf(
                DailyPlanSlotEntity(
                    jalaliDateKey = "1405-09-24",
                    taskId = taskIdA,
                    title = "برنامه الف",
                    startMinuteOfDay = 540,
                    durationMinutes = 30,
                    ownerId = "owner_a"
                )
            )
        )
        val slotA = db.dailyPlanDao().getPlanForDateOnce("owner_a", "1405-09-24").first()

        val taskA = repoA.getTaskById(taskIdA)!!
        val noteA = db.noteDao().getNoteByIdForOwner(noteIdA, "owner_a")!!
        val remA = repoA.getReminderById(remIdA)!!

        repoB.updateTask(taskA.copy(title = "تغییر غیرمجاز ب"))
        assertEquals("کار خصوصی الف", repoA.getTaskById(taskIdA)?.title)
        assertNull(repoB.getTaskById(taskIdA))
        assertNull(repoB.completeTaskById(taskIdA))
        repoB.deleteTaskById(taskIdA)
        assertNotNull(repoA.getTaskById(taskIdA))

        repoB.updateNote(noteA.copy(title = "یادداشت هک‌شده"))
        assertEquals("یادداشت خصوصی الف", db.noteDao().getNoteByIdForOwner(noteIdA, "owner_a")?.title)
        repoB.deleteNoteById(noteIdA)
        assertNotNull(db.noteDao().getNoteByIdForOwner(noteIdA, "owner_a"))

        repoB.updateReminder(remA.copy(title = "یادآور هک‌شده", isActive = false))
        assertEquals("یادآوری خصوصی الف", repoA.getReminderById(remIdA)?.title)
        assertTrue(repoA.getReminderById(remIdA)?.isActive == true)
        repoB.deleteReminderById(remIdA)
        assertNotNull(repoA.getReminderById(remIdA))

        assertFalse(repoB.updateCategory(TaskCategoryEntity(id = catIdA, name = "دسته ب", ownerId = "owner_a"), "تغییر نام غیرمجاز", 0xFF000000L))
        assertTrue(db.taskCategoryDao().getAllCategoriesOnce("owner_a").any { it.id == catIdA && it.name == "دسته الف" })

        assertFalse(repoB.updateCustomList(CustomTaskListEntity(id = listIdA, listKey = "CUSTOM_X", title = "تغییر لیست", ownerId = "owner_a")))
        assertTrue(db.customListDao().getAllListsOnce("owner_a").any { it.id == listIdA && it.title == "لیست الف" })

        repoB.toggleSubStep(SubStepEntity(id = subIdA, taskId = taskIdA, title = "زیرمرحله الف", isDone = false, ownerId = "owner_a"))
        repoB.deleteSubStep(subIdA)
        val stepsA = db.taskDao().getSubStepsForOwnerOnce(taskIdA, "owner_a")
        assertEquals(1, stepsA.size)
        assertFalse(stepsA.first().isDone)

        assertNull(repoB.togglePlanSlotCompleted(slotA))
        repoB.updatePlanSlot(slotA.copy(startMinuteOfDay = 600))
        val intactSlot = db.dailyPlanDao().getPlanForDateOnce("owner_a", "1405-09-24").first { it.id == slotA.id }
        assertFalse(intactSlot.isCompleted)
        assertEquals(540, intactSlot.startMinuteOfDay)
    }

    @Test
    fun `FIX-01 guest with ONLY standalone reminder triggers guest import and transfers without leakage`() = runBlocking {
        val repoGuest = ZehnYarRepository(db, UserPreferencesRepository(context, ""), ownerId = "")
        val repoA = ZehnYarRepository(db, UserPreferencesRepository(context, "acc_a"), ownerId = "acc_a")
        val repoB = ZehnYarRepository(db, UserPreferencesRepository(context, "acc_b"), ownerId = "acc_b")

        val standaloneId = repoGuest.createReminder(
            ReminderEntity(
                taskId = null,
                title = "یادآور مستقل مهمان",
                triggerAtUtc = System.currentTimeMillis() + 7_200_000L,
                repeatRule = RecurrenceRule.DAILY.name
            )
        )
        assertTrue(standaloneId > 0L)

        assertTrue(repoA.hasGuestDataToImport())
        val imported = repoA.importGuestDataToCurrentUser()
        assertEquals(1, imported)
        assertFalse(repoA.hasGuestDataToImport())

        val remForA = repoA.getReminderById(standaloneId)
        assertNotNull(remForA)
        assertEquals("acc_a", remForA?.ownerId)
        assertEquals("یادآور مستقل مهمان", remForA?.title)
        assertNull(repoB.getReminderById(standaloneId))
    }

    @Test
    fun `FIX-01 account switch cancels other owner alarms notifications and signout tears down session`() = runBlocking {
        val singletonDb = AppDatabase.getInstance(context)
        val prefsA = UserPreferencesRepository(context, "user_alpha_switch")
        val prefsB = UserPreferencesRepository(context, "user_beta_switch")
        val repoA = ZehnYarRepository(singletonDb, prefsA, ownerId = "user_alpha_switch")
        val repoB = ZehnYarRepository(singletonDb, prefsB, ownerId = "user_beta_switch")

        val futureA = System.currentTimeMillis() + 3_600_000L
        val futureB = System.currentTimeMillis() + 7_200_000L
        val remIdA = repoA.createReminder(
            ReminderEntity(title = "زنگ حساب الف", triggerAtUtc = futureA)
        )
        val remIdB = repoB.createReminder(
            ReminderEntity(title = "زنگ حساب ب", triggerAtUtc = futureB)
        )

        val scheduler = ReminderScheduler(context)
        scheduler.scheduleReminder(repoA.getReminderById(remIdA)!!)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(context, "zehnyar_reminders_sound")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("حساب الف")
            .build()
        nm.notify(remIdA.toInt(), notif)
        assertTrue(shadowOf(nm).allNotifications.isNotEmpty())

        ReminderReconciler.reconcileAll(
            context = context,
            deliverMissedNotifications = false,
            targetOwnerId = "user_beta_switch",
            enableCloudSync = false
        )
        assertNull(nm.activeNotifications.firstOrNull { it.id == remIdA.toInt() })

        val vm = MainViewModel(context, "user_alpha_switch", enableCloudSync = false)
        shadowOf(Looper.getMainLooper()).idle()
        vm.teardownSessionForSignOut()
        CloudSyncWorker.cancelForOwner(context, "user_alpha_switch")

        singletonDb.reminderDao().deleteReminderByIdForOwner(remIdA, "user_alpha_switch")
        singletonDb.reminderDao().deleteReminderByIdForOwner(remIdB, "user_beta_switch")
    }
}
