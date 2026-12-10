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
        composeRule.onNodeWithTag("today_talk_assistant_card").assertIsDisplayed()
        composeRule.onNodeWithTag("cloud_sync_status_button").assertIsDisplayed()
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
        val vault = SecureKeyVault(context)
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
}
