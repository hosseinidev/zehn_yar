package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ReminderHealthReport
import com.example.core.data.repo.UnifiedReminderService
import com.example.core.data.repo.ZehnYarRepository
import com.example.reminders.NotificationChannelHealth
import com.example.reminders.ReminderAlarmActivity
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderCapabilities
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderNotificationPresenter
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderScheduler
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.ReminderDraft
import com.example.ui.screens.ReminderGlassCard
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.theme.ZehnYarTheme
import com.example.voice.OfflineModelDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class Phase42ReminderReliabilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var db: AppDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var repo: ZehnYarRepository
    private lateinit var scheduler: ReminderScheduler
    private lateinit var notificationManager: NotificationManager
    private lateinit var alarmManager: AlarmManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ReminderScheduler.exactAlarmSecurityExceptionHookForTest = null
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
        ReminderConstants.clearChannelRegistryForTest(context)
        ReminderAlarmBus.clearQueue()

        db = AppDatabase.getInstance(context)
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        notificationManager.cancelAll()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.notificationChannels.map { it.id }.forEach { id ->
                notificationManager.deleteNotificationChannel(id)
            }
        }
        shadowOf(notificationManager).setNotificationsEnabled(true)

        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
            prefsRepo = UserPreferencesRepository(context, "")
            prefsRepo.updateAlertSettings(
                reminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                reminderLeadMinutes = 0,
                quietHoursEnabled = false,
                quietHoursStart = 23,
                quietHoursEnd = 7,
                customReminderMessage = ""
            )
            repo = ZehnYarRepository(db, prefsRepo, ownerId = "", appContext = context)
            scheduler = ReminderScheduler(context)
        }
    }

    @After
    fun tearDown() {
        ReminderScheduler.exactAlarmSecurityExceptionHookForTest = null
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = null
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ReminderConstants.clearChannelRegistryForTest(context)
        ReminderAlarmBus.clearQueue()
        notificationManager.cancelAll()
    }

    private suspend fun waitUntil(condition: suspend () -> Boolean) {
        withTimeout(10_000L) {
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (condition()) return@withTimeout
                delay(50)
            }
        }
    }

    private suspend fun awaitJobOnMainLooper(job: Job) {
        withTimeout(10_000L) {
            while (job.isActive) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(20)
            }
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun scrollLazyNodeIntoView(
        listTag: String,
        nodeTag: String,
        anchorMatcher: androidx.compose.ui.test.SemanticsMatcher = hasTestTag(nodeTag)
    ) {
        composeRule.onNodeWithTag(listTag).performScrollToNode(anchorMatcher)
        composeRule.waitForIdle()
        var lastInfo = "init"
        repeat(15) { step ->
            val isDisplayed = runCatching {
                composeRule.onNodeWithTag(nodeTag, useUnmergedTree = true).assertIsDisplayed()
                true
            }.getOrDefault(false)
            if (isDisplayed) return

            val node = runCatching {
                composeRule.onNodeWithTag(nodeTag, useUnmergedTree = true).fetchSemanticsNode()
            }.getOrNull() ?: throw AssertionError("$nodeTag disappeared at step=$step inside $listTag (prev=$lastInfo)")
            val listBounds = composeRule.onNodeWithTag(listTag).fetchSemanticsNode().boundsInRoot
            val maxStep = (listBounds.height * 0.35f).coerceAtLeast(80f)
            val isZeroBounds = node.boundsInRoot.height <= 0f || node.boundsInRoot.width <= 0f
            val rawDelta = if (isZeroBounds) maxStep else node.boundsInRoot.center.y - listBounds.center.y
            val stepDelta = rawDelta.coerceIn(-maxStep, maxStep)
            lastInfo = "step=$step zero=$isZeroBounds node=${node.boundsInRoot} list=$listBounds rawDelta=$rawDelta stepDelta=$stepDelta"
            if (!isZeroBounds && kotlin.math.abs(rawDelta) < 2f) {
                throw AssertionError("$nodeTag centered yet not displayed! $lastInfo win=${node.boundsInWindow}")
            }
            composeRule.onNodeWithTag(listTag).performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                scrollBy(0f, stepDelta)
            }
            composeRule.waitForIdle()
        }
        throw AssertionError("Could not scroll $nodeTag into view inside $listTag ($lastInfo)")
    }

    @Test
    fun `60s real test alarm and receiver FSI test both execute FSI through ReminderReceiver and persist telemetry`() {
        runBlocking {
            val service = UnifiedReminderService(context, repo, prefsRepo, scheduler)
            val (testRem, schedOutcome) = service.scheduleRealTestReminder60s()
            assertTrue(schedOutcome.scheduled)
            assertTrue(testRem.isTestReminder)

            @Suppress("DEPRECATION")
            val scheduledAlarm = shadowOf(alarmManager).nextScheduledAlarm
            assertNotNull("Expected 60s test alarm in AlarmManager", scheduledAlarm)
            @Suppress("DEPRECATION")
            val triggerIntent = shadowOf(scheduledAlarm!!.operation).savedIntent
            assertTrue(
                "60s real test PendingIntent must pass EXTRA_ALLOW_FSI_FOR_TEST=true",
                triggerIntent.getBooleanExtra(ReminderConstants.EXTRA_ALLOW_FSI_FOR_TEST, false)
            )

            val dispatch60s = ReminderReceiver().executeTriggerThroughReceiver(context, triggerIntent)
            assertNotNull(dispatch60s)
            assertTrue(dispatch60s!!.delivered)
            assertTrue("60s real test through receiver must use FSI", dispatch60s.usedFullScreenIntent)

            val posted60s = shadowOf(notificationManager).getNotification(testRem.id.toInt())
            assertNotNull(posted60s)
            assertNotNull(posted60s!!.fullScreenIntent)
            assertEquals(
                ReminderAlarmActivity::class.java.name,
                shadowOf(posted60s.fullScreenIntent).savedIntent.component?.className
            )

            val healthAfter60s = service.inspectHealthReport()
            assertTrue(healthAfter60s.fsiUsed)
            assertEquals("", healthAfter60s.fsiDeniedReason)

            // Verify direct "تست آلارم تمام‌صفحه" receiver execution with FSI denied records reason
            ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = false
            val deniedResult = service.triggerFullScreenTestAlarmThroughReceiver()
            val deniedOutcome = deniedResult.dispatchOutcome
            assertNotNull(deniedOutcome)
            assertFalse(deniedOutcome!!.usedFullScreenIntent)
            assertTrue(deniedOutcome.fsiDeniedReason.isNotBlank())

            val healthDenied = service.inspectHealthReport()
            assertFalse(healthDenied.fsiUsed)
            assertTrue(healthDenied.fsiDeniedReason.isNotBlank())
        }
    }

    @Test
    fun `SettingsScreen displays FSI active and denied telemetry states and triggers fullscreen receiver test`() {
        var receiverTestClicks = 0
        val reportState = mutableStateOf(
            ReminderHealthReport(
                lastNotificationRequestedAtUtc = 1_700_000_000_000L,
                fsiUsed = true,
                fsiDeniedReason = ""
            )
        )

        composeRule.setContent {
            ZehnYarTheme {
                SettingsScreen(
                    prefs = UserPreferences(),
                    isSignedIn = false,
                    userEmail = null,
                    offlineModelState = OfflineModelDownloadState.NotDownloaded,
                    onBack = {},
                    onSignOut = {},
                    onSetOfflineDictationImmediate = {},
                    onSelectActiveProviderImmediate = {},
                    onDownloadOfflineVoice = {},
                    onDeleteOfflineVoice = {},
                    onFetchModels = { _, _, _ -> Result.success(emptyList()) },
                    onSavePersonalizationSettings = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onSaveAlertSettings = { _, _, _, _, _, _ -> },
                    onSaveAiSettings = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onSaveScheduleSettings = { _, _, _, _, _, _, _, _ -> },
                    onClearAllLogs = {},
                    reminderHealthReport = reportState.value,
                    onTriggerFullScreenTestAlarm = { receiverTestClicks++ }
                )
            }
        }

        scrollLazyNodeIntoView("settings_lazy_column", "health_last_alarm_fsi_status")
        composeRule.onNodeWithTag("health_last_alarm_fsi_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("آخرین آلارم: تمام‌صفحه فعال")

        scrollLazyNodeIntoView("settings_lazy_column", "test_fullscreen_alarm_receiver_button")
        composeRule.onNodeWithTag("test_fullscreen_alarm_receiver_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, receiverTestClicks)

        composeRule.runOnIdle {
            reportState.value = ReminderHealthReport(
                lastNotificationRequestedAtUtc = 1_700_000_100_000L,
                fsiUsed = false,
                fsiDeniedReason = "مجوز تمام‌صفحه روی صفحه قفل در تنظیمات گوشی غیرفعال است."
            )
        }
        scrollLazyNodeIntoView("settings_lazy_column", "health_last_alarm_fsi_status")
        composeRule.onNodeWithTag("health_last_alarm_fsi_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("آخرین آلارم: تمام‌صفحه رد شد", substring = true)
    }

    @Test
    fun `missing exact alarm or FSI gates save with blocking prompt never falsely claims exact and auto-reschedules on resume`() {
        runBlocking {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = false

            val vm = MainViewModel(context, userId = "", enableCloudSync = false)
            val collectJob = launch(Dispatchers.Unconfined) { vm.uiState.collect {} }
            try {
                shadowOf(Looper.getMainLooper()).idle()
                delay(150)
                val futureUtc = System.currentTimeMillis() + 300_000L

                vm.requestSaveReminder(
                    existing = null,
                    draft = ReminderDraft(
                        title = "جلسه مهم فردا",
                        message = "آماده شو",
                        triggerAtUtc = futureUtc,
                        priority = TaskPriority.URGENT,
                        alertMode = ReminderAlertMode.PERSISTENT_URGENT,
                        isActive = true
                    ),
                    linkedTaskId = null
                )

                waitUntil { vm.uiState.value.pendingReminderPermissionPrompt != null }
                val prompt = vm.uiState.value.pendingReminderPermissionPrompt
                assertNotNull("Expected blocking permission prompt when exact/FSI denied", prompt)
                assertTrue(prompt!!.missingExactAlarm)
                assertTrue(prompt.missingFullScreenIntent)
                // Must NOT have saved prematurely or shown "زنگ دقیق تنظیم شد"
                assertTrue(repo.getAllRemindersOnce().isEmpty())
                assertFalse(vm.uiState.value.statusBannerFa.orEmpty().contains("زنگ دقیق تنظیم شد"))

                // User chooses "ادامه با هشدار"
                awaitJobOnMainLooper(vm.onContinueWithPermissionWarning())
                waitUntil { repo.getAllRemindersOnce().firstOrNull()?.schedulingState == "SCHEDULED_INEXACT" }

                val savedInexact = repo.getAllRemindersOnce().first()
                assertEquals("SCHEDULED_INEXACT", savedInexact.schedulingState)
                assertFalse(vm.uiState.value.statusBannerFa.orEmpty().contains("زنگ دقیق تنظیم شد"))

                // User opens settings, grants exact + FSI, and returns to app (ON_RESUME) -> auto-reschedule upgrades reminder to SCHEDULED_EXACT
                val prevCaps = vm.uiState.value.reminderCapabilities
                ShadowAlarmManager.setCanScheduleExactAlarms(true)
                ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
                awaitJobOnMainLooper(vm.onAppResumedForReminderPermissions(prevCaps))

                val upgraded = repo.getReminderById(savedInexact.id)!!
                assertEquals("SCHEDULED_EXACT", upgraded.schedulingState)
            } finally {
                collectJob.cancel()
            }
        }
    }

    @Test
    fun `MainActivity permission dialog renders open settings and continue with warning options`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        shadowOf(Looper.getMainLooper()).idle()

        composeRule.setContent {
            ZehnYarTheme {
                ZehnYarAppShell(viewModel = vm)
            }
        }

        vm.requestSaveReminder(
            existing = null,
            draft = ReminderDraft(
                title = "یادآور نیازمند مجوز",
                triggerAtUtc = System.currentTimeMillis() + 180_000L,
                isActive = true
            ),
            linkedTaskId = null
        )

        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.uiState.value.pendingReminderPermissionPrompt != null
        }
        composeRule.onNodeWithTag("reminder_permission_blocking_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("permission_dialog_open_settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("permission_dialog_continue_warning_button").assertIsDisplayed()
        composeRule.onNodeWithText("باز کردن تنظیمات").assertIsDisplayed()
        composeRule.onNodeWithText("ادامه با هشدار").performClick()

        runBlocking {
            waitUntil {
                repo.getAllRemindersOnce().firstOrNull()?.schedulingState == "SCHEDULED_INEXACT"
            }
            val saved = repo.getAllRemindersOnce().first()
            assertEquals("SCHEDULED_INEXACT", saved.schedulingState)
        }
    }

    @Test
    fun `SecurityException on setAlarmClock records telemetry warns immediately and renders UI warning badges`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        ReminderNotificationPresenter.fullScreenIntentPermissionOverrideForTest = true
        ReminderScheduler.exactAlarmSecurityExceptionHookForTest = {
            throw SecurityException("Simulated OEM exact alarm denial")
        }

        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        val futureUtc = System.currentTimeMillis() + 240_000L

        val saved: ReminderEntity = runBlocking {
            val collectJob = launch(Dispatchers.Unconfined) { vm.uiState.collect {} }
            try {
                withTimeout(10_000L) {
                    shadowOf(Looper.getMainLooper()).idle()
                    delay(150)
                    awaitJobOnMainLooper(
                        vm.saveReminder(
                            existing = null,
                            draft = ReminderDraft(
                                title = "تست خطای امنیتی",
                                triggerAtUtc = futureUtc,
                                alertMode = ReminderAlertMode.PERSISTENT_URGENT,
                                isActive = true
                            ),
                            linkedTaskId = null
                        )
                    )

                    waitUntil { repo.getAllRemindersOnce().firstOrNull()?.schedulingState == "SCHEDULED_INEXACT" }
                    val rem = repo.getAllRemindersOnce().first()
                    assertEquals("SCHEDULED_INEXACT", rem.schedulingState)
                    assertTrue(rem.lastScheduleError.contains("SecurityException"))

                    val prefs = prefsRepo.getSnapshot()
                    assertFalse(prefs.lastReminderScheduleExact)
                    assertTrue(prefs.lastReminderScheduleError.contains("SecurityException"))
                    waitUntil { vm.uiState.value.statusBannerFa.orEmpty().contains("SecurityException") }
                    assertTrue(
                        "Expected immediate warning banner on SecurityException, got: ${vm.uiState.value.statusBannerFa}",
                        vm.uiState.value.statusBannerFa.orEmpty().contains("SecurityException")
                    )
                    rem
                }
            } finally {
                collectJob.cancel()
            }
        }

        // Verify visible warning badges in ReminderGlassCard and TodayScreen
        val inexactRem: ReminderEntity = saved.copy(id = 77L)
        composeRule.setContent {
            ZehnYarTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    ReminderGlassCard(
                        reminder = inexactRem,
                        linkedTaskTitle = null,
                        prefs = UserPreferences(),
                        onEdit = {},
                        onToggleActive = {},
                        onSnooze = {},
                        onDelete = {}
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        TodayScreen(
                            uiState = MainUiState(
                                reminders = listOf(inexactRem),
                                reminderCapabilities = ReminderCapabilities(true, true, true, true, true)
                            ),
                            onOpenAssistant = {},
                            onOpenInsights = {},
                            onOpenSettings = {},
                            onOpenQuickAddTask = {},
                            onSelectEnergy = {},
                            onRegeneratePlan = {},
                            onTogglePlanSlot = {},
                            onShiftPlanSlot = { _, _ -> },
                            onMoveSlotToTomorrow = {},
                            onToggleTaskDone = {},
                            onPostponeOverdue = {},
                            onLogFocusMinutes = { _, _ -> }
                        )
                    }
                }
            }
        }

        val badgeNode = composeRule.onNodeWithTag("reminder_inexact_badge_77", useUnmergedTree = true)
        val badgeOk = runCatching {
            badgeNode.assertIsDisplayed()
            true
        }.getOrDefault(false)
        if (!badgeOk) {
            val info = runCatching {
                val n = badgeNode.fetchSemanticsNode()
                "bounds=${n.boundsInRoot} clipped=${n.boundsInWindow} cfg=${n.config}"
            }.getOrElse { it.message ?: "missing" }
            throw AssertionError("reminder_inexact_badge_77 not displayed: $info")
        }
        scrollLazyNodeIntoView("today_lazy_column", "today_inexact_warning_text")
        composeRule.onNodeWithTag("today_inexact_warning_text", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("today_lazy_column")
            .performScrollToNode(androidx.compose.ui.test.hasText("یادآورهای پیش‌رو", substring = true))
        composeRule.waitForIdle()
        scrollLazyNodeIntoView(
            listTag = "today_lazy_column",
            nodeTag = "today_reminder_inexact_badge_77",
            anchorMatcher = androidx.compose.ui.test.hasText("یادآورهای پیش‌رو", substring = true)
        )
        composeRule.onNodeWithTag("today_reminder_inexact_badge_77", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `versioned channel migrates on importance or sound mismatch and preserves IMPORTANCE_NONE user mute`() {
        val originalId = ReminderConstants.channelIdFor(ReminderAlertMode.SOUND_AND_VIBRATE)
        // Simulate corrupted channel created earlier with LOW importance & null sound
        val corrupted = NotificationChannel(
            originalId,
            "یادآور قدیمی",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(corrupted)

        val migratedId = scheduler.ensureNotificationChannel(ReminderAlertMode.SOUND_AND_VIBRATE)
        assertNotEquals("Mismatched channel must migrate to a new versioned channel ID", originalId, migratedId)
        assertEquals(migratedId, ReminderConstants.resolvedChannelIdFor(context, ReminderAlertMode.SOUND_AND_VIBRATE))
        val migratedChannel = notificationManager.getNotificationChannel(migratedId)
        assertNotNull(migratedChannel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, migratedChannel!!.importance)
        assertNotNull(migratedChannel.sound)

        // Now simulate sound-only mismatch on PERSISTENT_URGENT (high importance but sound null)
        val urgentOriginal = ReminderConstants.channelIdFor(ReminderAlertMode.PERSISTENT_URGENT)
        val silentUrgent = NotificationChannel(
            urgentOriginal,
            "آلارم فوری بی‌صدا",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(null, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
        notificationManager.createNotificationChannel(silentUrgent)
        val migratedUrgentId = scheduler.ensureNotificationChannel(ReminderAlertMode.PERSISTENT_URGENT)
        assertNotEquals(urgentOriginal, migratedUrgentId)
        assertNotNull(notificationManager.getNotificationChannel(migratedUrgentId)?.sound)

        // Now simulate user manually muting VIBRATE_ONLY channel (IMPORTANCE_NONE): must NOT migrate away
        val vibrateId = ReminderConstants.channelIdFor(ReminderAlertMode.VIBRATE_ONLY)
        val userMuted = NotificationChannel(
            vibrateId,
            "فقط لرزش",
            NotificationManager.IMPORTANCE_NONE
        )
        notificationManager.createNotificationChannel(userMuted)
        val resolvedMutedId = scheduler.ensureNotificationChannel(ReminderAlertMode.VIBRATE_ONLY)
        assertEquals("User-muted IMPORTANCE_NONE channel must be preserved", vibrateId, resolvedMutedId)

        val statuses: List<NotificationChannelHealth> = scheduler.inspectChannelStatuses()
        val vibrateHealth = statuses.first { it.channelId == vibrateId }
        assertTrue(vibrateHealth.userMuted)
        assertTrue(vibrateHealth.isBlocked)
        val soundHealth = statuses.first { it.channelId == migratedId }
        assertEquals(originalId, soundHealth.migratedFromChannelId)
    }
}
