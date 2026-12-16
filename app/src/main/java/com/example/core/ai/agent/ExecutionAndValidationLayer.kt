package com.example.core.ai.agent

import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.ToolExecutionReport
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar

private val ALLOWED_TOOLS = setOf(
    "create_task",
    "create_reminder",
    "create_note",
    "expand_task",
    "complete_task",
    "update_task",
    "delete_task",
    "search_tasks",
    "search_notes",
    "get_overdue_tasks",
    "generate_daily_plan",
    "search_user_memory",
    "save_memory_fact"
)

class ExecutionAndValidationLayer(
    private val repo: ZehnYarRepository,
    private val toolExecutor: AssistantToolExecutor,
    private val schedulingAgent: SchedulingAgent,
    private val reminderAgent: ReminderAgent
) {

    fun validateToolCalls(calls: List<AiToolCall>): SchemaValidationResult {
        val valid = mutableListOf<AiToolCall>()
        val rejected = mutableListOf<String>()

        for (call in calls) {
            if (call.toolName !in ALLOWED_TOOLS) {
                rejected.add("ابزار نامعتبر «${call.toolName}» رد شد.")
                continue
            }
            if (call.toolName in setOf("create_task", "create_reminder")) {
                val title = call.title?.trim().orEmpty()
                if (title.length < 2) {
                    rejected.add("مورد بدون عنوان معتبر ثبت نشد.")
                    continue
                }
            }
            if (call.hour24 != null && call.hour24 !in 0..23) {
                rejected.add("ساعت نامعتبر (${call.hour24}) برای «${call.title.orEmpty()}» رد شد.")
                continue
            }
            if (call.minute != null && call.minute !in 0..59) {
                rejected.add("دقیقه نامعتبر (${call.minute}) برای «${call.title.orEmpty()}» رد شد.")
                continue
            }
            if (call.estimatedMinutes != null && call.estimatedMinutes !in 5..480) {
                rejected.add("مدت‌زمان نامعتبر (${call.estimatedMinutes}) رد شد.")
                continue
            }
            if (!call.priority.isNullOrBlank() &&
                runCatching { TaskPriority.valueOf(call.priority) }.isFailure
            ) {
                rejected.add("اولویت نامعتبر (${call.priority}) رد شد.")
                continue
            }
            if (!call.recurrenceRule.isNullOrBlank() &&
                runCatching { RecurrenceRule.valueOf(call.recurrenceRule) }.isFailure
            ) {
                rejected.add("الگوی تکرار نامعتبر (${call.recurrenceRule}) رد شد.")
                continue
            }

            // Enforce crisp title separation if a cloud model mistakenly copied a huge paragraph into title
            val sanitizedTitle = call.title?.trim()
            val sanitizedCall = if (sanitizedTitle != null && sanitizedTitle.length > 64) {
                val shortened = shortenOnBoundary(sanitizedTitle, maxChars = 48, maxWords = 8)
                val mergedDesc = listOfNotNull(sanitizedTitle, call.description?.takeIf { it.isNotBlank() })
                    .distinct()
                    .joinToString("\n")
                call.copy(title = shortened, description = mergedDesc)
            } else {
                call
            }
            valid.add(sanitizedCall)
        }

        return SchemaValidationResult(
            isValid = rejected.isEmpty(),
            validToolCalls = valid,
            rejectedReasonsFa = rejected
        )
    }

    suspend fun executeAndVerifyTools(
        toolCalls: List<AiToolCall>,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis(),
        expectedMemoryEpoch: Long? = null,
        userPromptText: String = "",
        userIntent: UserIntentType? = null
    ): Pair<ToolExecutionReport, ExecutionVerificationResult> {
        val validation = validateToolCalls(toolCalls)
        val beforeTaskIds = repo.getActiveTasksOnce().map { it.id }.toSet()
        val beforeRemIds = repo.getPendingReminders().map { it.id }.toSet()
        val beforeNoteIds = repo.searchNotes("").map { it.id }.toSet()

        val report = toolExecutor.executeTools(
            toolCalls = validation.validToolCalls,
            prefs = prefs,
            nowUtc = nowUtc,
            expectedMemoryEpoch = expectedMemoryEpoch,
            userPromptText = userPromptText
        )

        val afterTasks = repo.getActiveTasksOnce()
        val afterRems = repo.getPendingReminders()
        val afterNotes = repo.searchNotes("")

        val createdTaskIds = afterTasks.map { it.id }.filter { it !in beforeTaskIds }
        val createdRems = afterRems.filter { it.id !in beforeRemIds && !it.isTestReminder }
        val createdRemIds = createdRems.map { it.id }
        val createdNoteIds = afterNotes.map { it.id }.filter { it !in beforeNoteIds }

        val readOnlyTools = setOf("search_tasks", "search_notes", "search_user_memory", "get_overdue_tasks")
        val hasMutatingCall = validation.validToolCalls.any { it.toolName !in readOnlyTools }
        val mutatingExecutedOrPending = !hasMutatingCall ||
            report.executedSummariesFa.isNotEmpty() ||
            report.pendingConfirmation != null
        val missingReminderTime = report.pendingMissingTimeReminders.isNotEmpty() ||
            (userIntent == UserIntentType.REMINDER_REQUEST &&
                createdRemIds.isEmpty() &&
                validation.validToolCalls.none { it.toolName in readOnlyTools } &&
                validation.validToolCalls.any { it.toolName == "create_task" || it.toolName == "create_reminder" } &&
                validation.validToolCalls.none { it.hour24 != null })
        val isVerified = (validation.rejectedReasonsFa.isEmpty() || validation.validToolCalls.isNotEmpty()) &&
            mutatingExecutedOrPending &&
            !missingReminderTime

        val detailedExecStatus = when {
            missingReminderTime -> AgentExecutionState.AWAITING_MISSING_SLOT
            !isVerified -> AgentExecutionState.FAILED
            createdRems.any { it.schedulingState == "FAILED" } -> AgentExecutionState.PARTIALLY_COMPLETED
            createdRems.any { it.schedulingState == "SCHEDULED_INEXACT" } -> AgentExecutionState.SCHEDULED_INEXACT
            createdRems.isNotEmpty() -> AgentExecutionState.SCHEDULED_EXACT
            createdTaskIds.isNotEmpty() -> AgentExecutionState.TASK_SAVED
            else -> AgentExecutionState.VERIFIED
        }

        val verification = ExecutionVerificationResult(
            verified = isVerified,
            createdTaskIds = createdTaskIds,
            createdReminderIds = createdRemIds,
            createdNoteIds = createdNoteIds,
            verificationErrorFa = validation.rejectedReasonsFa.firstOrNull()
                ?: if (missingReminderTime) {
                    report.dynamicFindingsFa.firstOrNull()
                        ?: "برای تنظیم یادآوری باید ساعت مشخص شود؛ زمان زنگ یادآوری هنوز ثبت نشده است."
                } else if (!mutatingExecutedOrPending) {
                    report.dynamicFindingsFa.firstOrNull() ?: "تغییر درخواستی در پایگاه‌داده اعمال نشد."
                } else null,
            summaryFa = report.executedSummariesFa.joinToString(" • "),
            executionStatus = detailedExecStatus,
            pendingMissingTimeReminders = report.pendingMissingTimeReminders
        )
        return report to verification
    }

    suspend fun executeAndVerifyProposedPlan(
        plan: ProposedTaskPlan,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis(),
        expectedMemoryEpoch: Long? = null
    ): ExecutionVerificationResult {
        if (plan.steps.isEmpty()) {
            return ExecutionVerificationResult(
                verified = false,
                verificationErrorFa = "پیش‌نویس برنامه هیچ مرحله معتبری ندارد."
            )
        }

        val createdTaskIdByStepIdx = mutableMapOf<Int, Long>()
        val createdTaskIds = mutableListOf<Long>()
        val createdReminderIds = mutableListOf<Long>()

        for (step in plan.steps.sortedBy { it.stepIndex }) {
            val cleanTitle = step.title.trim().take(54)
            if (cleanTitle.length < 2) continue

            val dependsOnId = step.prerequisiteStepIndices
                .firstNotNullOfOrNull { prereqIdx -> createdTaskIdByStepIdx[prereqIdx] }

            val scheduledUtc = schedulingAgent.computeScheduledAtUtc(step, prefs, nowUtc)
            val descriptionBuilder = buildString {
                append(step.description.trim())
                if (step.completionCriterion.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append("معیار تکمیل: ${step.completionCriterion}")
                }
            }

            val taskEntity = TaskEntity(
                title = cleanTitle,
                description = descriptionBuilder,
                listType = TaskListType.PRIMARY_FOCUS.name,
                priority = step.priority.name,
                status = TaskStatus.TODO.name,
                scheduledAtUtc = scheduledUtc,
                estimatedMinutes = step.estimatedMinutes.coerceIn(5, 480),
                isFixedEvent = step.hour24 != null,
                category = plan.category.ifBlank { "کار و تحصیل" },
                dependsOnTaskId = dependsOnId,
                nextStepHint = step.subSteps.firstOrNull().orEmpty(),
                scheduledTimeZoneId = if (scheduledUtc != null) prefs.timeZoneId else "",
                energyRequired = if (step.priority == TaskPriority.LOW) EnergyLevel.LOW.name else EnergyLevel.MEDIUM.name
            )
            val newTaskId = repo.createTask(taskEntity)
            val persisted = repo.getTaskById(newTaskId)
            if (persisted == null) {
                return ExecutionVerificationResult(
                    verified = false,
                    createdTaskIds = createdTaskIds,
                    createdReminderIds = createdReminderIds,
                    verificationErrorFa = "راستی‌آزمایی ذخیره‌سازی برای مرحله «$cleanTitle» ناموفق بود."
                )
            }
            createdTaskIdByStepIdx[step.stepIndex] = newTaskId
            createdTaskIds.add(newTaskId)

            step.subSteps.filter { it.isNotBlank() }.distinct().forEach { sub ->
                repo.addSubStep(newTaskId, sub)
            }

            if (step.createReminder && step.hour24 != null && scheduledUtc != null) {
                reminderAgent.scheduleForTaskIfTimed(
                    task = persisted,
                    triggerAtUtc = scheduledUtc,
                    hasExplicitClockHour = true,
                    prefs = prefs,
                    nowUtc = nowUtc
                )?.let { createdReminderIds.add(it) }
            }
        }

        // Verify all tasks actually exist in Room before declaring SUCCEEDED
        val verifiedCount = createdTaskIds.count { repo.getTaskById(it) != null }
        if (verifiedCount != createdTaskIds.size || createdTaskIds.isEmpty()) {
            return ExecutionVerificationResult(
                verified = false,
                createdTaskIds = createdTaskIds,
                createdReminderIds = createdReminderIds,
                verificationErrorFa = "بخشی از مراحل در پایگاه‌داده راستی‌آزمایی نشدند."
            )
        }

        schedulingAgent.refreshTodayAdaptivePlan(prefs, nowUtc)
        repo.saveMemoryFact(
            key = "هدف: ${plan.goalTitle}",
            content = "${createdTaskIds.size} مرحله برای «${plan.goalTitle}» ثبت شد.",
            sourceType = "CONVERSATION",
            linkedEntityId = createdTaskIds.firstOrNull(),
            expectedEpoch = expectedMemoryEpoch
        )

        val summary = "برنامه «${plan.goalTitle}» با ${JalaliCalendar.toPersianDigits(createdTaskIds.size.toString())} مرحله، پیش‌نیازها و زمان‌بندی در لیست کارها ثبت و راستی‌آزمایی شد."
        return ExecutionVerificationResult(
            verified = true,
            createdTaskIds = createdTaskIds,
            createdReminderIds = createdReminderIds,
            summaryFa = summary
        )
    }

    private fun shortenOnBoundary(text: String, maxChars: Int, maxWords: Int): String {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return ""
        val sb = StringBuilder()
        for ((idx, word) in words.take(maxWords).withIndex()) {
            val nextLen = sb.length + (if (idx > 0) 1 else 0) + word.length
            if (nextLen > maxChars && sb.isNotEmpty()) break
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
        }
        return sb.toString().ifBlank { words.first().take(maxChars) }
    }
}
