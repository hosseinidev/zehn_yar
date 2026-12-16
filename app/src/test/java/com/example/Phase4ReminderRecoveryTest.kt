package com.example

import android.app.AlarmManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.UnifiedReminderService
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.ReminderScheduler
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
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4ReminderRecoveryTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var service: UnifiedReminderService

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context, "p4_recovery_user")
        repo = ZehnYarRepository(db, prefsRepo, ownerId = "p4_recovery_user")
        scheduler = ReminderScheduler(context)
        service = UnifiedReminderService(context, repo, prefsRepo, scheduler)
    }

    @After
    fun tearDown() {
        runBlocking {
            service.cleanupTestReminders()
            repo.getAllRemindersOnce().forEach { scheduler.cancelReminder(it.id) }
        }
        db.close()
    }

    @Test
    fun `ReminderScheduler reports accurate INACTIVE EXPIRED and SCHEDULED_EXACT outcomes`() {
        val now = System.currentTimeMillis()
        val inactive = ReminderEntity(id = 1L, title = "غیرفعال", triggerAtUtc = now + 60_000L, isActive = false)
        val inactiveRes = scheduler.scheduleReminder(inactive)
        assertFalse(inactiveRes.scheduled)
        assertEquals("INACTIVE", inactiveRes.stateCode)

        val expired = ReminderEntity(id = 2L, title = "منقضی", triggerAtUtc = now - 120_000L, isActive = true)
        val expiredRes = scheduler.scheduleReminder(expired)
        assertFalse(expiredRes.scheduled)
        assertEquals("EXPIRED", expiredRes.stateCode)

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val valid = ReminderEntity(
            id = 3L,
            title = "آینده",
            triggerAtUtc = now + 120_000L,
            isActive = true,
            isImportant = true,
            alertMode = ReminderAlertMode.SOUND_AND_VIBRATE.name
        )
        val inexactRes = scheduler.scheduleReminder(valid)
        assertTrue(inexactRes.scheduled)
        assertFalse(inexactRes.isExact)
        assertEquals("SCHEDULED_INEXACT", inexactRes.stateCode)
        scheduler.cancelReminder(3L)

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val validRes = scheduler.scheduleReminder(valid)
        assertTrue(validRes.scheduled)
        assertTrue(validRes.isExact)
        assertTrue(validRes.usedAlarmClock)
        assertEquals("SCHEDULED_EXACT", validRes.stateCode)
        scheduler.cancelReminder(3L)
    }

    @Test
    fun `scheduleRealTestReminder60s and cleanupTestReminders manage real Room plus AlarmManager without polluting user counts`() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val now = System.currentTimeMillis()
        val userRemId = repo.createReminder(
            ReminderEntity(
                title = "یادآور کاربر",
                triggerAtUtc = now + 600_000L,
                isActive = true,
                isTestReminder = false
            )
        )
        service.scheduleAndRecordTelemetry(repo.getReminderById(userRemId)!!, ReminderAlertMode.SOUND_AND_VIBRATE)

        val (testRem, outcome) = service.scheduleRealTestReminder60s()
        assertTrue(testRem.isTestReminder)
        assertTrue(outcome.scheduled)
        assertEquals("SCHEDULED_EXACT", testRem.schedulingState)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        assertTrue(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == testRem.triggerAtUtc })

        val healthBeforeCleanup = service.inspectHealthReport()
        assertEquals(1, healthBeforeCleanup.activeUserReminderCount)
        assertEquals(1, healthBeforeCleanup.activeTestReminderCount)
        assertEquals("یادآور کاربر", healthBeforeCleanup.nextUpcomingReminderTitle)
        assertEquals(4, healthBeforeCleanup.channelStatuses.size)
        assertNotNull(healthBeforeCleanup.lastReminderScheduledAtUtc)

        val removed = service.cleanupTestReminders()
        assertEquals(1, removed)
        assertNull(repo.getReminderById(testRem.id))
        assertFalse(shadowOf(alarmManager).scheduledAlarms.any { it.triggerAtTime == testRem.triggerAtUtc })

        val healthAfterCleanup = service.inspectHealthReport()
        assertEquals(0, healthAfterCleanup.activeTestReminderCount)
        assertEquals(1, healthAfterCleanup.activeUserReminderCount)
    }
}
