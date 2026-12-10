package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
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
    fun `settings offers optional google sign in when signed out`() {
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
