package com.example.core.ai

import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler

data class PendingConfirmationAction(
    val descriptionFa: String,
    val toolCall: AiToolCall,
    val resolvedTaskId: Long? = null
)

data class ToolExecutionReport(
    val executedSummariesFa: List<String>,
    val dynamicFindingsFa: List<String>,
    val pendingConfirmation: PendingConfirmationAction?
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
        nowUtc: Long = System.currentTimeMillis()
    ): ToolExecutionReport {
        val executed = mutableListOf<String>()
        val findings = mutableListOf<String>()
        var pendingConfirm: PendingConfirmationAction? = null

        val existingActive = repo.getActiveTasksOnce()
        val createdTitlesThisTurn = mutableSetOf<String>()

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
                        TaskPriority.valueOf(call.priority ?: TaskPriority.MEDIUM.name)
                    }.getOrDefault(TaskPriority.MEDIUM)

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
                            isFixedEvent = call.isFixedEvent == true && scheduledUtc != null,
                            category = call.category?.ifBlank { "عمومی" } ?: "عمومی",
                            nextStepHint = call.nextStepHint.orEmpty(),
                            energyRequired = if (priority == TaskPriority.LOW) EnergyLevel.LOW.name else EnergyLevel.MEDIUM.name
                        )
                    )

                    call.subSteps.filter { it.isNotBlank() }.forEach { step ->
                        repo.addSubStep(taskId, step)
                    }

                    // If scheduled with specific time, create linked reminder automatically
                    if (scheduledUtc != null && scheduledUtc > nowUtc) {
                        val remId = repo.createReminder(
                            ReminderEntity(
                                taskId = taskId,
                                title = "یادآوری: $title",
                                message = call.nextStepHint?.takeIf { it.isNotBlank() }
                                    ?: "زمان انجام «$title» رسیده است.",
                                triggerAtUtc = scheduledUtc,
                                isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH
                            )
                        )
                        repo.getReminderById(remId)?.let { reminderScheduler.scheduleReminder(it) }
                    }

                    val timeInfo = scheduledUtc?.let {
                        " (${JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, prefs.usePersianDigits)})"
                    } ?: ""
                    executed.add("تسک «$title» ثبت شد$timeInfo")
                }

                "create_reminder" -> {
                    val title = call.title?.trim().orEmpty()
                    if (title.length < 2) continue
                    val triggerUtc = computeScheduleUtc(
                        call.copy(dayOffset = call.dayOffset ?: 0, hour24 = call.hour24 ?: 9),
                        nowUtc,
                        prefs.timeZoneId
                    ) ?: (nowUtc + 60 * 60_000L)

                    val remId = repo.createReminder(
                        ReminderEntity(
                            taskId = call.targetTaskId,
                            title = title,
                            message = call.description.orEmpty(),
                            triggerAtUtc = triggerUtc,
                            isImportant = true
                        )
                    )
                    repo.getReminderById(remId)?.let { reminderScheduler.scheduleReminder(it) }
                    val timeLabel = JalaliCalendar.formatRelativeDateTimeFa(
                        triggerUtc,
                        nowUtc,
                        prefs.timeZoneId,
                        prefs.usePersianDigits
                    )
                    executed.add("یادآوری «$title» برای $timeLabel تنظیم شد")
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
                        linkedEntityId = noteId
                    )
                    executed.add("یادداشت «$title» ذخیره شد")
                }

                "complete_task" -> {
                    val target = resolveTask(call, existingActive)
                    if (target != null) {
                        repo.completeTaskById(target.id)
                        executed.add("آفرین! تسک «${target.title}» تکمیل شد")
                    } else {
                        findings.add("تسک مورد نظر برای تکمیل پیدا نشد.")
                    }
                }

                "update_task" -> {
                    val target = resolveTask(call, existingActive)
                    if (target != null) {
                        val newSched = computeScheduleUtc(call, nowUtc, prefs.timeZoneId) ?: target.scheduledAtUtc
                        val newPriority = call.priority?.let {
                            runCatching { TaskPriority.valueOf(it).name }.getOrNull()
                        } ?: target.priority
                        val newList = call.listType?.let {
                            runCatching { TaskListType.valueOf(it).name }.getOrNull()
                        } ?: target.listType
                        repo.updateTask(
                            target.copy(
                                scheduledAtUtc = newSched,
                                priority = newPriority,
                                listType = newList
                            )
                        )
                        executed.add("تسک «${target.title}» به‌روزرسانی شد")
                    }
                }

                "delete_task" -> {
                    val target = resolveTask(call, existingActive)
                    if (target != null) {
                        pendingConfirm = PendingConfirmationAction(
                            descriptionFa = "آیا مطمئنی می‌خواهی تسک «${target.title}» حذف شود؟",
                            toolCall = call,
                            resolvedTaskId = target.id
                        )
                    }
                }

                "search_tasks" -> {
                    val q = call.searchQuery?.trim().orEmpty()
                    if (q.isNotBlank()) {
                        val matched = repo.searchTasks(q)
                        if (matched.isEmpty()) {
                            findings.add("در تسک‌ها موردی مرتبط با «$q» پیدا نشد.")
                        } else {
                            val lines = matched.take(5).joinToString("، ") { it.title }
                            findings.add("تسک‌های مرتبط با «$q»: $lines")
                        }
                    }
                }

                "search_notes" -> {
                    val q = call.searchQuery?.trim().orEmpty()
                    if (q.isNotBlank()) {
                        val matched = repo.searchNotes(q)
                        if (matched.isNotEmpty()) {
                            val lines = matched.take(4).joinToString("، ") { it.title }
                            findings.add("یادداشت‌های مرتبط با «$q»: $lines")
                        }
                    }
                }

                "search_user_memory" -> {
                    val q = call.searchQuery?.trim().orEmpty()
                    if (q.isNotBlank()) {
                        val facts = repo.searchMemoryFacts(q)
                        if (facts.isNotEmpty()) {
                            val lines = facts.take(4).joinToString(" | ") { "${it.factKey}: ${it.content}" }
                            findings.add("از حافظه قبلی: $lines")
                        }
                    }
                }

                "save_memory_fact" -> {
                    val key = call.memoryKey?.trim().orEmpty()
                    val value = call.memoryValue?.trim().orEmpty()
                    if (key.isNotBlank() && value.isNotBlank()) {
                        repo.saveMemoryFact(key, value, "CONVERSATION")
                        executed.add("نکته «$key» در حافظه دستیار ذخیره شد")
                    }
                }

                "get_overdue_tasks" -> {
                    val overdue = repo.getOverdueTasks(nowUtc)
                    if (overdue.isEmpty()) {
                        findings.add("هیچ کار عقب‌افتاده‌ای نداری! همه‌چیز تحت کنترل است.")
                    } else {
                        val titles = overdue.take(6).joinToString("، ") { it.title }
                        findings.add("${JalaliCalendar.toPersianDigits(overdue.size.toString())} کار عقب‌افتاده داری: $titles")
                    }
                }

                "generate_daily_plan" -> {
                    val plan = plannerEngine.buildAdaptivePlan(existingActive, prefs, nowUtc)
                    repo.replacePlanForDate(plan.jalaliDateKey, plan.slots)
                    val taskSlots = plan.slots.count { it.slotType == "TASK" || it.slotType == "FIXED_EVENT" }
                    executed.add("برنامه امروز با ${JalaliCalendar.toPersianDigits(taskSlots.toString())} فعالیت و استراحت‌های منظم ساخته شد")
                }
            }
        }

        return ToolExecutionReport(
            executedSummariesFa = executed,
            dynamicFindingsFa = findings,
            pendingConfirmation = pendingConfirm
        )
    }

    suspend fun confirmAndExecuteDeletion(action: PendingConfirmationAction): String {
        val taskId = action.resolvedTaskId ?: return "موردی برای حذف یافت نشد."
        val task = repo.getTaskById(taskId) ?: return "این تسک قبلاً حذف شده است."
        repo.deleteTaskById(taskId)
        return "تسک «${task.title}» با تأیید شما حذف شد."
    }

    private suspend fun resolveTask(call: AiToolCall, active: List<TaskEntity>): TaskEntity? {
        call.targetTaskId?.let { id ->
            active.firstOrNull { it.id == id }?.let { return it }
            repo.getTaskById(id)?.let { return it }
        }
        val query = call.searchQuery?.trim() ?: call.title?.trim() ?: return null
        return active.firstOrNull { it.title.contains(query, ignoreCase = true) }
            ?: repo.searchTasks(query).firstOrNull()
    }

    private fun computeScheduleUtc(call: AiToolCall, nowUtc: Long, tzId: String): Long? {
        val day = call.dayOffset
        val hour = call.hour24
        val minute = call.minute ?: 0
        if (day == null && hour == null) return null
        return JalaliCalendar.combineDayOffsetAndTime(
            baseUtcMillis = nowUtc,
            dayOffset = day ?: 0,
            hour24 = hour ?: 9,
            minute = minute,
            timeZoneId = tzId
        )
    }
}
