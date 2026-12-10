package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches localized Persian brand`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("ذهن‌یار", appName)
    }

    @Test
    fun `navigation across primary tabs renders cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today_talk_assistant_card").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_assistant").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_text_input").assertIsDisplayed()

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
              "assistantReplyFa": "ثبت شد",
              "followUpQuestionFa": null,
              "toolCalls": [
                {"toolName": "create_task", "title": "مطالعه مقاله", "dayOffset": 1, "hour24": 10}
              ]
            }
        """.trimIndent()
        val parsed = com.example.core.ai.AiJsonParser.parseStructuredReply(raw)
        assertEquals("ثبت شد", parsed.assistantReplyFa)
        org.junit.Assert.assertNull(parsed.followUpQuestionFa)
        assertEquals(1, parsed.toolCalls.size)
        org.junit.Assert.assertFalse(parsed.toolCalls.first().title.isNullOrBlank())
    }
}
