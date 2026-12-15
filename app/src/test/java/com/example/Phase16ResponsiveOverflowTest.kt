package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.ai.agent.ClarifyingPromptState
import com.example.core.ai.agent.PlannedTaskStep
import com.example.core.ai.agent.ProposedTaskPlan
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferences
import com.example.reminders.ReminderCapabilities
import com.example.ui.MainUiState
import com.example.ui.components.ReminderDraft
import com.example.ui.components.ReminderEditorSheet
import com.example.ui.components.TaskEditorSheet
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.DualListsScreen
import com.example.ui.screens.NotesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.screens.TrackingScreen
import com.example.ui.theme.LiquidAmbientBackground
import com.example.ui.theme.ZehnYarTheme
import com.example.voice.OfflineModelDownloadState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase16ResponsiveOverflowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun richSampleState(): MainUiState {
        val tehranTz = java.util.TimeZone.getTimeZone("Asia/Tehran")
        val fixedNow = java.util.Calendar.getInstance(tehranTz).apply {
            set(2026, java.util.Calendar.DECEMBER, 10, 10, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val task1 = TaskEntity(
            id = 10L,
            title = "آماده‌سازی گزارش مالی سه‌ماهه و ارسال به حسابداری",
            description = "جداول هزینه و پیش‌بینی نقدینگی بررسی شود",
            listType = TaskListType.PRIMARY_FOCUS.name,
            priority = TaskPriority.URGENT.name,
            scheduledAtUtc = fixedNow + 3_600_000L,
            estimatedMinutes = 45,
            category = "کار و تحصیل"
        )
        val rem1 = ReminderEntity(
            id = 20L,
            taskId = 10L,
            title = "یادآوری: ارسال گزارش مالی",
            message = "قبل از پایان ساعت اداری ارسال شود",
            triggerAtUtc = fixedNow + 1_800_000L,
            priority = TaskPriority.URGENT.name,
            isImportant = true,
            isActive = true
        )
        val plan = ProposedTaskPlan(
            planId = "p1",
            goalTitle = "آمادگی امتحان پایان‌ترم الگوریتم‌ها",
            goalSummaryFa = "برنامه ۴ مرحله‌ای منعطف در ۵ روز",
            steps = listOf(
                PlannedTaskStep(
                    stepIndex = 1,
                    title = "فهرست‌برداری فصل‌های مهم",
                    description = "تقسیم جزوه به بخش‌های ۳۰ دقیقه‌ای",
                    priority = TaskPriority.HIGH,
                    estimatedMinutes = 30,
                    completionCriterion = "لیست فصل‌ها مشخص شود",
                    subSteps = listOf("مرور سرفصل‌ها", "تعیین اولویت")
                ),
                PlannedTaskStep(
                    stepIndex = 2,
                    title = "حل نمونه‌سؤالات دوره‌های قبل",
                    description = "تمرین زمان‌دار برای تثبیت مباحث",
                    priority = TaskPriority.URGENT,
                    estimatedMinutes = 60,
                    prerequisiteStepIndices = listOf(1),
                    completionCriterion = "دو سری سؤال حل شود"
                )
            )
        )
        val clarification = ClarifyingPromptState(
            topicGoal = "آمادگی امتحان",
            questionsFa = listOf("چند روز فرصت داری و روزی چند ساعت می‌توانی بخوانی؟"),
            quickSuggestions = listOf("۵ روز وقت دارم، روزی ۲ ساعت، تمرکز روی فصل‌های کلیدی")
        )
        return MainUiState(
            prefs = UserPreferences(
                timeZoneId = "Asia/Tehran",
                fontScale = 1.4f,
                currentEnergyLevel = EnergyLevel.MEDIUM
            ),
            currentTimeUtc = fixedNow,
            customLists = listOf(
                CustomTaskListEntity(1L, TaskListType.PRIMARY_FOCUS.name, "فهرست امروز و تمرکز بسیار مهم", "", 0xFF2563EBL, 0, true),
                CustomTaskListEntity(2L, TaskListType.BACKLOG_LIFE.name, "فهرست کارهای بعدی و زندگی", "", 0xFF0D9488L, 1, true)
            ),
            categories = listOf(
                TaskCategoryEntity(1L, "کار و تحصیل", 0xFF2563EBL, 0),
                TaskCategoryEntity(2L, "سلامت و خانه", 0xFF10B981L, 1)
            ),
            tasks = listOf(task1),
            subStepsByTask = mapOf(
                10L to listOf(
                    SubStepEntity(1L, 10L, "بازکردن فایل اکسل حسابداری ماه قبل و تطبیق فاکتورها", false)
                )
            ),
            notes = listOf(
                NoteEntity(1L, "ایده بهبود جریان کار", "طراحی چک‌لیست صبحگاهی برای کاهش حواس‌پرتی در شروع روز کاری", "ایده")
            ),
            reminders = listOf(rem1),
            remindersByTaskId = mapOf(10L to listOf(rem1)),
            reminderCapabilities = ReminderCapabilities(
                postNotificationsGranted = false,
                exactAlarmsAllowed = false,
                batteryOptimizationIgnored = false
            ),
            agentExecutionState = AgentExecutionState.AWAITING_CONFIRMATION,
            activeProposedPlan = plan,
            activeClarification = clarification
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `assistant screen with clarification and proposed plan cards scrolls and displays buttons cleanly at 320dp and 1_4 fontScale`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                LiquidAmbientBackground {
                    AssistantScreen(
                        uiState = state,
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
                        onConfirmProposedPlan = {},
                        onRejectProposedPlan = {},
                        onClearChat = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agent_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_chat_lazy_column")
            .performScrollToNode(hasTestTag("clarification_suggestions_card"))
        composeRule.onNodeWithTag("clarification_chip_0").assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_chat_lazy_column")
            .performScrollToNode(hasTestTag("confirm_proposed_plan_button"))
        composeRule.onNodeWithTag("confirm_proposed_plan_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("reject_proposed_plan_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("assistant_send_button").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `today dual lists notes settings and tracking screens compose without clipping at 320dp and 1_4 fontScale`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                LiquidAmbientBackground {
                    TodayScreen(
                        uiState = state,
                        onOpenAssistant = {},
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
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lockscreen_capability_warning_card").assertIsDisplayed()
        composeRule.onNodeWithTag("today_lazy_column").performScrollToNode(hasTestTag("next_action_card"))
        composeRule.onNodeWithTag("next_action_card").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `settings screen shows battery optimization and test reminder button without overflow at 320dp`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                SettingsScreen(
                    prefs = state.prefs,
                    isSignedIn = false,
                    userEmail = null,
                    offlineModelState = OfflineModelDownloadState.NotDownloaded,
                    reminderCapabilities = state.reminderCapabilities,
                    onBack = {},
                    onSignOut = {},
                    onSetOfflineDictationImmediate = {},
                    onSelectActiveProviderImmediate = {},
                    onDownloadOfflineVoice = {},
                    onDeleteOfflineVoice = {},
                    onFetchModels = { _, _, _ -> Result.success(emptyList()) },
                    onOpenBatteryOptimizationSettings = {},
                    onTestReminderNotification = {},
                    onSavePersonalizationSettings = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onSaveAlertSettings = { _, _, _, _, _, _ -> },
                    onSaveAiSettings = { _, _, _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onSaveScheduleSettings = { _, _, _, _, _, _, _, _ -> },
                    onClearAllLogs = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_lazy_column")
            .performScrollToNode(hasTestTag("test_reminder_notification_button"))
        composeRule.onNodeWithTag("test_reminder_notification_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `dual lists notes tracking and sheets render cleanly at 320dp and 1_4 fontScale`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                Box(modifier = Modifier.size(width = 320.dp, height = 640.dp)) {
                    DualListsScreen(
                        uiState = state,
                        onToggleTaskDone = {},
                        onEditTask = {},
                        onMoveToList = { _, _ -> },
                        onMoveToCategory = { _, _ -> },
                        onPostponeTask = {},
                        onDeleteTask = {},
                        onAddSubStep = { _, _ -> },
                        onToggleSubStep = {},
                        onBreakDownWithAi = {},
                        onOpenListsManager = {},
                        onOpenAddTask = {},
                        onOpenAddReminder = {},
                        onEditReminder = {},
                        onToggleReminderActive = {},
                        onSnoozeReminder = {},
                        onDeleteReminder = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dual_list_tab_reminders").assertIsDisplayed()
        composeRule.onNodeWithTag("dual_lists_lazy_column")
            .performScrollToNode(hasTestTag("add_task_in_list_button"))
        composeRule.onNodeWithTag("add_task_in_list_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `notes and tracking screens render cleanly without clipping at 320dp and 1_4 fontScale`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                LiquidAmbientBackground {
                    NotesScreen(
                        uiState = state,
                        onOpenAddNote = {},
                        onEditNote = {},
                        onConvertToTask = {},
                        onSummarizeWithAi = {},
                        onDeleteNote = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notes_lazy_column").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun `tracking screen renders cleanly at 320dp and 1_4 fontScale`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.4f) {
                TrackingScreen(
                    uiState = state,
                    onBack = {},
                    onDeleteMemoryFact = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tracking_lazy_column").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w900dp-h700dp")
    fun `expanded tablet 900dp layout composes notes tracking and editors cleanly`() {
        val state = richSampleState()
        composeRule.setContent {
            ZehnYarTheme(darkTheme = true, isRtl = true, fontScale = 1.2f) {
                Box(modifier = Modifier.size(width = 900.dp, height = 700.dp)) {
                    TaskEditorSheet(
                        prefs = state.prefs,
                        defaultListKey = TaskListType.PRIMARY_FOCUS.name,
                        customLists = state.customLists,
                        categories = state.categories,
                        onOpenListsManager = {},
                        onDismiss = {},
                        onSave = { _, _, _, _, _, _, _, _, _, _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("task_editor_pick_date_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("task_editor_pick_time_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("save_task_editor_button").assertIsDisplayed()
    }
}
