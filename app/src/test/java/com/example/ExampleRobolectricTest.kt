package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiJsonParser
import com.example.ui.MainViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.theme.ZehnYarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
    fun `navigation across primary tabs and voice controls render cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel(context, userId = "test-user", enableCloudSync = false)
        composeRule.setContent {
            ZehnYarTheme(isRtl = true) {
                ZehnYarAppShell(viewModel = vm, userEmail = "test@example.com")
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today_talk_assistant_card").assertIsDisplayed()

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
}
