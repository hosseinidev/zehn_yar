package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.ui.MainUiState
import com.example.ui.screens.AssistantScreen
import com.example.ui.theme.ZehnYarTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase41AssistantVoiceGuardUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `AssistantScreen UI disables smart voice chip and explains offline dictation when OFFLINE_NLP is active`() {
        val offlineState = MainUiState(
            prefs = UserPreferences(
                activeProvider = AiProviderId.OFFLINE_NLP,
                preferOfflineDictation = false
            )
        )
        composeRule.setContent {
            ZehnYarTheme {
                AssistantScreen(
                    uiState = offlineState,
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
                    onOpenSettings = {}
                )
            }
        }
        composeRule.onNodeWithTag("voice_mode_smart_chip").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithTag("voice_mode_offline_chip").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("offline_voice_guard_note").assertIsDisplayed()
    }
}
