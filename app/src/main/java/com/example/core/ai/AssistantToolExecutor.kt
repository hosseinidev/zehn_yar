package com.example.core.ai

import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import java.util.Calendar
import java.util.TimeZone

data class PendingReminderDraftSpec(
    val title: String,
    val description: String = "",
    val dayOffset: Int? = null,
    val durationMinutes: Int? = null,
    val recurrenceRule: String = "NONE",
    val recurrenceInterval: Int = 1,
    val targetTaskId: Long? = null
)

data class PendingConfirmationAction(
    val descriptionFa: String,
    val toolCall: AiToolCall,
    val resolvedTaskId: Long? = null
)

data class ToolExecutionReport(
    val executedSummariesFa: List<String>,
    val dynamicFindingsFa: List<String>,
    val pendingConfirmation: PendingConfirmationAction?,
    val hadReadToolCalls: Boolean = false,
    val observationsForAiFa: String = "",
    val pendingMissingTimeReminders: List<PendingReminderDraftSpec> = emptyList()
)

/**
 * Validates and executes AI tool calls inside app business logic.
 * Never allows AI output to blindly mutate or mass-delete user data.
 */
class AssistantToolExecutor(
    private val repo: ZehnYarRepository,
    private val reminderScheduler: ReminderScheduler,
    private val plannerEngine: AdaptivePlannerEngine
) {
    private val temporalResolver = PersianTemporalResolver()

    suspend fun executeTools(
        toolCalls: List<AiToolCall>,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis(),
        expectedMemoryEpoch: Long? = null,
        userPromptText: String = ""
    ): ToolExecutionReport {
        val executed = mutableListOf<String>()
        val findings = mutableListOf<String>()
        val observations = mutableListOf<String>()
        val pendingMissingTimeReminders = mutableListOf<PendingReminderDraftSpec>()
        var hadReadTools = false
        var pendingConfirm: PendingConfirmationAction? = null

        val existingActive = repo.getActiveTasksOnce()
        val existingPendingReminders = repo.getPendingReminders().filter { !it.isTestReminder }
        val scheduledReminderSignatures = existingPendingReminders
            .mapNotNull { r -> r.taskId?.let { tid -> tid to r.triggerAtUtc } }
            .toMutableSet()
        val createdReminderTaskIdsThisTurn = mutableSetOf<Long>()
        val createdTitlesThisTurn = mutableSetOf<String>()
        val createdTaskIdsByTitle = mutableMapOf<String, Long>()

        val userClauses = if (userPromptText.isNotBlank()) {
            temporalResolver.splitClausesSmart(userPromptText)
        } else {
            emptyList()
        }
        val actionToolCallsCount = toolCalls.count {
            it.toolName in setOf("create_task", "create_reminder", "update_task")
        }
        var currentActionIdx = 0
        val reconciledCalls = toolCalls.map { rawCall ->
            if (rawCall.toolName in setOf("create_task", "create_reminder", "update_task") &&
                userClauses.isNotEmpty()
            ) {
                val matchedClause = findMatchingClauseForCall(
                    call = rawCall,
                    clauses = userClauses,
                    actionIndex = currentActionIdx,
                    totalActionCalls = actionToolCallsCount
                )
                currentActionIdx++
                if (matchedClause != null) {
                    temporalResolver.reconcileToolCallWithUserText(rawCall, matchedClause, nowUtc, prefs.timeZoneId)
                } else {
                    rawCall
                }
            } else {
                rawCall
            }
        }
        val missingTimeReminderTitleKeys = reconciledCalls
            .filter { it.toolName == "create_reminder" && it.hour24 == null }
            .map { c ->
                val rawTitle = c.title?.trim().orEmpty()
                val cleaned = cleanReminderTitle(rawTitle).ifBlank { rawTitle }
                PersianTextNormalizer.normalizeForSearch(cleaned)
            }
            .filter { it.isNotBlank() }
            .toSet()

        for (call in reconciledCalls) {
            when (call.toolName) {
                "create_task" -> {
                    val title = call.title?.trim().orEmpty()
                    if (title.length < 2) continue

                    // Prevent duplicate task creation within same turn or identical active task
                    val normalizedKey = PersianTextNormalizer.normalizeForSearch(title)
                    if (normalizedKey in createdTitlesThisTurn) {
                        executed.add("تسک «$title» از قبل وجود داشت (از ثبت تکراری جلوگیری شد).")
                        continue
                    }
                    val existingDup = existingActive.firstOrNull {
                        PersianTextNormalizer.normalizeForSearch(it.title) == normalizedKey
                    }
                    if (existingDup != null) {
                        if (existingDup.scheduledAtUtc == null && (call.dayOffset != null || call.hour24 != null)) {
                            val (dupSchedUtc, dupRemTriggerUtc) = temporalResolver.computeUnifiedScheduleAndReminderUtc(
                                dayOffset = call.dayOffset,
                                hour24 = call.hour24,
                                minute = call.minute,
                                leadMinutes = prefs.reminderLeadMinutes,
                                nowUtc = nowUtc,
                                tzId = prefs.timeZoneId
                            )
                            if (dupSchedUtc != null) {
                                repo.updateTask(
                                    existingDup.copy(
                                        scheduledAtUtc = dupSchedUtc,
                                        scheduledTimeZoneId = prefs.timeZoneId,
                                        isFixedEvent = existingDup.isFixedEvent || (call.isFixedEvent == true && call.hour24 != null)
                                    )
                                )
                                createdTaskIdsByTitle[normalizedKey] = existingDup.id
                                if (call.hour24 != null && dupRemTriggerUtc != null &&
                                    !existingDup.reminderDisabledByUser &&
                                    (existingDup.id to dupRemTriggerUtc) !in scheduledReminderSignatures
                                ) {
                                    val offsetMinutes = if (dupRemTriggerUtc == dupSchedUtc) {
                                        0
                                    } else {
                                        prefs.reminderLeadMinutes.coerceIn(0, 120)
                                    }
                                    val remId = repo.createReminder(
                                        ReminderEntity(
                                            taskId = existingDup.id,
                                            title = "یادآوری: ${existingDup.title}",
                                            message = existingDup.nextStepHint.ifBlank {
                                                prefs.customReminderMessage.ifBlank { "زمان انجام «${existingDup.title}» رسیده است." }
                                            },
                                            triggerAtUtc = dupRemTriggerUtc,
                                            baseTriggerAtUtc = dupRemTriggerUtc,
                                            repeatRule = existingDup.recurrenceRule,
                                            repeatInterval = existingDup.recurrenceInterval,
                                            priority = existingDup.priority,
                                            alertMode = prefs.reminderAlertMode.name,
                                            offsetMinutesBeforeTask = offsetMinutes,
                                            scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                                            scheduledTimeZoneId = prefs.timeZoneId,
                                            isImportant = existingDup.priority == TaskPriority.URGENT.name || existingDup.priority == TaskPriority.HIGH.name,
                                            operationKey = "rem_task_${existingDup.id}_$dupRemTriggerUtc"
                                        )
                                    )
                                    scheduledReminderSignatures.add(existingDup.id to dupRemTriggerUtc)
                                    createdReminderTaskIdsThisTurn.add(existingDup.id)
                                    reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                                    repo.getReminderById(remId)?.let { savedRem ->
                                        val schedOutcome = reminderScheduler.scheduleReminder(savedRem, prefs.reminderAlertMode)
                                        repo.updateReminderSchedulingStatus(
                                            reminderId = remId,
                                            state = schedOutcome.stateCode,
                                            scheduledAtUtc = schedOutcome.scheduledForUtc,
                                            error = schedOutcome.errorMessageFa
                                        )
                                    }
                                }
                                executed.add(
                                    "تسک «${existingDup.title}» از قبل وجود داشت و زمان‌بندی آن به‌روزرسانی شد (${
                                        JalaliCalendar.formatRelativeDateTimeFa(dupSchedUtc, nowUtc, prefs.timeZoneId, prefs.usePersianDigits)
                                    })."
                                )
                                continue
                            }
                        }
                        if (call.subSteps.isNotEmpty()) {
                            val existingStepTitles = repo.getSubStepsOnce(existingDup.id)
                                .map { PersianTextNormalizer.normalizeForSearch(it.title) }
                                .toSet()
                            call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                                if (PersianTextNormalizer.normalizeForSearch(step) !in existingStepTitles) {
                                    repo.addSubStep(existingDup.id, step)
                                }
                            }
                        }
                        executed.add("تسک «$title» از قبل وجود داشت (از ثبت تکراری جلوگیری شد).")
                        continue
                    }
                    createdTitlesThisTurn.add(normalizedKey)

                    val listType = runCatching {
                        TaskListType.valueOf(call.listType ?: TaskListType.PRIMARY_FOCUS.name)
                    }.getOrDefault(TaskListType.PRIMARY_FOCUS)

                    val priority = runCatching {
                        call.priority?.takeIf { it.isNotBlank() }?.let { TaskPriority.valueOf(it) }
                            ?: prefs.defaultTaskPriority
                    }.getOrDefault(prefs.defaultTaskPriority)

                    val rule = parseRecurrenceRule(call.recurrenceRule)
                    val interval = (call.recurrenceInterval ?: 1).coerceAtLeast(1)

                    // If paired with an untimed create_reminder in the same turn, NEVER invent a fake 09:00 slot
                    val pairedWithUntimedReminder = call.hour24 == null &&
                        (normalizedKey in missingTimeReminderTitleKeys || missingTimeReminderTitleKeys.size == 1 && reconciledCalls.count { it.toolName == "create_task" } == 1)

                    val (scheduledUtc, reminderTriggerUtc) = if (pairedWithUntimedReminder) {
                        null to null
                    } else {
                        temporalResolver.computeUnifiedScheduleAndReminderUtc(
                            dayOffset = call.dayOffset,
                            hour24 = call.hour24,
                            minute = call.minute,
                            leadMinutes = prefs.reminderLeadMinutes,
                            nowUtc = nowUtc,
                            tzId = prefs.timeZoneId
                        )
                    }
                    val safeDuration = call.estimatedMinutes?.takeIf { it in 5..480 }

                    val taskId = repo.createTask(
                        TaskEntity(
                            title = title,
                            description = call.description.orEmpty(),
                            listType = listType.name,
                            priority = priority.name,
                            status = TaskStatus.TODO.name,
                            scheduledAtUtc = scheduledUtc,
                            estimatedMinutes = safeDuration,
                            isFixedEvent = call.isFixedEvent == true && call.hour24 != null && scheduledUtc != null,
                            category = call.category?.ifBlank { "عمومی" } ?: "عمومی",
                            recurrenceRule = rule.name,
                            recurrenceInterval = interval,
                            nextStepHint = call.nextStepHint.orEmpty(),
                            scheduledTimeZoneId = if (scheduledUtc != null) prefs.timeZoneId else "",
                            energyRequired = if (priority == TaskPriority.LOW) EnergyLevel.LOW.name else EnergyLevel.MEDIUM.name
                        )
                    )
                    createdTaskIdsByTitle[normalizedKey] = taskId

                    call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                        repo.addSubStep(taskId, step)
                    }

                    // Only schedule a linked alarm reminder when an explicit clock hour was given and not already scheduled
                    var schedWarningSuffix = ""
                    if (call.hour24 != null && reminderTriggerUtc != null &&
                        (taskId to reminderTriggerUtc) !in scheduledReminderSignatures
                    ) {
                        val offsetMinutes = if (reminderTriggerUtc == scheduledUtc) {
                            0
                        } else {
                            prefs.reminderLeadMinutes.coerceIn(0, 120)
                        }
                        val remId = repo.createReminder(
                            ReminderEntity(
                                taskId = taskId,
                                title = "یادآوری: $title",
                                message = call.nextStepHint?.takeIf { it.isNotBlank() }
                                    ?: call.description?.takeIf { it.isNotBlank() }
                                    ?: prefs.customReminderMessage.ifBlank { "زمان انجام «$title» رسیده است." },
                                triggerAtUtc = reminderTriggerUtc,
                                baseTriggerAtUtc = reminderTriggerUtc,
                                repeatRule = rule.name,
                                repeatInterval = interval,
                                priority = priority.name,
                                alertMode = prefs.reminderAlertMode.name,
                                offsetMinutesBeforeTask = offsetMinutes,
                                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                                scheduledTimeZoneId = prefs.timeZoneId,
                                isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH,
                                operationKey = "rem_task_${taskId}_$reminderTriggerUtc"
                            )
                        )
                        scheduledReminderSignatures.add(taskId to reminderTriggerUtc)
                        createdReminderTaskIdsThisTurn.add(taskId)
                        reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                        repo.getReminderById(remId)?.let { savedRem ->
                            val schedOutcome = reminderScheduler.scheduleReminder(savedRem, prefs.reminderAlertMode)
                            repo.updateReminderSchedulingStatus(
                                reminderId = remId,
                                state = schedOutcome.stateCode,
                                scheduledAtUtc = schedOutcome.scheduledForUtc,
                                error = schedOutcome.errorMessageFa
                            )
                            if (schedOutcome.securityExceptionOccurred || !schedOutcome.isExact) {
                                schedWarningSuffix = " (هشدار: زمان‌بندی تقریبی ثبت شد — مجوز زنگ دقیق فعال نیست)"
                                findings.add("یادآور «$title» در حالت تقریبی ثبت شد؛ برای دقت روی صفحه قفل مجوز آلارم دقیق را فعال کن.")
                            } else if (!reminderScheduler.canUseFullScreenIntent()) {
                                schedWarningSuffix = " (بدون نمایش تمام‌صفحه روی صفحه قفل)"
                            }
                        }
                    }
                    if (!pairedWithUntimedReminder) {
                        val timeInfo = if (scheduledUtc != null) {
                            if (call.hour24 != null) {
                                " (${JalaliCalendar.formatRelativeDateTimeFa(scheduledUtc, nowUtc, prefs.timeZoneId, prefs.usePersianDigits)})"
                            } else {
                                " (${JalaliCalendar.fromUtcMillis(scheduledUtc, prefs.timeZoneId).formatFa(prefs.usePersianDigits)} - بدون ساعت زنگ)"
                            }
                        } else ""
                        val stepInfo = if (call.subSteps.isNotEmpty()) {
                            " + ${JalaliCalendar.toPersianDigits(call.subSteps.size.toString())} زیرمرحله"
                        } else ""
                        executed.add("تسک «$title» ثبت شد$timeInfo$stepInfo$schedWarningSuffix")
                    }
                }

                "create_reminder" -> {
                    val rawTitle = call.title?.trim().orEmpty()
                    val title = cleanReminderTitle(rawTitle).ifBlank { rawTitle }
                    if (title.length < 2) continue

                    val hasExplicitHour = call.hour24 != null
                    val rule = parseRecurrenceRule(call.recurrenceRule)
                    val interval = (call.recurrenceInterval ?: 1).coerceAtLeast(1)
                    val normalizedKey = PersianTextNormalizer.normalizeForSearch(title)
                    val existingLinkedTaskId = call.targetTaskId
                        ?: createdTaskIdsByTitle[normalizedKey]
                        ?: existingActive.firstOrNull { PersianTextNormalizer.normalizeForSearch(it.title) == normalizedKey }?.id

                    // NEVER invent fake alarm hours or create a pre-timed TaskEntity when clock hour is missing
                    if (!hasExplicitHour) {
                        val multiItemActionCount = reconciledCalls.count {
                            it.toolName in setOf("create_task", "create_reminder", "create_note")
                        }
                        val isPartOfMultiItemCapture = multiItemActionCount >= 2 &&
                            existingLinkedTaskId == null &&
                            executed.isNotEmpty()
                        if (isPartOfMultiItemCapture) {
                            val priority = runCatching {
                                call.priority?.takeIf { it.isNotBlank() }?.let { TaskPriority.valueOf(it) }
                            }.getOrNull() ?: prefs.defaultTaskPriority
                            val newTaskId = repo.createTask(
                                TaskEntity(
                                    title = title,
                                    description = call.description.orEmpty(),
                                    listType = TaskListType.PRIMARY_FOCUS.name,
                                    priority = priority.name,
                                    status = TaskStatus.TODO.name,
                                    scheduledAtUtc = null,
                                    estimatedMinutes = call.estimatedMinutes?.takeIf { it in 5..480 },
                                    isFixedEvent = false,
                                    category = call.category?.ifBlank { "عمومی" } ?: "عمومی",
                                    recurrenceRule = rule.name,
                                    recurrenceInterval = interval,
                                    nextStepHint = call.nextStepHint.orEmpty(),
                                    scheduledTimeZoneId = "",
                                    energyRequired = EnergyLevel.MEDIUM.name
                                )
                            )
                            call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                                repo.addSubStep(newTaskId, step)
                            }
                            createdTitlesThisTurn.add(normalizedKey)
                            createdTaskIdsByTitle[normalizedKey] = newTaskId
                            executed.add("تسک «$title» ثبت شد (بدون ساعت زنگ)")
                            findings.add("برای «$title» ساعت مشخص نشده بود؛ یادآور زنگ‌دار ثبت نشد.")
                            continue
                        }

                        val dayPrefix = when (call.dayOffset) {
                            0 -> "امروز "
                            1 -> "فردا "
                            2 -> "پس‌فردا "
                            else -> ""
                        }
                        findings.add("برای یادآور «$title» هنوز ساعت مشخص نشده؛ ${dayPrefix}چه ساعتی زنگ بزند؟")
                        pendingMissingTimeReminders.add(
                            PendingReminderDraftSpec(
                                title = title,
                                description = call.description.orEmpty(),
                                dayOffset = call.dayOffset,
                                durationMinutes = call.estimatedMinutes?.takeIf { it in 5..480 },
                                recurrenceRule = rule.name,
                                recurrenceInterval = interval,
                                targetTaskId = existingLinkedTaskId
                            )
                        )
                        continue
                    }

                    val hasExplicitDay = call.dayOffset != null
                    val (computedTaskUtc, computedTriggerUtc) = temporalResolver.computeUnifiedScheduleAndReminderUtc(
                        dayOffset = call.dayOffset,
                        hour24 = call.hour24,
                        minute = call.minute,
                        leadMinutes = 0,
                        nowUtc = nowUtc,
                        tzId = prefs.timeZoneId
                    )
                    val triggerUtc = computedTriggerUtc ?: JalaliCalendar.combineDayOffsetAndTime(
                        baseUtcMillis = nowUtc,
                        dayOffset = (call.dayOffset ?: 0) + 1,
                        hour24 = call.hour24!!,
                        minute = call.minute ?: 0,
                        timeZoneId = prefs.timeZoneId
                    )
                    val scheduledTaskUtc = when {
                        computedTriggerUtc != null && (hasExplicitHour || hasExplicitDay) -> computedTaskUtc
                        hasExplicitHour || hasExplicitDay -> triggerUtc
                        else -> null
                    }
                    val priority = runCatching {
                        call.priority?.takeIf { it.isNotBlank() }?.let { TaskPriority.valueOf(it) }
                    }.getOrNull() ?: TaskPriority.HIGH

                    val linkedTaskId = if (existingLinkedTaskId != null) {
                        repo.getTaskById(existingLinkedTaskId)?.let { existingTask ->
                            if (existingTask.scheduledAtUtc == null && scheduledTaskUtc != null) {
                                repo.updateTask(
                                    existingTask.copy(
                                        scheduledAtUtc = scheduledTaskUtc,
                                        scheduledTimeZoneId = prefs.timeZoneId,
                                        isFixedEvent = true
                                    )
                                )
                            }
                            if (call.subSteps.isNotEmpty()) {
                                val existingStepTitles = repo.getSubStepsOnce(existingTask.id)
                                    .map { PersianTextNormalizer.normalizeForSearch(it.title) }
                                    .toSet()
                                call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                                    if (PersianTextNormalizer.normalizeForSearch(step) !in existingStepTitles) {
                                        repo.addSubStep(existingTask.id, step)
                                    }
                                }
                            }
                        }
                        existingLinkedTaskId
                    } else {
                        val newTaskId = repo.createTask(
                            TaskEntity(
                                title = title,
                                description = call.description.orEmpty(),
                                listType = TaskListType.PRIMARY_FOCUS.name,
                                priority = priority.name,
                                status = TaskStatus.TODO.name,
                                scheduledAtUtc = scheduledTaskUtc,
                                estimatedMinutes = call.estimatedMinutes?.takeIf { it in 5..480 },
                                isFixedEvent = true,
                                category = call.category?.ifBlank { "یادآوری" } ?: "یادآوری",
                                recurrenceRule = rule.name,
                                recurrenceInterval = interval,
                                nextStepHint = call.nextStepHint.orEmpty(),
                                scheduledTimeZoneId = if (scheduledTaskUtc != null) prefs.timeZoneId else "",
                                energyRequired = EnergyLevel.MEDIUM.name
                            )
                        )
                        call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                            repo.addSubStep(newTaskId, step)
                        }
                        createdTitlesThisTurn.add(normalizedKey)
                        createdTaskIdsByTitle[normalizedKey] = newTaskId
                        newTaskId
                    }

                    // Deduplicate redundant same-turn create_task + create_reminder emitted by AI (`P4-REM-03`)
                    if (linkedTaskId in createdReminderTaskIdsThisTurn &&
                        repo.getRemindersForTask(linkedTaskId).any { it.isActive && !it.isTestReminder }
                    ) {
                        continue
                    }

                    if ((linkedTaskId to triggerUtc) in scheduledReminderSignatures) {
                        continue
                    }

                    val linkedRelative = scheduledTaskUtc != null && triggerUtc == scheduledTaskUtc
                    val remId = repo.createReminder(
                        ReminderEntity(
                            taskId = linkedTaskId,
                            title = "یادآوری: $title",
                            message = call.description?.takeIf { it.isNotBlank() }
                                ?: call.nextStepHint?.takeIf { it.isNotBlank() }
                                ?: prefs.customReminderMessage.ifBlank { "زمان انجام «$title» رسیده است." },
                            triggerAtUtc = triggerUtc,
                            baseTriggerAtUtc = triggerUtc,
                            repeatRule = rule.name,
                            repeatInterval = interval,
                            priority = priority.name,
                            alertMode = prefs.reminderAlertMode.name,
                            offsetMinutesBeforeTask = if (linkedRelative) 0 else null,
                            scheduleLinkType = if (linkedRelative) ReminderLinkType.RELATIVE_TO_TASK.name else ReminderLinkType.INDEPENDENT.name,
                            scheduledTimeZoneId = prefs.timeZoneId,
                            isImportant = true,
                            operationKey = "rem_ind_${linkedTaskId}_$triggerUtc"
                        )
                    )
                    scheduledReminderSignatures.add(linkedTaskId to triggerUtc)
                    createdReminderTaskIdsThisTurn.add(linkedTaskId)
                    reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                    var remWarningSuffix = ""
                    repo.getReminderById(remId)?.let { savedRem ->
                        val schedOutcome = reminderScheduler.scheduleReminder(savedRem, prefs.reminderAlertMode)
                        repo.updateReminderSchedulingStatus(
                            reminderId = remId,
                            state = schedOutcome.stateCode,
                            scheduledAtUtc = schedOutcome.scheduledForUtc,
                            error = schedOutcome.errorMessageFa
                        )
                        if (schedOutcome.securityExceptionOccurred || !schedOutcome.isExact) {
                            remWarningSuffix = " (هشدار: حالت تقریبی — مجوز آلارم دقیق فعال نیست)"
                            findings.add("یادآور «$title» با زمان‌بندی تقریبی تنظیم شد؛ برای جلوگیری از تاخیر، مجوز آلارم دقیق را فعال کن.")
                        } else if (!reminderScheduler.canUseFullScreenIntent()) {
                            remWarningSuffix = " (بدون نمایش تمام‌صفحه روی صفحه قفل)"
                        }
                    }
                    val timeLabel = JalaliCalendar.formatRelativeDateTimeFa(
                        triggerUtc,
                        nowUtc,
                        prefs.timeZoneId,
                        prefs.usePersianDigits
                    )
                    executed.add("یادآوری و تسک «$title» برای $timeLabel تنظیم شد$remWarningSuffix")
                }

                "expand_task" -> {
                    when (val res = resolveTaskMatch(call, existingActive)) {
                        is TaskResolutionResult.Matched -> {
                            val target = res.task
                            val mergedDescription = when {
                                call.description.isNullOrBlank() -> target.description
                                target.description.isBlank() -> call.description.trim()
                                call.description.trim() in target.description -> target.description
                                else -> "${target.description}\n${call.description.trim()}"
                            }
                            val updatedNextStep = call.nextStepHint?.takeIf { it.isNotBlank() } ?: target.nextStepHint
                            val updatedMinutes = call.estimatedMinutes?.takeIf { it in 5..480 } ?: target.estimatedMinutes
                            val updatedPriority = call.priority?.let {
                                runCatching { TaskPriority.valueOf(it).name }.getOrNull()
                            } ?: target.priority
                            repo.updateTask(
                                target.copy(
                                    description = mergedDescription,
                                    nextStepHint = updatedNextStep,
                                    estimatedMinutes = updatedMinutes,
                                    priority = updatedPriority
                                )
                            )
                            val addedCount = call.subSteps.filter { it.isNotBlank() }.distinct().count { step ->
                                repo.addSubStep(target.id, step)
                                true
                            }
                            executed.add(
                                if (addedCount > 0) {
                                    "تسک «${target.title}» با ${JalaliCalendar.toPersianDigits(addedCount.toString())} زیرمرحله و جزئیات بسط داده شد"
                                } else {
                                    "جزئیات تسک «${target.title}» تکمیل شد"
                                }
                            )
                        }
                        is TaskResolutionResult.Ambiguous -> {
                            val names = res.candidates.take(4).joinToString("، ") { "«${it.title}»" }
                            findings.add("چند کار مشابه پیدا شد ($names)؛ لطفاً نام دقیق‌تر کار را مشخص کن تا اشتباهی بسط داده نشود.")
                        }
                        TaskResolutionResult.NotFound -> {
                            findings.add("تسکی برای بسط دادن پیدا نشد؛ ابتدا تسک را ثبت کن.")
                        }
                    }
                }

                "create_note" -> {
                    val content = (call.noteContent ?: call.description ?: call.title)?.trim().orEmpty()
                    if (content.length < 2) continue
                    val title = call.title?.trim()?.ifBlank { content.take(36) } ?: content.take(36)
                    val noteId = repo.createNote(
                        NoteEntity(
                            title = title,
                            content = content,
                            category = call.category?.ifBlank { "ایده" } ?: "ایده",
                            linkedTaskId = call.targetTaskId
                        )
                    )
                    repo.saveMemoryFact(
                        key = title,
                        content = content.take(200),
                        sourceType = "NOTE",
                        linkedEntityId = noteId,
                        expectedEpoch = expectedMemoryEpoch
                    )
                    executed.add("یادداشت «$title» ذخیره شد")
                }

                "complete_task" -> {
                    when (val res = resolveTaskMatch(call, existingActive)) {
                        is TaskResolutionResult.Matched -> {
                            val target = res.task
                            val outcome = repo.completeTaskByIdDetailed(target.id)
                            outcome?.canceledReminderIds?.forEach { reminderScheduler.cancelReminder(it) }
                            outcome?.createdReminders?.forEach { nextRem ->
                                val mode = runCatching {
                                    com.example.core.data.prefs.ReminderAlertMode.valueOf(nextRem.alertMode)
                                }.getOrDefault(prefs.reminderAlertMode)
                                reminderScheduler.scheduleReminder(nextRem, mode)
                            }
                            executed.add("آفرین! تسک «${target.title}» تکمیل شد")
                        }
                        is TaskResolutionResult.Ambiguous -> {
                            val names = res.candidates.take(4).joinToString("، ") { "«${it.title}»" }
                            findings.add("چند کار مشابه برای تکمیل پیدا شد ($names)؛ لطفاً نام دقیق‌تر را بگو.")
                        }
                        TaskResolutionResult.NotFound -> {
                            findings.add("تسک مورد نظر برای تکمیل پیدا نشد.")
                        }
                    }
                }

                "update_task" -> {
                    when (val res = resolveTaskMatch(call, existingActive)) {
                        is TaskResolutionResult.Matched -> {
                            val target = res.task
                            val existingTimeParts = if (call.dayOffset != null && call.hour24 == null && target.scheduledAtUtc != null) {
                                JalaliCalendar.getLocalTimeParts(
                                    target.scheduledAtUtc,
                                    target.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                                )
                            } else {
                                null
                            }
                            val effectiveHour = call.hour24 ?: existingTimeParts?.first
                            val effectiveMinute = call.minute ?: existingTimeParts?.second
                            val (computedSched, computedAutoRemTrigger) = temporalResolver.computeUnifiedScheduleAndReminderUtc(
                                dayOffset = call.dayOffset,
                                hour24 = effectiveHour,
                                minute = effectiveMinute,
                                leadMinutes = prefs.reminderLeadMinutes,
                                nowUtc = nowUtc,
                                tzId = prefs.timeZoneId
                            )
                            val newSched = computedSched ?: target.scheduledAtUtc
                            val newPriority = call.priority?.let {
                                runCatching { TaskPriority.valueOf(it).name }.getOrNull()
                            } ?: target.priority
                            val newList = call.listType?.let {
                                runCatching { TaskListType.valueOf(it).name }.getOrNull()
                            } ?: target.listType
                            val newRule = call.recurrenceRule?.let { parseRecurrenceRule(it).name } ?: target.recurrenceRule
                            val newInterval = call.recurrenceInterval?.coerceAtLeast(1) ?: target.recurrenceInterval
                            val updatedTitle = call.title?.takeIf { it.isNotBlank() } ?: target.title
                            repo.updateTask(
                                target.copy(
                                    title = updatedTitle,
                                    description = call.description?.takeIf { it.isNotBlank() } ?: target.description,
                                    scheduledAtUtc = newSched,
                                    scheduledTimeZoneId = if (newSched != null) prefs.timeZoneId else target.scheduledTimeZoneId,
                                    estimatedMinutes = call.estimatedMinutes?.takeIf { it in 5..480 } ?: target.estimatedMinutes,
                                    priority = newPriority,
                                    listType = newList,
                                    nextStepHint = call.nextStepHint?.takeIf { it.isNotBlank() } ?: target.nextStepHint,
                                    recurrenceRule = newRule,
                                    recurrenceInterval = newInterval
                                )
                            )
                            call.subSteps.filter { it.isNotBlank() }.distinct().forEach { step ->
                                repo.addSubStep(target.id, step)
                            }
                            if (newSched != null && newSched != target.scheduledAtUtc) {
                                val existingRems = repo.getRemindersForTask(target.id).filter { !it.isTestReminder }
                                if (existingRems.isEmpty() &&
                                    !target.reminderDisabledByUser &&
                                    call.hour24 != null &&
                                    computedAutoRemTrigger != null
                                ) {
                                    val offsetMinutes = if (computedAutoRemTrigger == newSched) {
                                        0
                                    } else {
                                        prefs.reminderLeadMinutes.coerceIn(0, 120)
                                    }
                                    val autoRemId = repo.createReminder(
                                        ReminderEntity(
                                            taskId = target.id,
                                            title = "یادآوری: $updatedTitle",
                                            message = target.nextStepHint.ifBlank {
                                                prefs.customReminderMessage.ifBlank { "زمان انجام «$updatedTitle» رسیده است." }
                                            },
                                            triggerAtUtc = computedAutoRemTrigger,
                                            baseTriggerAtUtc = computedAutoRemTrigger,
                                            repeatRule = newRule,
                                            repeatInterval = newInterval,
                                            priority = newPriority,
                                            alertMode = prefs.reminderAlertMode.name,
                                            offsetMinutesBeforeTask = offsetMinutes,
                                            scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                                            scheduledTimeZoneId = prefs.timeZoneId,
                                            isImportant = newPriority == TaskPriority.URGENT.name || newPriority == TaskPriority.HIGH.name,
                                            operationKey = "rem_task_${target.id}_$computedAutoRemTrigger"
                                        )
                                    )
                                    reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                                    repo.getReminderById(autoRemId)?.let { savedRem ->
                                        val schedOutcome = reminderScheduler.scheduleReminder(savedRem, prefs.reminderAlertMode)
                                        repo.updateReminderSchedulingStatus(
                                            reminderId = autoRemId,
                                            state = schedOutcome.stateCode,
                                            scheduledAtUtc = schedOutcome.scheduledForUtc,
                                            error = schedOutcome.errorMessageFa
                                        )
                                    }
                                } else {
                                    existingRems.forEach { rem ->
                                        val isDirectReminderReschedule = rem.isLinkedToTaskSchedule() ||
                                            (existingRems.size == 1 && call.hour24 != null)
                                        if (!isDirectReminderReschedule) return@forEach
                                        val offsetMs = if (rem.isLinkedToTaskSchedule()) {
                                            (rem.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                                        } else {
                                            0L
                                        }
                                        val nextTrigger = newSched - offsetMs
                                        val keepActive = rem.isActive && !target.reminderDisabledByUser
                                        val updatedRem = rem.copy(
                                            triggerAtUtc = nextTrigger,
                                            baseTriggerAtUtc = nextTrigger,
                                            repeatRule = newRule,
                                            repeatInterval = newInterval,
                                            scheduledTimeZoneId = prefs.timeZoneId,
                                            isActive = keepActive,
                                            isFired = if (keepActive) false else rem.isFired,
                                            isSnoozed = false
                                        )
                                        repo.updateReminder(updatedRem)
                                        reminderScheduler.cancelReminder(updatedRem.id)
                                        if (keepActive) {
                                            val mode = runCatching {
                                                com.example.core.data.prefs.ReminderAlertMode.valueOf(updatedRem.alertMode)
                                            }.getOrDefault(prefs.reminderAlertMode)
                                            val schedOutcome = reminderScheduler.scheduleReminder(updatedRem, mode)
                                            repo.updateReminderSchedulingStatus(
                                                reminderId = updatedRem.id,
                                                state = schedOutcome.stateCode,
                                                scheduledAtUtc = schedOutcome.scheduledForUtc,
                                                error = schedOutcome.errorMessageFa
                                            )
                                        }
                                    }
                                }
                            }
                            executed.add("تسک «$updatedTitle» به‌روزرسانی شد")
                        }
                        is TaskResolutionResult.Ambiguous -> {
                            val names = res.candidates.take(4).joinToString("، ") { "«${it.title}»" }
                            findings.add("چند کار مشابه برای ویرایش پیدا شد ($names)؛ لطفاً نام دقیق‌تر کار را بگو.")
                        }
                        TaskResolutionResult.NotFound -> {
                            findings.add("تسک مورد نظر برای ویرایش یا زمان‌بندی پیدا نشد.")
                        }
                    }
                }

                "delete_task" -> {
                    when (val res = resolveTaskMatch(call, existingActive)) {
                        is TaskResolutionResult.Matched -> {
                            val target = res.task
                            pendingConfirm = PendingConfirmationAction(
                                descriptionFa = "آیا مطمئنی می‌خواهی تسک «${target.title}» حذف شود؟",
                                toolCall = call,
                                resolvedTaskId = target.id
                            )
                        }
                        is TaskResolutionResult.Ambiguous -> {
                            val names = res.candidates.take(4).joinToString("، ") { "«${it.title}»" }
                            findings.add("چند کار مشابه پیدا شد ($names)؛ برای جلوگیری از حذف اشتباه، نام دقیق‌تر را بگو.")
                        }
                        TaskResolutionResult.NotFound -> {
                            findings.add("تسک مورد نظر برای حذف پیدا نشد.")
                        }
                    }
                }

                "search_tasks" -> {
                    hadReadTools = true
                    val q = call.searchQuery?.trim().orEmpty()
                    val matched = if (q.isNotBlank()) repo.searchTasks(q) else existingActive.take(8)
                    if (matched.isEmpty()) {
                        val msg = "در تسک‌ها موردی مرتبط با «$q» پیدا نشد."
                        findings.add(msg)
                        observations.add("search_tasks('$q'): 0 مورد")
                    } else {
                        val lines = matched.take(5).joinToString("، ") { it.title }
                        findings.add("تسک‌های مرتبط با «$q»: $lines")
                        observations.add(
                            "search_tasks('$q'): " + matched.take(6).joinToString(" | ") { t ->
                                val sched = t.scheduledAtUtc?.let {
                                    JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, false)
                                } ?: "بدون زمان"
                                "[id=${t.id}] ${t.title} (${t.status}, $sched, جزئیات=${t.description.take(60)})"
                            }
                        )
                    }
                }

                "search_notes" -> {
                    hadReadTools = true
                    val q = call.searchQuery?.trim().orEmpty()
                    val matched = repo.searchNotes(q)
                    if (matched.isEmpty()) {
                        observations.add("search_notes('$q'): 0 مورد")
                    } else {
                        val lines = matched.take(4).joinToString("، ") { it.title }
                        findings.add("یادداشت‌های مرتبط با «$q»: $lines")
                        observations.add(
                            "search_notes('$q'): " + matched.take(5).joinToString(" | ") {
                                "[noteId=${it.id}] ${it.title}: ${it.content.take(80)}"
                            }
                        )
                    }
                }

                "search_user_memory" -> {
                    hadReadTools = true
                    val q = call.searchQuery?.trim().orEmpty()
                    if (q.isNotBlank()) {
                        val facts = repo.searchMemoryFacts(q)
                        if (facts.isEmpty()) {
                            observations.add("search_user_memory('$q'): 0 مورد")
                        } else {
                            val lines = facts.take(4).joinToString(" | ") { "${it.factKey}: ${it.content}" }
                            findings.add("از حافظه قبلی: $lines")
                            observations.add("search_user_memory('$q'): $lines")
                        }
                    }
                }

                "save_memory_fact" -> {
                    val key = call.memoryKey?.trim().orEmpty()
                    val value = call.memoryValue?.trim().orEmpty()
                    if (key.isNotBlank() && value.isNotBlank()) {
                        repo.saveMemoryFact(
                            key = key,
                            content = value,
                            sourceType = "CONVERSATION",
                            expectedEpoch = expectedMemoryEpoch
                        )
                        executed.add("نکته «$key» در حافظه دستیار ذخیره شد")
                    }
                }

                "get_overdue_tasks" -> {
                    hadReadTools = true
                    val overdue = repo.getOverdueTasks(nowUtc)
                    if (overdue.isEmpty()) {
                        val msg = "هیچ کار عقب‌افتاده‌ای نداری! همه‌چیز تحت کنترل است."
                        findings.add(msg)
                        observations.add("get_overdue_tasks: 0 کار عقب‌افتاده")
                    } else {
                        val titles = overdue.take(6).joinToString("، ") { it.title }
                        findings.add("${JalaliCalendar.toPersianDigits(overdue.size.toString())} کار عقب‌افتاده داری: $titles")
                        observations.add(
                            "get_overdue_tasks: " + overdue.take(8).joinToString(" | ") { t ->
                                "[id=${t.id}] ${t.title} (اولویت=${t.priority})"
                            }
                        )
                    }
                }

                "generate_daily_plan" -> {
                    val plan = repo.rebuildTodayAdaptivePlan(plannerEngine, nowUtc, prefs)
                    val taskSlots = plan.slots.count { it.slotType == "TASK" || it.slotType == "FIXED_EVENT" }
                    executed.add("برنامه امروز با ${JalaliCalendar.toPersianDigits(taskSlots.toString())} فعالیت و استراحت‌های منظم ساخته شد")
                    observations.add("generate_daily_plan: $taskSlots اسلات برای امروز ساخته شد.")
                }
            }
        }

        return ToolExecutionReport(
            executedSummariesFa = executed,
            dynamicFindingsFa = findings,
            pendingConfirmation = pendingConfirm,
            hadReadToolCalls = hadReadTools,
            observationsForAiFa = observations.joinToString("\n"),
            pendingMissingTimeReminders = pendingMissingTimeReminders
        )
    }

    private fun findMatchingClauseForCall(
        call: AiToolCall,
        clauses: List<String>,
        actionIndex: Int,
        totalActionCalls: Int
    ): String? {
        if (clauses.isEmpty()) return null
        if (clauses.size == 1) return clauses.first()
        val rawTitle = (call.title ?: call.searchQuery).orEmpty()
        val tokens = PersianTextNormalizer.normalizeForSearch(rawTitle)
            .split(Regex("[\\s،.؛:؟!\\-]+"))
            .filter { it.length >= 2 }
        if (tokens.isNotEmpty()) {
            val scored = clauses.map { clause ->
                val normClause = PersianTextNormalizer.normalizeForSearch(clause)
                clause to tokens.count { it in normClause }
            }.maxByOrNull { it.second }
            if (scored != null && scored.second > 0) {
                return scored.first
            }
        }
        return if (clauses.size == totalActionCalls) clauses.getOrNull(actionIndex) else null
    }

    suspend fun confirmAndExecuteDeletion(action: PendingConfirmationAction): String {
        val taskId = action.resolvedTaskId ?: return "موردی برای حذف یافت نشد."
        val task = repo.getTaskById(taskId) ?: return "این تسک قبلاً حذف شده است."
        repo.getRemindersForTask(taskId).forEach { rem ->
            reminderScheduler.cancelReminder(rem.id)
        }
        repo.deleteTaskById(taskId)
        return "تسک «${task.title}» با تأیید شما حذف شد."
    }

    private fun parseRecurrenceRule(raw: String?): RecurrenceRule =
        raw?.trim()?.let { r -> runCatching { RecurrenceRule.valueOf(r) }.getOrNull() }
            ?: RecurrenceRule.NONE

    private sealed interface TaskResolutionResult {
        data class Matched(val task: TaskEntity) : TaskResolutionResult
        data class Ambiguous(val candidates: List<TaskEntity>) : TaskResolutionResult
        data object NotFound : TaskResolutionResult
    }

    private suspend fun resolveTaskMatch(call: AiToolCall, active: List<TaskEntity>): TaskResolutionResult {
        call.targetTaskId?.let { id ->
            val owned = active.firstOrNull { it.id == id } ?: repo.getTaskById(id)
            return if (owned != null) TaskResolutionResult.Matched(owned) else TaskResolutionResult.NotFound
        }
        val rawQuery = (call.searchQuery?.trim() ?: call.title?.trim()).orEmpty()
        if (rawQuery.isBlank()) return TaskResolutionResult.NotFound

        val normQuery = PersianTextNormalizer.normalizeForSearch(rawQuery)
        val compactQuery = PersianTextNormalizer.normalizeTokenCompact(rawQuery)
        val queryTokens = normQuery.split(Regex("[\\s،.؛:؟!\\-]+")).filter { it.isNotBlank() }

        fun pickTier(matches: List<TaskEntity>): TaskResolutionResult? = when {
            matches.size == 1 -> TaskResolutionResult.Matched(matches.first())
            matches.size > 1 -> TaskResolutionResult.Ambiguous(matches)
            else -> null
        }

        // Tier 1: Exact normalized title match
        pickTier(
            active.filter {
                val nt = PersianTextNormalizer.normalizeForSearch(it.title)
                nt == normQuery || PersianTextNormalizer.normalizeTokenCompact(it.title) == compactQuery
            }
        )?.let { return it }

        // Tier 2: Whole-token phrase / word-boundary title match (e.g. "پروژه 2" matches "ارسال پروژه 2", not "پروژه 1" or "پروژه 20")
        if (queryTokens.isNotEmpty()) {
            val wholeTokenMatches = active.filter { task ->
                val titleTokens = PersianTextNormalizer.normalizeForSearch(task.title)
                    .split(Regex("[\\s،.؛:؟!\\-]+"))
                    .filter { it.isNotBlank() }
                queryTokens.all { qTok -> titleTokens.any { it == qTok } }
            }
            pickTier(wholeTokenMatches)?.let { return it }
        }

        // Tier 3: Substring title match (title ONLY) with whole-number boundary enforcement so "پروژه 2" never matches "پروژه 20"
        val queryDigits = Regex("\\d+").findAll(normQuery).map { it.value }.toList()
        pickTier(
            active.filter { task ->
                val normTitle = PersianTextNormalizer.normalizeForSearch(task.title)
                if (!normTitle.contains(normQuery)) return@filter false
                queryDigits.all { digits ->
                    Regex("(?<!\\d)${Regex.escape(digits)}(?!\\d)").containsMatchIn(normTitle)
                }
            }
        )?.let { return it }

        // Tier 4: Stopword-stripped Persian colloquial synonym/token overlap (e.g. "تماس با علی" <-> "به علی زنگ بزنم")
        // Strictly enforces exact whole-number digit matching so "پروژه 2" can NEVER match "پروژه 20" or "پروژه 1".
        val stopWords = setOf(
            "به", "با", "از", "در", "رو", "را", "که", "هم", "یه", "یک", "این", "اون",
            "من", "تو", "کار", "تسک", "مورد", "برای", "تا", "کن", "بکن", "بدم", "بزنم", "بزن"
        )
        val synonymGroups = listOf(
            setOf("زنگ", "تماس", "تلفن", "زنگزدن", "بزنم", "بزن", "زدم"),
            setOf("خرید", "بخرم", "بخر", "خریداری"),
            setOf("ارسال", "بفرست", "بفرستم", "فرستادن"),
            setOf("پرداخت", "بپردازم", "پرداختی"),
            setOf("دکتر", "پزشک", "مطب", "ویزیت"),
            setOf("جلسه", "قرار", "میتینگ", "ملاقات"),
            setOf("گزارش", "فایل", "سند"),
            setOf("دارو", "قرص", "نسخه")
        )
        fun canonicalToken(token: String): String {
            synonymGroups.forEachIndexed { idx, group ->
                if (token in group) return "__syn_$idx"
            }
            return token
        }

        val contentQueryTokens = queryTokens
            .filter { it !in stopWords && (it.length >= 2 || it.any(Char::isDigit)) }
            .map(::canonicalToken)
            .toSet()

        if (contentQueryTokens.isNotEmpty()) {
            val scored = active.mapNotNull { task ->
                val normTitle = PersianTextNormalizer.normalizeForSearch(task.title)
                val titleDigits = Regex("\\d+").findAll(normTitle).map { it.value }.toSet()
                val digitsMatch = queryDigits.all { d -> d in titleDigits }
                if (!digitsMatch) return@mapNotNull null

                val titleContentTokens = normTitle.split(Regex("[\\s،.؛:؟!\\-]+"))
                    .filter { it.isNotBlank() && it !in stopWords && (it.length >= 2 || it.any(Char::isDigit)) }
                    .map(::canonicalToken)
                    .toSet()
                val overlap = contentQueryTokens.intersect(titleContentTokens)
                if (overlap.isEmpty()) return@mapNotNull null

                val ratio = overlap.size.toFloat() / contentQueryTokens.size.toFloat()
                if (ratio >= 0.6f || (overlap.size >= 2)) {
                    task to (overlap.size * 10 + (ratio * 10).toInt())
                } else {
                    null
                }
            }.sortedByDescending { it.second }

            if (scored.isNotEmpty()) {
                val topScore = scored.first().second
                val topMatches = scored.filter { it.second == topScore }.map { it.first }
                pickTier(topMatches)?.let { return it }
            }
        }

        return TaskResolutionResult.NotFound
    }

    private fun cleanReminderTitle(raw: String): String {
        var out = " $raw "
        listOf(" یادم بنداز که ", " یادم بنداز ", " یادآوری کن ", " فراموش نکنم ", " یادم نره ").forEach {
            out = out.replace(it, " ")
        }
        return out.replace(Regex("\\s+"), " ").trim()
    }
}
