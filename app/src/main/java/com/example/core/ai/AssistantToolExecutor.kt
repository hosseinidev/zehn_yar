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
    val observationsForAiFa: String = ""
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
    suspend fun executeTools(
        toolCalls: List<AiToolCall>,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis(),
        expectedMemoryEpoch: Long? = null
    ): ToolExecutionReport {
        val executed = mutableListOf<String>()
        val findings = mutableListOf<String>()
        val observations = mutableListOf<String>()
        var hadReadTools = false
        var pendingConfirm: PendingConfirmationAction? = null

        val existingActive = repo.getActiveTasksOnce()
        val createdTitlesThisTurn = mutableSetOf<String>()
        val createdTaskIdsByTitle = mutableMapOf<String, Long>()

        for (call in toolCalls) {
            when (call.toolName) {
                "create_task" -> {
                    val title = call.title?.trim().orEmpty()
                    if (title.length < 2) continue

                    // Prevent duplicate task creation within same turn or identical active task
                    val normalizedKey = title.lowercase()
                    if (normalizedKey in createdTitlesThisTurn ||
                        existingActive.any { it.title.trim().equals(title, ignoreCase = true) }
                    ) {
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

                    val scheduledUtc = computeScheduleUtc(call, nowUtc, prefs.timeZoneId)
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

                    // Only schedule a linked alarm reminder when an explicit clock hour was given
                    if (call.hour24 != null && scheduledUtc != null && scheduledUtc > nowUtc + 30_000L) {
                        val leadMs = prefs.reminderLeadMinutes.coerceIn(0, 120) * 60_000L
                        val leadCandidate = scheduledUtc - leadMs
                        val reminderTriggerUtc = if (leadCandidate > nowUtc + 60_000L) leadCandidate else scheduledUtc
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
                                offsetMinutesBeforeTask = if (reminderTriggerUtc == scheduledUtc) 0 else prefs.reminderLeadMinutes.coerceIn(0, 120),
                                scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name,
                                scheduledTimeZoneId = prefs.timeZoneId,
                                isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH
                            )
                        )
                        reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                        repo.getReminderById(remId)?.let {
                            reminderScheduler.scheduleReminder(it, prefs.reminderAlertMode)
                        }
                    }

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
                    executed.add("تسک «$title» ثبت شد$timeInfo$stepInfo")
                }

                "create_reminder" -> {
                    val rawTitle = call.title?.trim().orEmpty()
                    val title = cleanReminderTitle(rawTitle).ifBlank { rawTitle }
                    if (title.length < 2) continue

                    val hasExplicitHour = call.hour24 != null
                    val hasExplicitDay = call.dayOffset != null
                    val scheduledTaskUtc = if (hasExplicitHour || hasExplicitDay) {
                        computeScheduleUtc(call, nowUtc, prefs.timeZoneId)
                    } else null
                    val rule = parseRecurrenceRule(call.recurrenceRule)
                    val interval = (call.recurrenceInterval ?: 1).coerceAtLeast(1)
                    val priority = runCatching {
                        call.priority?.takeIf { it.isNotBlank() }?.let { TaskPriority.valueOf(it) }
                    }.getOrNull() ?: TaskPriority.HIGH

                    val normalizedKey = title.lowercase()
                    val linkedTaskId = call.targetTaskId
                        ?: createdTaskIdsByTitle[normalizedKey]
                        ?: existingActive.firstOrNull { it.title.trim().equals(title, ignoreCase = true) }?.id
                        ?: run {
                            val newTaskId = repo.createTask(
                                TaskEntity(
                                    title = title,
                                    description = call.description.orEmpty(),
                                    listType = TaskListType.PRIMARY_FOCUS.name,
                                    priority = priority.name,
                                    status = TaskStatus.TODO.name,
                                    scheduledAtUtc = scheduledTaskUtc,
                                    estimatedMinutes = call.estimatedMinutes?.takeIf { it in 5..480 },
                                    isFixedEvent = hasExplicitHour,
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

                    // Never invent fake alarm hours when the user gave no clock time
                    if (!hasExplicitHour) {
                        executed.add("تسک «$title» ثبت شد (زمان زنگ یادآوری هنوز مشخص نشده)")
                        findings.add("برای یادآور «$title» ساعت دقیقی مشخص نشده؛ لطفاً بگو چه ساعتی زنگ بزند.")
                        continue
                    }

                    val triggerUtc = computeFutureReminderUtc(call, nowUtc, prefs.timeZoneId)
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
                            isImportant = true
                        )
                    )
                    reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                    repo.getReminderById(remId)?.let {
                        reminderScheduler.scheduleReminder(it, prefs.reminderAlertMode)
                    }
                    val timeLabel = JalaliCalendar.formatRelativeDateTimeFa(
                        triggerUtc,
                        nowUtc,
                        prefs.timeZoneId,
                        prefs.usePersianDigits
                    )
                    executed.add("یادآوری و تسک «$title» برای $timeLabel تنظیم شد")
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
                            val newSched = computeScheduleUtc(call, nowUtc, prefs.timeZoneId) ?: target.scheduledAtUtc
                            val newPriority = call.priority?.let {
                                runCatching { TaskPriority.valueOf(it).name }.getOrNull()
                            } ?: target.priority
                            val newList = call.listType?.let {
                                runCatching { TaskListType.valueOf(it).name }.getOrNull()
                            } ?: target.listType
                            val newRule = call.recurrenceRule?.let { parseRecurrenceRule(it).name } ?: target.recurrenceRule
                            val newInterval = call.recurrenceInterval?.coerceAtLeast(1) ?: target.recurrenceInterval
                            repo.updateTask(
                                target.copy(
                                    title = call.title?.takeIf { it.isNotBlank() } ?: target.title,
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
                                repo.getRemindersForTask(target.id).forEach { rem ->
                                    if (!rem.isLinkedToTaskSchedule()) return@forEach
                                    val offsetMs = (rem.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                                    val nextTrigger = newSched - offsetMs
                                    val updatedRem = rem.copy(
                                        triggerAtUtc = nextTrigger,
                                        baseTriggerAtUtc = nextTrigger,
                                        repeatRule = newRule,
                                        repeatInterval = newInterval,
                                        scheduledTimeZoneId = prefs.timeZoneId,
                                        isActive = rem.isActive,
                                        isFired = if (rem.isActive) false else rem.isFired
                                    )
                                    repo.updateReminder(updatedRem)
                                    reminderScheduler.cancelReminder(updatedRem.id)
                                    if (updatedRem.isActive) {
                                        val mode = runCatching {
                                            com.example.core.data.prefs.ReminderAlertMode.valueOf(updatedRem.alertMode)
                                        }.getOrDefault(prefs.reminderAlertMode)
                                        reminderScheduler.scheduleReminder(updatedRem, mode)
                                    }
                                }
                            }
                            executed.add("تسک «${target.title}» به‌روزرسانی شد")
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
            observationsForAiFa = observations.joinToString("\n")
        )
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

        return TaskResolutionResult.NotFound
    }

    private fun computeScheduleUtc(call: AiToolCall, nowUtc: Long, tzId: String): Long? {
        val day = call.dayOffset
        val hour = call.hour24
        val minute = call.minute ?: 0
        if (day == null && hour == null) return null

        val effectiveDay = when {
            day == 0 && hour != null && hour in 0..4 -> {
                val (currentHour, _) = JalaliCalendar.getLocalTimeParts(nowUtc, tzId)
                if (currentHour >= 5) 1 else 0
            }
            day != null -> day
            hour != null -> {
                val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 0, hour, minute, tzId)
                if (todayCandidate <= nowUtc + 60_000L) 1 else 0
            }
            else -> 0
        }

        val effectiveHour = hour ?: 9

        return JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = nowUtc,
            dayOffset = effectiveDay,
            hour24 = effectiveHour,
            minute = minute,
            timeZoneId = tzId
        )
    }

    private fun computeFutureReminderUtc(call: AiToolCall, nowUtc: Long, tzId: String): Long {
        val day = call.dayOffset
        val hour = call.hour24
        val minute = call.minute ?: 0

        if (day == null && hour == null) {
            val cal = Calendar.getInstance(TimeZone.getTimeZone(tzId)).apply { timeInMillis = nowUtc }
            val currentHour = cal.get(Calendar.HOUR_OF_DAY)
            return if (currentHour >= 19) {
                JalaliCalendar.combineDayOffsetAndTime(nowUtc, 1, 9, 0, tzId)
            } else {
                nowUtc + 2 * 60 * 60_000L
            }
        }

        if (day == null && hour != null) {
            val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 0, hour, minute, tzId)
            return if (todayCandidate > nowUtc + 30_000L) {
                todayCandidate
            } else {
                JalaliCalendar.combineDayOffsetAndTime(nowUtc, 1, hour, minute, tzId)
            }
        }

        val resolvedDay = day ?: 0
        if (hour == null) {
            val nineAm = JalaliCalendar.combineDayOffsetAndTime(nowUtc, resolvedDay, 9, 0, tzId)
            return if (nineAm > nowUtc + 60_000L) {
                nineAm
            } else {
                nowUtc + 60 * 60_000L
            }
        }

        val candidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, resolvedDay, hour, minute, tzId)
        return if (candidate > nowUtc + 30_000L) {
            candidate
        } else {
            JalaliCalendar.combineDayOffsetAndTime(nowUtc, resolvedDay + 1, hour, minute, tzId)
        }
    }

    private fun cleanReminderTitle(raw: String): String {
        var out = " $raw "
        listOf(" یادم بنداز که ", " یادم بنداز ", " یادآوری کن ", " فراموش نکنم ", " یادم نره ").forEach {
            out = out.replace(it, " ")
        }
        return out.replace(Regex("\\s+"), " ").trim()
    }
}
