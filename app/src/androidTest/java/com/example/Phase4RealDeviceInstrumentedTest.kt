package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.core.ai.AiErrorCategory
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ReminderEntity
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderScheduler
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.PendingVoiceRecoveryUiState
import com.example.ui.screens.AssistantScreen
import com.example.ui.theme.ZehnYarTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation UI verification suite for foreground multi-alarm overlay and
 * editable voice recovery card on real Android devices/emulators.
 */
@RunWith(AndroidJUnit4::class)
class Phase4RealDeviceInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val owner = "p4_instrumented_user"

    @After
    fun cleanup() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = AppDatabase.getInstance(ctx)
        val scheduler = ReminderScheduler(ctx)
        ReminderAlarmBus.clearQueue()
        runBlocking {
            db.reminderDao().getAllRemindersOnce(owner).forEach {
                scheduler.cancelReminder(it.id)
                db.reminderDao().deleteReminderByIdForOwner(it.id, owner)
            }
        }
    }

    @Test
    fun foregroundAlarmOverlayRendersAboveSubscreensAndCyclesQueuedAlarms() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val vm = MainViewModel(ctx, owner, enableCloudSync = false)
        val now = System.currentTimeMillis()
        var rem1Id = 0L
        var rem2Id = 0L
        runBlocking {
            rem1Id = vm.repo.createReminder(
                ReminderEntity(
                    ownerId = owner,
                    title = "یادآوری: آلارم اول",
                    triggerAtUtc = now + 60_000L,
                    isActive = true
                )
            )
            rem2Id = vm.repo.createReminder(
                ReminderEntity(
                    ownerId = owner,
                    title = "یادآوری: آلارم دوم",
                    triggerAtUtc = now + 120_000L,
                    isActive = true
                )
            )
        }

        composeRule.setContent {
            ZehnYarTheme {
                ZehnYarAppShell(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Open Settings subscreen, then emit two queued alarms globally
        composeRule.onNodeWithTag("today_settings_button").performClick()
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            ReminderAlarmBus.emitTriggered(rem1Id)
            ReminderAlarmBus.emitTriggered(rem2Id)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("foreground_alarm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("fg_alarm_dismiss_button").performClick()
        composeRule.waitForIdle()

        // Second queued alarm immediately appears above Settings subscreen
        composeRule.onNodeWithTag("foreground_alarm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("fg_alarm_dismiss_button").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun assistantVoiceRecoveryCardAllowsTranscriptEditAndRetry() {
        var retriedText = ""
        val recoveryState = MainUiState(
            pendingVoiceRecovery = PendingVoiceRecoveryUiState(
                transcriptDraft = "فردا ساعت ۹ جلسه",
                errorMessageFa = "خطا در اتصال موقت شبکه",
                errorCategory = AiErrorCategory.NETWORK_FAILURE,
                sessionId = 77L
            )
        )

        composeRule.setContent {
            ZehnYarTheme {
                AssistantScreen(
                    uiState = recoveryState,
                    onSendMessage = {},
                    onSendVoiceAudio = { _, _ -> },
                    onSetOfflineDictation = {},
                    onDownloadOfflineModel = {},
                    onDeleteOfflineModel = {},
                    onStartVoice = {},
                    onStopVoice = {},
                    onCancelVoice = {},
                    onConsumeVoiceResult = {},
                    onSpeakText = { _, _ -> },
                    onDismissTtsError = {},
                    onConfirmPending = {},
                    onCancelPending = {},
                    onClearChat = {},
                    onOpenSettings = {},
                    onRetryPendingVoiceText = { retriedText = it }
                )
            }
        }

        composeRule.onNodeWithTag("pending_voice_recovery_card").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_recovery_text_input").assertTextContains("فردا ساعت ۹ جلسه")
        composeRule.onNodeWithTag("voice_recovery_text_input").performTextReplacement("فردا ساعت ۱۰ جلسه")
        composeRule.onNodeWithTag("voice_recovery_retry_text_button").performClick()
        composeRule.waitForIdle()

        assertEquals("فردا ساعت ۱۰ جلسه", retriedText)
    }
}
