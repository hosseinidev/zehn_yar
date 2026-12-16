package com.example.core.ai.agent

import com.example.core.ai.AiToolCall
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.PendingReminderDraftSpec
import com.example.core.data.db.TaskPriority

enum class AgentExecutionState(val labelFa: String) {
    RECEIVED("دریافت پیام"),
    VOICE_CAPTURED("ضبط صدا دریافت شد"),
    AUDIO_VALIDATED("فایل صوتی معتبرسنجی شد"),
    TRANSCRIBED("متن صوت استخراج شد"),
    ANALYZED("تحلیل نیت و بافت"),
    ANALYZING("تحلیل نیت و بافت"),
    INTENT_PARSED("نیت کاربر استخراج شد"),
    TOOL_VALIDATED("ابزارها اعتبارسنجی شدند"),
    NEEDS_MORE_INFO("نیازمند تکمیل اطلاعات"),
    AWAITING_MISSING_SLOT("در انتظار تکمیل زمان یا جزئیات"),
    AWAITING_CONFIRMATION("در انتظار تأیید برنامه"),
    EXECUTING("در حال ثبت و زمان‌بندی"),
    TASK_SAVED("تسک ذخیره شد"),
    REMINDER_SAVED("یادآور ذخیره شد"),
    SCHEDULED("زمان‌بندی ثبت شد"),
    SCHEDULED_EXACT("آلارم دقیق تنظیم شد"),
    SCHEDULED_INEXACT("زمان‌بندی تقریبی تنظیم شد"),
    BLOCKED_BY_PERMISSION("مسدود توسط مجوز سیستم"),
    PARTIALLY_COMPLETED("اجرای ناقص با هشدار"),
    VERIFIED("اجرا و راستی‌آزمایی شد"),
    SUCCEEDED("اجرا و راستی‌آزمایی شد"),
    CONFIRMED("تأیید و نهایی شد"),
    FAILED("خطای اعتبارسنجی یا اجرا"),
    CANCELLED("لغو شد")
}

enum class UserIntentType {
    PURE_CONVERSATION,
    SIMPLE_SINGLE_TASK,
    COMPOUND_MULTI_TASK,
    COMPLEX_GOAL_OR_PROJECT,
    REMINDER_REQUEST,
    NOTE_CAPTURE,
    PLAN_DRAFT_CONFIRM,
    PLAN_DRAFT_REJECT,
    PLAN_DRAFT_MODIFY,
    TASK_MODIFICATION,
    QUERY_OR_SEARCH,
    DAILY_PLANNING
}

data class PlannedTaskStep(
    val stepIndex: Int,
    val title: String,
    val description: String,
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val estimatedMinutes: Int = 45,
    val dayOffset: Int? = null,
    val hour24: Int? = null,
    val minute: Int? = null,
    val prerequisiteStepIndices: List<Int> = emptyList(),
    val completionCriterion: String = "",
    val subSteps: List<String> = emptyList(),
    val createReminder: Boolean = false
)

data class ProposedTaskPlan(
    val planId: String,
    val goalTitle: String,
    val goalSummaryFa: String,
    val category: String = "کار و تحصیل",
    val steps: List<PlannedTaskStep>,
    val sourcePrompt: String = ""
)

data class ClarifyingPromptState(
    val topicGoal: String,
    val questionsFa: List<String>,
    val quickSuggestions: List<String> = emptyList()
)

data class SchemaValidationResult(
    val isValid: Boolean,
    val validToolCalls: List<AiToolCall> = emptyList(),
    val rejectedReasonsFa: List<String> = emptyList()
)

data class ExecutionVerificationResult(
    val verified: Boolean,
    val createdTaskIds: List<Long> = emptyList(),
    val createdReminderIds: List<Long> = emptyList(),
    val createdNoteIds: List<Long> = emptyList(),
    val verificationErrorFa: String? = null,
    val summaryFa: String = "",
    val executionStatus: AgentExecutionState = AgentExecutionState.SUCCEEDED,
    val pendingMissingTimeReminders: List<PendingReminderDraftSpec> = emptyList()
)

data class AgentTurnOutcome(
    val state: AgentExecutionState,
    val intent: UserIntentType,
    val replyFa: String,
    val actionSummary: String = "",
    val providerName: String = "",
    val isOfflineFallback: Boolean = false,
    val proposedPlan: ProposedTaskPlan? = null,
    val clarification: ClarifyingPromptState? = null,
    val pendingDeletion: PendingConfirmationAction? = null,
    val verification: ExecutionVerificationResult? = null,
    val detailedStatus: AgentExecutionState? = null,
    val requestedModelId: String = "",
    val actualResponderModelId: String = "",
    val failoverReasonFa: String? = null
)
