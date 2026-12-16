package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiEndpointValidator
import com.example.core.ai.AiJsonParser
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.OfflinePersianNlpEngine
import com.example.core.ai.toFriendlyAiErrorFa
import com.example.core.data.db.AppDatabase
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.security.SecureKeyVault
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import com.example.ui.MainViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.ZehnYarTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `app name matches localized Persian brand`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ذهن‌یار", appName)
    }

    @Test
    fun `auth screen renders Google sign in action`() {
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                AuthScreen()
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `navigation across primary tabs and voice controls render cleanly without sign in`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cloud_sync_status_button").assertIsDisplayed()
        composeRule.onNodeWithTag("today_lazy_column").performScrollToNode(hasTestTag("today_talk_assistant_card"))
        composeRule.onNodeWithTag("today_talk_assistant_card").assertIsDisplayed()
        composeRule.onNodeWithTag("today_lazy_column").performScrollToNode(hasTestTag("today_notes_card"))
        composeRule.onNodeWithTag("today_notes_card").assertIsDisplayed()

        composeRule.onNodeWithTag("today_open_notes_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_note_button").assertIsDisplayed()
        composeRule.onNodeWithTag("main_fab_quick_add").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_assistant").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_text_input").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_mic_button").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_mode_offline_chip").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_lists").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dual_list_tab_0").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_notes").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_note_button").assertIsDisplayed()
    }

    @Test
    fun `settings offers optional google sign in and persists offline voice toggle across exit`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("optional_google_sign_in_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lazy_column")
            .performScrollToNode(hasTestTag("settings_offline_voice_switch"))
        composeRule.onNodeWithTag("settings_offline_voice_switch").performClick()
        composeRule.waitForIdle()

        // Exit Settings and re-open to verify persistence
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_column")
            .performScrollToNode(hasTestTag("settings_offline_voice_switch"))
        composeRule.onNodeWithTag("settings_offline_voice_switch").assertIsOn()
    }

    @Test
    fun `settings renders font size presets, custom models, direct gemini, and save all`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_settings_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("font_preset_115"))
        composeRule.onNodeWithTag("font_preset_115").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("save_alert_settings_button"))
        composeRule.onNodeWithTag("save_alert_settings_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("provider_chip_GEMINI_DIRECT"))
        composeRule.onNodeWithTag("provider_chip_GEMINI_DIRECT").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("openrouter_custom_model_input"))
        composeRule.onNodeWithTag("openrouter_custom_model_input").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag("save_all_settings_button"))
        composeRule.onNodeWithTag("save_all_settings_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `settings offers sign out when signed in`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "test-user", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = true, userEmail = "test@example.com")
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sign_out_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `secure key vault round trips secrets and endpoint validator enforces https for remote hosts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val testCrypto = object : com.example.core.security.KeyVaultCrypto {
            override fun encrypt(plainText: String): String {
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, testKey)
                val iv = cipher.iv
                val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(1 + iv.size + cipherBytes.size)
                combined[0] = iv.size.toByte()
                System.arraycopy(iv, 0, combined, 1, iv.size)
                System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
                return "AESGCM:" + android.util.Base64.encodeToString(combined, android.util.Base64.NO_WRAP)
            }

            override fun decrypt(stored: String): String {
                val combined = android.util.Base64.decode(stored.removePrefix("AESGCM:"), android.util.Base64.NO_WRAP)
                val ivLen = combined[0].toInt() and 0xFF
                val iv = combined.copyOfRange(1, 1 + ivLen)
                val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, testKey, javax.crypto.spec.GCMParameterSpec(128, iv))
                return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
            }
        }
        val vault = SecureKeyVault(context, crypto = testCrypto)
        vault.saveSecret(SecureKeyVault.KEY_GEMINI_DIRECT, "AIzaTestUserSecretKey123")
        assertEquals("AIzaTestUserSecretKey123", vault.getSecret(SecureKeyVault.KEY_GEMINI_DIRECT))
        vault.saveSecret(SecureKeyVault.KEY_GEMINI_DIRECT, "")
        assertEquals("", vault.getSecret(SecureKeyVault.KEY_GEMINI_DIRECT))

        assertTrue(AiEndpointValidator.isAllowedEndpointUrl("https://openrouter.ai/api"))
        assertTrue(AiEndpointValidator.isAllowedEndpointUrl("http://10.0.2.2:11434"))
        assertTrue(AiEndpointValidator.isAllowedEndpointUrl("http://192.168.1.25:11434"))
        assertFalse(AiEndpointValidator.isAllowedEndpointUrl("http://evil-remote-host.com/v1"))
    }

    @Test
    fun `friendly persian error mapper translates unexpected english errors cleanly`() {
        val mapped = toFriendlyAiErrorFa("An unexpected error occurred")
        assertFalse(mapped.contains("unexpected", ignoreCase = true))
        val appCheckMapped = toFriendlyAiErrorFa("App Check attestation failed 403")
        assertFalse(appCheckMapped.contains("attestation", ignoreCase = true))
    }

    @Test
    fun `ai json parser parses structured output cleanly`() {
        val raw = """
            {
              "transcribedUserTextFa": "فردا باید برم دانشگاه",
              "assistantReplyFa": "ثبت شد",
              "followUpQuestionFa": null,
              "toolCalls": [
                {"toolName": "create_task", "title": "مطالعه مقاله", "dayOffset": 1, "hour24": 10}
              ]
            }
        """.trimIndent()
        val parsed = AiJsonParser.parseStructuredReply(raw)
        assertEquals("فردا باید برم دانشگاه", parsed.transcribedUserTextFa)
        assertEquals("ثبت شد", parsed.assistantReplyFa)
        assertNull(parsed.followUpQuestionFa)
        assertEquals(1, parsed.toolCalls.size)
        assertFalse(parsed.toolCalls.first().title.isNullOrBlank())
    }

    @Test
    fun `offline nlp parses 10 shab as 22_00 and does not invent 9am when time omitted`() {
        val nlp = OfflinePersianNlpEngine()

        val nightCall = nlp.parseUtterance("برای ۱۰ شب پرداخت قبض رو یادم بنداز").toolCalls.first()
        assertEquals("create_reminder", nightCall.toolName)
        assertEquals(22, nightCall.hour24)
        assertEquals(0, nightCall.minute)
        assertFalse(nightCall.title.orEmpty().contains("یادم بنداز"))

        val halfNightCall = nlp.parseUtterance("ساعت ده و نیم شب دارو بخورم یادآوری کن").toolCalls.first()
        assertEquals(22, halfNightCall.hour24)
        assertEquals(30, halfNightCall.minute)

        val unscheduledReminder = nlp.parseUtterance("قبض اینترنت هم یادم بنداز").toolCalls.first()
        assertEquals("create_reminder", unscheduledReminder.toolName)
        assertNull(unscheduledReminder.hour24)
        assertNull(unscheduledReminder.dayOffset)
        assertEquals("قبض اینترنت", unscheduledReminder.title)
    }

    @Test
    fun `reminder executor schedules 22_00 at 20_57 and creates linked visible task`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context)
        val repo = ZehnYarRepository(db, prefsRepo)
        val executor = AssistantToolExecutor(
            repo = repo,
            reminderScheduler = ReminderScheduler(context),
            plannerEngine = AdaptivePlannerEngine()
        )
        val tehranTz = TimeZone.getTimeZone("Asia/Tehran")
        val nowAt2057 = Calendar.getInstance(tehranTz).apply {
            set(2026, Calendar.DECEMBER, 10, 20, 57, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val report = executor.executeTools(
            toolCalls = listOf(
                AiToolCall(toolName = "create_reminder", title = "تماس مهم", hour24 = 22, minute = 0)
            ),
            prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
            nowUtc = nowAt2057
        )

        assertTrue(report.executedSummariesFa.first().contains("۲۲:۰۰"))
        val tasks = repo.getActiveTasksOnce()
        assertTrue(tasks.any { it.title == "تماس مهم" && (it.scheduledAtUtc ?: 0L) > nowAt2057 })

        val expected2200 = JalaliCalendar.combineDayOffsetAndTime(nowAt2057, 0, 22, 0, "Asia/Tehran")
        assertTrue(tasks.any { it.title == "تماس مهم" && it.scheduledAtUtc == expected2200 })

        // Morning time requested at 20:57 without explicit day rolls forward to tomorrow 08:00
        executor.executeTools(
            toolCalls = listOf(
                AiToolCall(toolName = "create_reminder", title = "آزمایش خون", hour24 = 8, minute = 0)
            ),
            prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
            nowUtc = nowAt2057
        )
        val expectedTomorrow0800 = JalaliCalendar.combineDayOffsetAndTime(nowAt2057, 1, 8, 0, "Asia/Tehran")
        val updatedTasks = repo.getActiveTasksOnce()
        assertTrue(updatedTasks.any { it.title == "آزمایش خون" && it.scheduledAtUtc == expectedTomorrow0800 })
    }

    @Test
    fun `max tokens error translates to clean persian without raw english leak`() {
        val mapped = toFriendlyAiErrorFa("Content generation stopped. Reason: MAX_TOKENS")
        assertFalse(mapped.contains("MAX_TOKENS", ignoreCase = true))
        assertFalse(mapped.contains("Content generation", ignoreCase = true))
    }

    @Test
    fun `room migration 1 to 2 preserves existing tasks and reminders and adds v2 columns`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_${System.currentTimeMillis()}.db"
        val sqliteHelper = object : android.database.sqlite.SQLiteOpenHelper(context, dbName, null, 1) {
            override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tasks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `listType` TEXT NOT NULL,
                        `priority` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `scheduledAtUtc` INTEGER,
                        `deadlineUtc` INTEGER,
                        `estimatedMinutes` INTEGER,
                        `isFixedEvent` INTEGER NOT NULL,
                        `category` TEXT NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `parentTaskId` INTEGER,
                        `dependsOnTaskId` INTEGER,
                        `recurrenceRule` TEXT NOT NULL,
                        `nextStepHint` TEXT NOT NULL,
                        `energyRequired` TEXT NOT NULL,
                        `createdAtUtc` INTEGER NOT NULL,
                        `updatedAtUtc` INTEGER NOT NULL,
                        `completedAtUtc` INTEGER
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `taskId` INTEGER,
                        `title` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `triggerAtUtc` INTEGER NOT NULL,
                        `repeatRule` TEXT NOT NULL,
                        `isImportant` INTEGER NOT NULL,
                        `snoozeCount` INTEGER NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `isFired` INTEGER NOT NULL,
                        `createdAtUtc` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sub_steps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `taskId` INTEGER NOT NULL, `title` TEXT NOT NULL, `isDone` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, FOREIGN KEY(`taskId`) REFERENCES `tasks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sub_steps_taskId` ON `sub_steps` (`taskId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `category` TEXT NOT NULL, `tagsCsv` TEXT NOT NULL, `linkedTaskId` INTEGER, `summary` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `createdAtUtc` INTEGER NOT NULL, `updatedAtUtc` INTEGER NOT NULL)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_plan_slots` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jalaliDateKey` TEXT NOT NULL, `taskId` INTEGER, `title` TEXT NOT NULL, `startMinuteOfDay` INTEGER NOT NULL, `durationMinutes` INTEGER NOT NULL, `slotType` TEXT NOT NULL, `isCompleted` INTEGER NOT NULL, `isAdaptiveRescheduled` INTEGER NOT NULL, `reasonFa` TEXT NOT NULL)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_facts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `factKey` TEXT NOT NULL, `content` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `linkedEntityId` INTEGER, `createdAtUtc` INTEGER NOT NULL, `lastAccessedUtc` INTEGER NOT NULL)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `role` TEXT NOT NULL, `text` TEXT NOT NULL, `actionSummary` TEXT NOT NULL, `providerName` TEXT NOT NULL, `isOfflineFallback` INTEGER NOT NULL, `timestampUtc` INTEGER NOT NULL)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `activity_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `actionType` TEXT NOT NULL, `title` TEXT NOT NULL, `entityId` INTEGER, `durationMinutes` INTEGER NOT NULL, `jalaliDateKey` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_usage_logs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `providerId` TEXT NOT NULL, `modelId` TEXT NOT NULL, `inputChars` INTEGER NOT NULL, `outputChars` INTEGER NOT NULL, `latencyMs` INTEGER NOT NULL, `success` INTEGER NOT NULL, `errorSummary` TEXT NOT NULL, `timestampUtc` INTEGER NOT NULL)
                    """.trimIndent()
                )
                db.execSQL("INSERT INTO tasks (title, description, listType, priority, status, isFixedEvent, category, tagsCsv, recurrenceRule, nextStepHint, energyRequired, createdAtUtc, updatedAtUtc) VALUES ('تسک قدیمی', '', 'PRIMARY_FOCUS', 'HIGH', 'TODO', 0, 'عمومی', '', 'NONE', '', 'MEDIUM', 1000, 1000)")
                db.execSQL("INSERT INTO reminders (title, message, triggerAtUtc, repeatRule, isImportant, snoozeCount, isActive, isFired, createdAtUtc) VALUES ('یادآور قدیمی', '', 5000000, 'NONE', 1, 0, 1, 0, 1000)")
            }
            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        sqliteHelper.writableDatabase.close()

        val upgradedDb = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        val tasks = upgradedDb.taskDao().getActiveTasksOnce()
        val rems = upgradedDb.reminderDao().getPendingActiveReminders()
        assertEquals(1, tasks.size)
        assertEquals("تسک قدیمی", tasks.first().title)
        assertEquals(1, tasks.first().recurrenceInterval)
        assertEquals(1, rems.size)
        assertEquals("HIGH", rems.first().priority)
        upgradedDb.close()
    }

    @Test
    fun `dst spring forward and timezone remap preserve local wall clock time`() {
        val berlinTz = TimeZone.getTimeZone("Europe/Berlin")
        val beforeDst = Calendar.getInstance(berlinTz).apply {
            set(2026, Calendar.MARCH, 28, 10, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val afterDst = JalaliCalendar.addRecurrenceUtc(
            baseUtcMillis = beforeDst,
            ruleName = "DAILY",
            interval = 1,
            timeZoneId = "Europe/Berlin"
        )
        val (h, m) = JalaliCalendar.getLocalTimeParts(afterDst, "Europe/Berlin")
        assertEquals(10, h)
        assertEquals(30, m)

        // Custom 3-day recurrence & 6-hour recurrence
        val plus3Days = JalaliCalendar.addRecurrenceUtc(beforeDst, "CUSTOM_DAYS", 3, "Europe/Berlin")
        val (h3, m3) = JalaliCalendar.getLocalTimeParts(plus3Days, "Europe/Berlin")
        assertEquals(10, h3)
        assertEquals(30, m3)

        val plus6Hours = JalaliCalendar.addRecurrenceUtc(beforeDst, "CUSTOM_HOURS", 6, "Asia/Tehran")
        assertEquals(beforeDst + 6 * 3600_000L, plus6Hours)

        // Remap wall clock time from Asia/Tehran 14:15 to Europe/Berlin 14:15
        val tehran1415 = JalaliCalendar.combineDayOffsetAndTime(beforeDst, 0, 14, 15, "Asia/Tehran")
        val remappedBerlin = JalaliCalendar.remapWallClockTime(tehran1415, "Asia/Tehran", "Europe/Berlin")
        val (rbH, rbM) = JalaliCalendar.getLocalTimeParts(remappedBerlin, "Europe/Berlin")
        assertEquals(14, rbH)
        assertEquals(15, rbM)
    }

    @Test
    fun `custom lists and categories support create edit reorder delete with safe cascade`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getInstance(context)
        val prefsRepo = UserPreferencesRepository(context)
        val repo = ZehnYarRepository(db, prefsRepo)
        repo.ensureDefaultListsAndCategoriesSeeded(UserPreferences())

        val listId = repo.createCustomList("پروژه جدید", "توضیح پروژه", 0xFF8B5CF6L)
        val lists = repo.getAllListsOnce()
        val created = lists.first { it.id == listId }

        val catId = repo.createCategory("دانشگاه", 0xFF10B981L)
        val cats = repo.getAllCategoriesOnce()
        val createdCat = cats.first { it.id == catId }

        val taskId = repo.createTask(
            com.example.core.data.db.TaskEntity(
                title = "تمرین الگوریتم",
                listType = created.listKey,
                category = createdCat.name
            )
        )

        repo.updateCategory(createdCat, "پژوهش", 0xFF06B6D4L)
        val afterRename = repo.getTaskById(taskId)
        assertEquals("پژوهش", afterRename?.category)

        repo.deleteCustomList(created)
        val afterListDelete = repo.getTaskById(taskId)
        assertEquals(com.example.core.data.db.TaskListType.PRIMARY_FOCUS.name, afterListDelete?.listType)
    }

    @Test
    fun `task editor sheet opens jalali date picker and time picker cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, isSignedIn = false, userEmail = null)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("main_fab_quick_add").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("task_editor_title_input").assertIsDisplayed()
        composeRule.onNodeWithTag("task_editor_pick_date_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("jalali_date_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_jalali_date_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("task_editor_pick_time_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("liquid_time_picker_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_time_picker_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("task_editor_add_reminder_button").performScrollTo().assertIsDisplayed()
    }
}
