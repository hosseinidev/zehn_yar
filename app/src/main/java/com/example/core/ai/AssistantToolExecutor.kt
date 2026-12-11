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
                            scheduledTimeZoneId = if (scheduledUtc != null) prefs.timeZoneId else "",
                            energyRequired = if (priority == TaskPriority.LOW) EnergyLevel.LOW.name else EnergyLevel.MEDIUM.name
                        )
                    )
                    createdTaskIdsByTitle[normalizedKey] = taskId

                    call.subSteps.filter { it.isNotBlank() }.forEach { step ->
                        repo.addSubStep(taskId, step)
                    }

                    // If scheduled in the future, create linked reminder without firing prematurely
                    if (scheduledUtc != null && scheduledUtc > nowUtc + 30_000L) {
                        val leadMs = prefs.reminderLeadMinutes.coerceIn(0, 120) * 60_000L
                        val leadCandidate = scheduledUtc - leadMs
                        val reminderTriggerUtc = if (leadCandidate > nowUtc + 60_000L) leadCandidate else scheduledUtc
                        val remId = repo.createReminder(
                            ReminderEntity(
                                taskId = taskId,
                                title = "یادآوری: $title",
                                message = call.nextStepHint?.takeIf { it.isNotBlank() }
                                    ?: prefs.customReminderMessage.ifBlank { "زمان انجام «$title» رسیده است." },
                                triggerAtUtc = reminderTriggerUtc,
                                priority = priority.name,
                                alertMode = prefs.reminderAlertMode.name,
                                offsetMinutesBeforeTask = prefs.reminderLeadMinutes.coerceIn(0, 120),
                                scheduledTimeZoneId = prefs.timeZoneId,
                                isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH
                            )
                        )
                        reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                        repo.getReminderById(remId)?.let {
                            reminderScheduler.scheduleReminder(it, prefs.reminderAlertMode)
                        }
                    }

                    val timeInfo = scheduledUtc?.let {
                        " (${JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, prefs.usePersianDigits)})"
                    } ?: ""
                    executed.add("تسک «$title» ثبت شد$timeInfo")
                }

                "create_reminder" -> {
                    val rawTitle = call.title?.trim().orEmpty()
                    val title = cleanReminderTitle(rawTitle).ifBlank { rawTitle }
                    if (title.length < 2) continue

                    val hasExplicitTimeOrDay = call.hour24 != null || call.dayOffset != null
                    val triggerUtc = computeFutureReminderUtc(call, nowUtc, prefs.timeZoneId)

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
                                    priority = TaskPriority.HIGH.name,
                                    status = TaskStatus.TODO.name,
                                    scheduledAtUtc = if (hasExplicitTimeOrDay) triggerUtc else null,
                                    isFixedEvent = call.hour24 != null,
                                    category = call.category?.ifBlank { "یادآوری" } ?: "یادآوری",
                                    nextStepHint = call.nextStepHint.orEmpty(),
                                    scheduledTimeZoneId = if (hasExplicitTimeOrDay) prefs.timeZoneId else "",
                                    energyRequired = EnergyLevel.MEDIUM.name
                                )
                            )
                            createdTitlesThisTurn.add(normalizedKey)
                            createdTaskIdsByTitle[normalizedKey] = newTaskId
                            newTaskId
                        }

                    val remId = repo.createReminder(
                        ReminderEntity(
                            taskId = linkedTaskId,
                            title = "یادآوری: $title",
                            message = call.description?.takeIf { it.isNotBlank() }
                                ?: prefs.customReminderMessage.ifBlank { "زمان انجام «$title» رسیده است." },
                            triggerAtUtc = triggerUtc,
                            priority = TaskPriority.HIGH.name,
                            alertMode = prefs.reminderAlertMode.name,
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
                        val outcome = repo.completeTaskByIdDetailed(target.id)
                        outcome?.canceledReminderIds?.forEach { reminderScheduler.cancelReminder(it) }
                        outcome?.createdReminders?.forEach { nextRem ->
                            val mode = runCatching {
                                com.example.core.data.prefs.ReminderAlertMode.valueOf(nextRem.alertMode)
                            }.getOrDefault(prefs.reminderAlertMode)
                            reminderScheduler.scheduleReminder(nextRem, mode)
                        }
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
                                scheduledTimeZoneId = if (newSched != null) prefs.timeZoneId else target.scheduledTimeZoneId,
                                priority = newPriority,
                                listType = newList
                            )
                        )
                        if (newSched != null && newSched != target.scheduledAtUtc) {
                            repo.getRemindersForTask(target.id).forEach { rem ->
                                val offsetMs = (rem.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                                val nextTrigger = newSched - offsetMs
                                val updatedRem = rem.copy(
                                    triggerAtUtc = nextTrigger,
                                    scheduledTimeZoneId = prefs.timeZoneId,
                                    isActive = true,
                                    isFired = false
                                )
                                repo.updateReminder(updatedRem)
                                reminderScheduler.cancelReminder(updatedRem.id)
                                val mode = runCatching {
                                    com.example.core.data.prefs.ReminderAlertMode.valueOf(updatedRem.alertMode)
                                }.getOrDefault(prefs.reminderAlertMode)
                                reminderScheduler.scheduleReminder(updatedRem, mode)
                            }
                        }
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

        val effectiveDay = when {
            day != null -> day
            hour != null -> {
                val todayCandidate = JalaliCalendar.combineDayOffsetAndTime(nowUtc, 0, hour, minute, tzId)
                if (todayCandidate <= nowUtc + 60_000L) 1 else 0
            }
            else -> 0
        }

        val effectiveHour = if (hour != null) {
            hour
        } else {
            val nineAm = JalaliCalendar.combineDayOffsetAndTime(nowUtc, effectiveDay, 9, 0, tzId)
            if (effectiveDay == 0 && nineAm <= nowUtc + 15 * 60_000L) {
                val cal = Calendar.getInstance(TimeZone.getTimeZone(tzId)).apply {
                    timeInMillis = nowUtc + 60 * 60_000L
                }
                return cal.timeInMillis
            }
            9
        }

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
