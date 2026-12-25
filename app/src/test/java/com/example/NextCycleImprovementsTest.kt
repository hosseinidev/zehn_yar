package com.example

import android.Manifest
import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.ui.MainUiState
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.theme.ZehnYarTheme
import com.example.widgets.TodayTasksWidgetProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NextCycleImprovementsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `today screen exposes independent voice quick capture button with 48dp target`() {
        var openAssistantCount = 0
        var voiceCaptureCount = 0

        val state = MainUiState(
            prefs = UserPreferences(timeZoneId = "Asia/Tehran"),
            tasks = listOf(
                TaskEntity(
                    id = 10L,
                    title = "نوشتن خلاصه جلسه",
                    priority = TaskPriority.HIGH.name,
                    listType = TaskListType.PRIMARY_FOCUS.name
                )
            )
        )

        composeRule.setContent {
            ZehnYarTheme(darkTheme = false, isRtl = true) {
                TodayScreen(
                    uiState = state,
                    onOpenAssistant = { openAssistantCount += 1 },
                    onStartVoiceQuickCapture = { voiceCaptureCount += 1 },
                    onOpenInsights = {},
                    onOpenSettings = {},
                    onOpenQuickAddTask = {},
                    onSelectEnergy = {},
                    onRegeneratePlan = {},
                    onTogglePlanSlot = {},
                    onToggleTaskDone = {},
                    onPostponeOverdue = {},
                    onLogFocusMinutes = { _, _ -> }
                )
            }
        }

        val micButton = composeRule.onNodeWithTag("today_voice_quick_capture_button")
        micButton.performScrollTo()
        micButton.assertWidthIsAtLeast(48.dp)
        micButton.assertHeightIsAtLeast(48.dp)
        micButton.performClick()
        composeRule.waitForIdle()

        assertEquals(1, voiceCaptureCount)
        assertEquals(0, openAssistantCount)
    }

    @Test
    fun `assistant screen auto starts voice input when request id arrives with mic permission`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        var requestId by mutableIntStateOf(0)
        var consumedCount = 0
        var startedVoiceCount = 0

        composeRule.setContent {
            ZehnYarTheme(darkTheme = false, isRtl = true) {
                AssistantScreen(
                    uiState = MainUiState(prefs = UserPreferences(timeZoneId = "Asia/Tehran")),
                    onSendMessage = {},
                    onSendVoiceAudio = { _, _ -> },
                    onSetOfflineDictation = {},
                    onDownloadOfflineModel = {},
                    onDeleteOfflineModel = {},
                    onStartVoice = { startedVoiceCount += 1 },
                    onStopVoice = {},
                    onCancelVoice = {},
                    onConsumeVoiceResult = {},
                    onSpeakText = { _, _ -> },
                    onDismissTtsError = {},
                    onConfirmPending = {},
                    onCancelPending = {},
                    onClearChat = {},
                    onOpenSettings = {},
                    autoStartVoiceRequestId = requestId,
                    onAutoStartVoiceConsumed = {
                        consumedCount += 1
                        requestId = 0
                    }
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(0, startedVoiceCount)

        composeRule.runOnIdle { requestId = 1 }
        composeRule.waitForIdle()

        assertEquals(1, consumedCount)
        assertEquals(1, startedVoiceCount)
        assertEquals(0, requestId)
    }

    @Test
    fun `widget renders empty state and populated owner-isolated today tasks`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val parent = FrameLayout(app)
        val nowUtc = 1766650000000L

        val emptyViews = TodayTasksWidgetProvider.buildRemoteViews(
            context = app,
            ownerId = "user-a",
            tasks = emptyList(),
            timeZoneId = "Asia/Tehran",
            usePersianDigits = true,
            prioritizeUrgentFirst = true,
            nowUtc = nowUtc
        )
        val emptyRoot = emptyViews.apply(app, parent)
        assertEquals(View.VISIBLE, emptyRoot.findViewById<View>(R.id.widget_empty_state).visibility)
        assertEquals(View.GONE, emptyRoot.findViewById<View>(R.id.widget_tasks_container).visibility)

        val tasks = listOf(
            TaskEntity(
                id = 1L,
                ownerId = "user-a",
                title = "تماس با پزشک",
                priority = TaskPriority.URGENT.name,
                estimatedMinutes = 15,
                scheduledAtUtc = nowUtc + 3_600_000L
            ),
            TaskEntity(
                id = 2L,
                ownerId = "user-a",
                title = "ارسال گزارش",
                priority = TaskPriority.HIGH.name,
                estimatedMinutes = 30
            )
        )
        val populatedViews = TodayTasksWidgetProvider.buildRemoteViews(
            context = app,
            ownerId = "user-a",
            tasks = tasks,
            timeZoneId = "Asia/Tehran",
            usePersianDigits = true,
            prioritizeUrgentFirst = true,
            nowUtc = nowUtc
        )
        val popRoot = populatedViews.apply(app, parent)
        assertEquals(View.GONE, popRoot.findViewById<View>(R.id.widget_empty_state).visibility)
        assertEquals(View.VISIBLE, popRoot.findViewById<View>(R.id.widget_tasks_container).visibility)
        assertEquals("تماس با پزشک", popRoot.findViewById<TextView>(R.id.widget_task_title_0).text.toString())
        assertEquals("ارسال گزارش", popRoot.findViewById<TextView>(R.id.widget_task_title_1).text.toString())
        assertEquals(View.GONE, popRoot.findViewById<View>(R.id.widget_row_2).visibility)
        assertTrue(popRoot.findViewById<TextView>(R.id.widget_stats_pill).text.toString().contains("۲"))
    }

    @Test
    fun `widget owner preference persists cleanly across reads`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        TodayTasksWidgetProvider.setActiveOwnerId(app, "uid-123")
        assertEquals("uid-123", TodayTasksWidgetProvider.getActiveOwnerId(app))
        TodayTasksWidgetProvider.setActiveOwnerId(app, "")
        assertEquals("", TodayTasksWidgetProvider.getActiveOwnerId(app))
    }

    @Test
    fun `widget completion marks task done in database and respects ownerId`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = AppDatabase.getInstance(app)
        val insertedId = db.taskDao().insertTask(
            TaskEntity(
                ownerId = "widget-owner",
                syncId = "widget-sync-1",
                title = "خرید نان",
                priority = TaskPriority.MEDIUM.name,
                status = TaskStatus.TODO.name
            )
        )
        val provider = TodayTasksWidgetProvider()
        provider.completeTaskFromWidget(app, insertedId, "widget-owner")

        val updated = db.taskDao().getTaskByIdForOwner(insertedId, "widget-owner")
        assertNotNull(updated)
        assertEquals(TaskStatus.DONE.name, updated!!.status)
    }

    @Test
    fun `widget onReceive ignores completion broadcast when ownerId mismatches active owner`() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = AppDatabase.getInstance(app)
        TodayTasksWidgetProvider.setActiveOwnerId(app, "active-owner")
        val insertedId = db.taskDao().insertTask(
            TaskEntity(
                ownerId = "other-owner",
                syncId = "widget-sync-mismatch",
                title = "کار حساب دیگر",
                priority = TaskPriority.MEDIUM.name,
                status = TaskStatus.TODO.name
            )
        )
        val intent = android.content.Intent(app, TodayTasksWidgetProvider::class.java).apply {
            action = TodayTasksWidgetProvider.ACTION_COMPLETE_TASK
            putExtra(TodayTasksWidgetProvider.EXTRA_TASK_ID, insertedId)
            putExtra(TodayTasksWidgetProvider.EXTRA_OWNER_ID, "other-owner")
        }
        TodayTasksWidgetProvider().onReceive(app, intent)

        val stillTodo = db.taskDao().getTaskByIdForOwner(insertedId, "other-owner")
        assertNotNull(stillTodo)
        assertEquals(TaskStatus.TODO.name, stillTodo!!.status)
        TodayTasksWidgetProvider.setActiveOwnerId(app, "")
    }
}
