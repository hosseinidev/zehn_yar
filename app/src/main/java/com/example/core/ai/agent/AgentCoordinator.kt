package com.example.core.ai.agent

import com.example.core.ai.AiDiagnosticMetadata
import com.example.core.ai.AiDiagnosticsRecorder
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AiToolCall
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.PersianTextNormalizer
import com.example.core.ai.PersianTemporalResolver
import com.example.core.ai.RoutedAiResponse
import com.example.core.ai.TemporalResolutionResult
import com.example.core.ai.VoiceTurnException
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Coordinates the modular multi-agent pipeline:
 * IntentUnderstandingAgent -> TaskPlanningAgent / SchedulingAgent / ReminderAgent /
 * ConversationAgent -> ExecutionAndValidationLayer with explicit lifecycle tracking
 * and durable multi-turn PendingAssistantAction continuity (`P4-CONTEXT-01..04`).
 */
class AgentCoordinator(
    private val repo: ZehnYarRepository,
    private val aiRouter: AiProviderRouter,
    private val toolExecutor: AssistantToolExecutor,
    reminderScheduler: ReminderScheduler,
    plannerEngine: AdaptivePlannerEngine
) {
    val memory = MemoryContextManager(repo)
    private val intentAgent = IntentUnderstandingAgent()
    private val planningAgent = TaskPlanningAgent()
    private val conversationAgent = ConversationAgent(aiRouter)
    private val schedulingAgent = SchedulingAgent(repo, plannerEngine)
    private val reminderAgent = ReminderAgent(repo, reminderScheduler)
    private val temporalResolver = PersianTemporalResolver()
    private val executionLayer = ExecutionAndValidationLayer(
        repo = repo,
        toolExecutor = toolExecutor,
        schedulingAgent = schedulingAgent,
        reminderAgent = reminderAgent
    )

    suspend fun handleTextTurn(
        rawMessage: String,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): AgentTurnOutcome {
        memory.updateState(AgentExecutionState.RECEIVED)
        val pendingAction = memory.syncPendingActionFromDb(nowUtc)
        if (pendingAction != null && memory.activeProposedPlan == null && memory.activeClarification == null) {
            tryHandlePendingActionFollowUp(rawMessage, pendingAction, prefs, nowUtc)?.let { return it }
        }

        // Follow-up correction right after creating a task/reminder (e.g. "نه ساعت ۹", "منظورم ۸ شب بود")
        if (pendingAction == null && memory.lastCreatedTaskIds.isNotEmpty()) {
            tryHandleRecentCreationCorrection(rawMessage, prefs, nowUtc)?.let { return it }
        }

        // Guard: bare time without active context must NOT create a fake task ("8:15")
        val bareTemporal = temporalResolver.resolve(rawMessage, nowUtc, prefs.timeZoneId)
        if (pendingAction == null &&
            memory.activeProposedPlan == null &&
            memory.activeClarification == null &&
            temporalResolver.isPureTemporalFollowUp(rawMessage)
        ) {
            if (bareTemporal.invalidTimeToken != null) {
                memory.updateState(AgentExecutionState.FAILED)
                return AgentTurnOutcome(
                    state = AgentExecutionState.FAILED,
                    intent = UserIntentType.REMINDER_REQUEST,
                    replyFa = bareTemporal.clarificationNeededFa ?: "ساعت واردشده معتبر نیست.",
                    detailedStatus = AgentExecutionState.FAILED
                )
            }
            val draftAction = PendingAssistantActionEntity(
                actionId = "act_${UUID.randomUUID().toString().take(12)}",
                actionType = "CREATE_REMINDER",
                originalUserMessage = rawMessage.trim(),
                title = "",
                dayOffset = bareTemporal.dayOffset,
                parsedHour24 = bareTemporal.hour24,
                parsedMinute = bareTemporal.minute,
                durationMinutes = bareTemporal.durationMinutes,
                recurrenceRule = bareTemporal.recurrenceRule ?: "NONE",
                recurrenceInterval = bareTemporal.recurrenceInterval ?: 1,
                timeZoneId = prefs.timeZoneId,
                missingFieldsCsv = "title",
                clarificationQuestion = "ساعت گفته‌شده را متوجه شدم، اما نگفتی برای چه کاری یادآور تنظیم کنم؟",
                createdAtUtc = nowUtc,
                expiresAtUtc = nowUtc + 30 * 60_000L,
                executionStatus = "NEEDS_MORE_INFO"
            )
            memory.savePendingAction(draftAction)
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = draftAction.clarificationQuestion,
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
            )
        }

        val classification = intentAgent.classify(rawMessage, memory)
        memory.updateState(AgentExecutionState.ANALYZED)

        when (classification.intent) {
            UserIntentType.PLAN_DRAFT_REJECT -> {
                memory.clearPlanningState()
                memory.updateState(AgentExecutionState.CANCELLED)
                return AgentTurnOutcome(
                    state = AgentExecutionState.SUCCEEDED,
                    intent = classification.intent,
                    replyFa = "باشه، پیش‌نویس این برنامه لغو شد و چیزی در کارهایت ثبت نشد.",
                    actionSummary = "لغو پیش‌نویس برنامه",
                    detailedStatus = AgentExecutionState.CANCELLED
                )
            }

            UserIntentType.PLAN_DRAFT_CONFIRM -> {
                return confirmCurrentProposedPlan(prefs, nowUtc)
            }

            UserIntentType.PLAN_DRAFT_MODIFY -> {
                val currentPlan = memory.activeProposedPlan
                if (currentPlan != null) {
                    val updatedPlan = planningAgent.modifyDraftStep(
                        plan = currentPlan,
                        instruction = classification.normalizedText,
                        targetStepIndex = classification.targetStepIndex
                    )
                    memory.setProposedPlan(updatedPlan)
                    val stepNum = classification.targetStepIndex ?: 2.coerceAtMost(updatedPlan.steps.size)
                    val editedStep = updatedPlan.steps.firstOrNull { it.stepIndex == stepNum }
                    return AgentTurnOutcome(
                        state = AgentExecutionState.AWAITING_CONFIRMATION,
                        intent = UserIntentType.PLAN_DRAFT_MODIFY,
                        replyFa = "مرحله ${JalaliCalendar.toPersianDigits(stepNum.toString())} در پیش‌نویس به «${editedStep?.title.orEmpty()}» تغییر کرد (هیچ کار تکراری ثبت نشد). اگر مورد تأیید است «تأیید و ثبت نهایی» را بزن.",
                        actionSummary = "اصلاح مرحله $stepNum در پیش‌نویس",
                        proposedPlan = updatedPlan,
                        detailedStatus = AgentExecutionState.AWAITING_CONFIRMATION
                    )
                }
            }

            UserIntentType.COMPLEX_GOAL_OR_PROJECT -> {
                val activeClar = memory.activeClarification
                return when (val outcome = planningAgent.planOrClarify(rawMessage, activeClar)) {
                    is PlanningOutcome.AskClarification -> {
                        memory.setClarification(outcome.clarification)
                        AgentTurnOutcome(
                            state = AgentExecutionState.NEEDS_MORE_INFO,
                            intent = UserIntentType.COMPLEX_GOAL_OR_PROJECT,
                            replyFa = outcome.replyFa,
                            clarification = outcome.clarification,
                            detailedStatus = AgentExecutionState.NEEDS_MORE_INFO
                        )
                    }
                    is PlanningOutcome.DraftReady -> {
                        memory.setProposedPlan(outcome.plan)
                        AgentTurnOutcome(
                            state = AgentExecutionState.AWAITING_CONFIRMATION,
                            intent = UserIntentType.COMPLEX_GOAL_OR_PROJECT,
                            replyFa = outcome.replyFa,
                            proposedPlan = outcome.plan,
                            detailedStatus = AgentExecutionState.AWAITING_CONFIRMATION
                        )
                    }
                }
            }

            UserIntentType.PURE_CONVERSATION -> {
                val outcome = conversationAgent.respond(rawMessage, prefs)
                memory.updateState(outcome.state)
                return outcome
            }

            else -> Unit
        }

        // Standard task / reminder / note / query execution via AiRouter + ExecutionAndValidationLayer
        val turnEpoch = repo.currentMemoryEpoch()
        val routed = aiRouter.sendTurn(rawMessage, prefs)
        return processRoutedAiTurn(
            userPromptText = rawMessage,
            classification = classification,
            pass1Routed = routed,
            prefs = prefs,
            nowUtc = nowUtc,
            turnMemoryEpoch = turnEpoch
        )
    }

    suspend fun handleVoiceTurn(
        audioBytes: ByteArray,
        mimeType: String,
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): Pair<String, AgentTurnOutcome> {
        val turnEpoch = repo.currentMemoryEpoch()
        memory.updateState(AgentExecutionState.VOICE_CAPTURED)
        val routed = try {
            aiRouter.sendVoiceTurn(audioBytes, mimeType, prefs)
        } catch (vte: VoiceTurnException) {
            AiDiagnosticsRecorder.record(
                AiDiagnosticMetadata(
                    providerId = vte.providerId ?: prefs.activeProvider,
                    modelId = vte.modelId ?: prefs.firebaseModelId,
                    audioBytes = audioBytes.size,
                    mimeType = mimeType,
                    processingStage = "VOICE_PIPELINE",
                    errorCategory = vte.errorCategory
                )
            )
            throw vte
        }

        val transcript = routed.result.structured.transcribedUserTextFa
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: run {
                AiDiagnosticsRecorder.record(
                    AiDiagnosticMetadata(
                        providerId = routed.result.providerId,
                        modelId = routed.result.actualResponderModelId,
                        audioBytes = audioBytes.size,
                        mimeType = mimeType,
                        processingStage = "VOICE_TRANSCRIPTION",
                        errorCategory = AiErrorCategory.EMPTY_RESPONSE
                    )
                )
                throw VoiceTurnException(
                    message = "صدا دریافت شد اما متن قابل تشخیصی استخراج نشد؛ لطفاً دوباره صحبت کن یا متن را بنویس.",
                    errorCategory = AiErrorCategory.EMPTY_RESPONSE,
                    providerId = routed.result.providerId,
                    modelId = routed.result.actualResponderModelId
                )
            }

        memory.updateState(AgentExecutionState.TRANSCRIBED)
        val pendingAction = memory.syncPendingActionFromDb(nowUtc)
        if (pendingAction != null && memory.activeProposedPlan == null && memory.activeClarification == null) {
            tryHandlePendingActionFollowUp(transcript, pendingAction, prefs, nowUtc)?.let { followUpOutcome ->
                return transcript to followUpOutcome.copy(
                    providerName = "${routed.result.providerId.displayNameFa} (${routed.result.actualResponderModelId})",
                    requestedModelId = routed.result.requestedModelId,
                    actualResponderModelId = routed.result.actualResponderModelId,
                    failoverReasonFa = routed.result.failoverReasonFa
                )
            }
        }

        if (pendingAction == null && memory.lastCreatedTaskIds.isNotEmpty()) {
            tryHandleRecentCreationCorrection(transcript, prefs, nowUtc)?.let { correctionOutcome ->
                return transcript to correctionOutcome.copy(
                    providerName = "${routed.result.providerId.displayNameFa} (${routed.result.actualResponderModelId})",
                    requestedModelId = routed.result.requestedModelId,
                    actualResponderModelId = routed.result.actualResponderModelId,
                    failoverReasonFa = routed.result.failoverReasonFa
                )
            }
        }

        if (pendingAction == null &&
            memory.activeProposedPlan == null &&
            memory.activeClarification == null &&
            temporalResolver.isPureTemporalFollowUp(transcript)
        ) {
            val bareTemporal = temporalResolver.resolve(transcript, nowUtc, prefs.timeZoneId)
            val draftAction = PendingAssistantActionEntity(
                actionId = "act_${UUID.randomUUID().toString().take(12)}",
                actionType = "CREATE_REMINDER",
                originalUserMessage = transcript,
                dayOffset = bareTemporal.dayOffset,
                parsedHour24 = bareTemporal.hour24,
                parsedMinute = bareTemporal.minute,
                durationMinutes = bareTemporal.durationMinutes,
                timeZoneId = prefs.timeZoneId,
                missingFieldsCsv = "title",
                clarificationQuestion = "زمان را متوجه شدم، اما هنوز نگفتی برای چه کاری یادآور تنظیم کنم؟",
                createdAtUtc = nowUtc,
                expiresAtUtc = nowUtc + 30 * 60_000L,
                executionStatus = "NEEDS_MORE_INFO"
            )
            memory.savePendingAction(draftAction)
            return transcript to AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = draftAction.clarificationQuestion,
                providerName = "${routed.result.providerId.displayNameFa} (${routed.result.actualResponderModelId})",
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT,
                requestedModelId = routed.result.requestedModelId,
                actualResponderModelId = routed.result.actualResponderModelId,
                failoverReasonFa = routed.result.failoverReasonFa
            )
        }

        val classification = intentAgent.classify(transcript, memory)
        memory.updateState(AgentExecutionState.ANALYZED)

        // If user spoke a broad complex goal or plan draft command, route through specialized agents
        if (classification.intent in setOf(
                UserIntentType.COMPLEX_GOAL_OR_PROJECT,
                UserIntentType.PLAN_DRAFT_CONFIRM,
                UserIntentType.PLAN_DRAFT_MODIFY,
                UserIntentType.PLAN_DRAFT_REJECT
            )
        ) {
            return transcript to handleTextTurn(transcript, prefs, nowUtc)
        }

        return transcript to processRoutedAiTurn(
            userPromptText = transcript,
            classification = classification,
            pass1Routed = routed,
            prefs = prefs,
            nowUtc = nowUtc,
            turnMemoryEpoch = turnEpoch
        )
    }

    suspend fun confirmCurrentProposedPlan(
        prefs: UserPreferences,
        nowUtc: Long = System.currentTimeMillis()
    ): AgentTurnOutcome {
        val turnEpoch = repo.currentMemoryEpoch()
        val plan = memory.activeProposedPlan
            ?: return AgentTurnOutcome(
                state = AgentExecutionState.FAILED,
                intent = UserIntentType.PLAN_DRAFT_CONFIRM,
                replyFa = "پیش‌نویس فعالی برای ثبت وجود ندارد.",
                detailedStatus = AgentExecutionState.FAILED
            )

        memory.updateState(AgentExecutionState.EXECUTING)
        val verification = executionLayer.executeAndVerifyProposedPlan(
            plan = plan,
            prefs = prefs,
            nowUtc = nowUtc,
            expectedMemoryEpoch = turnEpoch
        )
        if (!verification.verified) {
            memory.updateState(AgentExecutionState.FAILED)
            return AgentTurnOutcome(
                state = AgentExecutionState.FAILED,
                intent = UserIntentType.PLAN_DRAFT_CONFIRM,
                replyFa = verification.verificationErrorFa ?: "ثبت برنامه در پایگاه‌داده تأیید نشد.",
                proposedPlan = plan,
                verification = verification,
                detailedStatus = AgentExecutionState.FAILED
            )
        }

        memory.recordCreatedTasks(verification.createdTaskIds)
        memory.clearPlanningState()
        memory.updateState(AgentExecutionState.SUCCEEDED)
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.PLAN_DRAFT_CONFIRM,
            replyFa = verification.summaryFa,
            actionSummary = verification.summaryFa,
            verification = verification,
            detailedStatus = AgentExecutionState.CONFIRMED
        )
    }

    fun rejectCurrentProposedPlan(): AgentTurnOutcome {
        memory.clearPlanningState()
        memory.updateState(AgentExecutionState.CANCELLED)
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.PLAN_DRAFT_REJECT,
            replyFa = "باشه، پیش‌نویس برنامه کنار گذاشته شد.",
            detailedStatus = AgentExecutionState.CANCELLED
        )
    }

    private suspend fun tryHandlePendingActionFollowUp(
        rawMessage: String,
        pending: PendingAssistantActionEntity,
        prefs: UserPreferences,
        nowUtc: Long
    ): AgentTurnOutcome? {
        val norm = PersianTextNormalizer.normalizeForSearch(rawMessage)
        if (isCancelFollowUpPhrase(norm)) {
            memory.cancelPendingAction()
            memory.updateState(AgentExecutionState.CANCELLED)
            val what = pending.title.takeIf { it.isNotBlank() }?.let { "«$it»" } ?: "معلق"
            return AgentTurnOutcome(
                state = AgentExecutionState.CANCELLED,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = "باشه، یادآور $what لغو شد و چیزی در کارهایت ثبت نشد.",
                actionSummary = "لغو اقدام معلق",
                detailedStatus = AgentExecutionState.CANCELLED
            )
        }

        // Case 1: Pending action had a pre-parsed time ("۸:۱۵") and was waiting for the task title
        if (pending.missingFieldsCsv == "title" && pending.parsedHour24 != null) {
            val temporalInMsg = temporalResolver.resolve(rawMessage, nowUtc, prefs.timeZoneId)
            if (temporalInMsg.invalidTimeToken != null) {
                return AgentTurnOutcome(
                    state = AgentExecutionState.NEEDS_MORE_INFO,
                    intent = UserIntentType.REMINDER_REQUEST,
                    replyFa = temporalInMsg.clarificationNeededFa ?: "ساعت معتبر نیست.",
                    detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
                )
            }
            val cleanedTitle = temporalResolver.stripTemporalAndFillerTokens(
                PersianTextNormalizer.normalizeForParsing(rawMessage)
            ).ifBlank { rawMessage.trim() }
            if (cleanedTitle.length >= 2 && !temporalResolver.isPureTemporalFollowUp(rawMessage)) {
                val mergedCall = AiToolCall(
                    toolName = "create_reminder",
                    title = cleanedTitle.take(48),
                    description = cleanedTitle,
                    dayOffset = temporalInMsg.dayOffset ?: pending.dayOffset,
                    hour24 = temporalInMsg.hour24 ?: pending.parsedHour24,
                    minute = temporalInMsg.minute ?: pending.parsedMinute,
                    estimatedMinutes = temporalInMsg.durationMinutes ?: pending.durationMinutes,
                    recurrenceRule = temporalInMsg.recurrenceRule ?: pending.recurrenceRule,
                    recurrenceInterval = temporalInMsg.recurrenceInterval ?: pending.recurrenceInterval
                )
                return executeResolvedPendingAction(pending, mergedCall, prefs, nowUtc)
            }
            return null
        }

        // Case 2: Pending action had a task/reminder title and was waiting for clock hour/time/task link
        val temporal = temporalResolver.resolve(rawMessage, nowUtc, prefs.timeZoneId)
        if (temporal.invalidTimeToken != null) {
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = temporal.clarificationNeededFa ?: "زمان واردشده معتبر نیست؛ لطفاً ساعت صحیح را بگو.",
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
            )
        }

        val stripped = temporalResolver.stripTemporalAndFillerTokens(PersianTextNormalizer.normalizeForParsing(rawMessage))
            .replace("گفتم", "")
            .replace("ساعتش", "")
            .replace("زمانش", "")
            .replace("تغییرش بده", "")
            .trim()
        val isPreviousTaskRef = listOf("همون کار قبلی", "کار قبلی", "همون کار", "برای همون")
            .any { it in norm }
        val isTimeFollowUp = (temporal.hour24 != null || temporal.dayOffset != null || temporal.isRelativeDelta) &&
            stripped.length <= 6

        if (isPreviousTaskRef && temporal.hour24 == null) {
            val prevTask = memory.lastCreatedTaskIds.lastOrNull()?.let { repo.getTaskById(it) }
                ?: repo.getActiveTasksOnce().firstOrNull()
            if (prevTask != null) {
                val prevTimeParts = prevTask.scheduledAtUtc?.let {
                    JalaliCalendar.getLocalTimeParts(it, prefs.timeZoneId)
                }
                if (prevTimeParts != null && prevTask.scheduledAtUtc != null && prevTask.scheduledAtUtc > nowUtc + 30_000L) {
                    val todayDay = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId).toEpochDay()
                    val taskDay = JalaliCalendar.fromUtcMillis(prevTask.scheduledAtUtc, prefs.timeZoneId).toEpochDay()
                    val mergedCall = AiToolCall(
                        toolName = "create_reminder",
                        title = pending.title.ifBlank { prevTask.title },
                        description = pending.description.ifBlank { prevTask.description },
                        targetTaskId = prevTask.id,
                        dayOffset = pending.dayOffset ?: (taskDay - todayDay).toInt(),
                        hour24 = prevTimeParts.first,
                        minute = prevTimeParts.second
                    )
                    return executeResolvedPendingAction(pending, mergedCall, prefs, nowUtc)
                }
                val updatedPending = pending.copy(
                    targetTaskId = prevTask.id,
                    title = pending.title.ifBlank { prevTask.title }
                )
                memory.savePendingAction(updatedPending)
                return AgentTurnOutcome(
                    state = AgentExecutionState.NEEDS_MORE_INFO,
                    intent = UserIntentType.REMINDER_REQUEST,
                    replyFa = "باشه، به «${updatedPending.title}» مرتبط می‌کنم؛ فقط بگو چه ساعتی زنگ بزند؟",
                    detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
                )
            }
        }

        if (!isTimeFollowUp) return null

        // Resolve period disambiguation if pending already captured an hour (e.g. "۸:۱۵" then user says "شب")
        val resolvedHour = when {
            temporal.isExplicitPeriodOnly && pending.parsedHour24 != null -> {
                adjustHourForPeriod(pending.parsedHour24, norm)
            }
            temporal.hour24 != null -> temporal.hour24
            else -> pending.parsedHour24
        }
        val resolvedMinute = when {
            temporal.isExplicitPeriodOnly && pending.parsedMinute != null -> pending.parsedMinute
            temporal.hour24 != null -> temporal.minute ?: 0
            else -> pending.parsedMinute
        }
        val resolvedDayOffset = temporal.dayOffset ?: pending.dayOffset

        if (resolvedHour == null) {
            val updated = pending.copy(
                dayOffset = resolvedDayOffset,
                clarificationQuestion = "لطفاً ساعت دقیق یادآوری برای «${pending.title}» را بگو (مثلاً ۸:۱۵ یا ۲۰:۳۰)."
            )
            memory.savePendingAction(updated)
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = updated.clarificationQuestion,
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
            )
        }

        val mergedCall = AiToolCall(
            toolName = "create_reminder",
            title = pending.title.ifBlank { "یادآوری" },
            description = pending.description.takeIf { it.isNotBlank() },
            targetTaskId = pending.targetTaskId,
            dayOffset = resolvedDayOffset,
            hour24 = resolvedHour,
            minute = resolvedMinute,
            estimatedMinutes = temporal.durationMinutes ?: pending.durationMinutes,
            recurrenceRule = temporal.recurrenceRule ?: pending.recurrenceRule,
            recurrenceInterval = temporal.recurrenceInterval ?: pending.recurrenceInterval
        )
        return executeResolvedPendingAction(pending, mergedCall, prefs, nowUtc)
    }

    private suspend fun executeResolvedPendingAction(
        pending: PendingAssistantActionEntity,
        mergedCall: AiToolCall,
        prefs: UserPreferences,
        nowUtc: Long
    ): AgentTurnOutcome {
        memory.updateState(AgentExecutionState.EXECUTING)
        val turnEpoch = repo.currentMemoryEpoch()
        val (report, verification) = executionLayer.executeAndVerifyTools(
            toolCalls = listOf(mergedCall),
            prefs = prefs,
            nowUtc = nowUtc,
            expectedMemoryEpoch = turnEpoch
        )
        if (!verification.verified || report.executedSummariesFa.isEmpty()) {
            memory.updateState(AgentExecutionState.FAILED)
            return AgentTurnOutcome(
                state = AgentExecutionState.FAILED,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = verification.verificationErrorFa ?: "ثبت یادآوری تکمیل‌شدنی نبود؛ لطفاً زمان را دوباره مشخص کن.",
                verification = verification,
                detailedStatus = AgentExecutionState.FAILED
            )
        }

        memory.completePendingAction(pending.actionId, "CONFIRMED")
        memory.recordCreatedTasks(verification.createdTaskIds)
        memory.updateState(AgentExecutionState.SUCCEEDED)
        val summary = report.executedSummariesFa.joinToString(" • ")
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.REMINDER_REQUEST,
            replyFa = "تنظیم شد! $summary",
            actionSummary = summary,
            verification = verification,
            detailedStatus = verification.executionStatus
        )
    }

    private suspend fun tryHandleRecentCreationCorrection(
        rawMessage: String,
        prefs: UserPreferences,
        nowUtc: Long
    ): AgentTurnOutcome? {
        val norm = PersianTextNormalizer.normalizeForSearch(rawMessage)
        val looksLikeCorrection = listOf("نه ", "منظورم", "عوض کن به", "تغییر بده به", "بذار ساعت", "ساعتش")
            .any { it in norm } || (temporalResolver.isPureTemporalFollowUp(rawMessage) && norm.length <= 24)
        if (!looksLikeCorrection) return null

        val lastTaskId = memory.lastCreatedTaskIds.lastOrNull() ?: return null
        val targetTask = repo.getTaskById(lastTaskId) ?: return null
        val temporal = temporalResolver.resolve(rawMessage, nowUtc, prefs.timeZoneId)
        if (temporal.invalidTimeToken != null) {
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.TASK_MODIFICATION,
                replyFa = temporal.clarificationNeededFa ?: "ساعت گفته‌شده معتبر نیست.",
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT
            )
        }

        val currentParts = targetTask.scheduledAtUtc?.let {
            JalaliCalendar.getLocalTimeParts(it, prefs.timeZoneId)
        }
        val finalHour = when {
            temporal.isExplicitPeriodOnly && currentParts != null -> adjustHourForPeriod(currentParts.first, norm)
            temporal.hour24 != null -> temporal.hour24
            else -> currentParts?.first
        } ?: return null
        val finalMinute = when {
            temporal.isExplicitPeriodOnly && currentParts != null -> currentParts.second
            temporal.hour24 != null -> temporal.minute ?: 0
            else -> currentParts?.second ?: 0
        }
        val existingDayOffset = targetTask.scheduledAtUtc?.let { sched ->
            val todayEpoch = JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId).toEpochDay()
            val targetEpoch = JalaliCalendar.fromUtcMillis(sched, prefs.timeZoneId).toEpochDay()
            (targetEpoch - todayEpoch).toInt()
        }

        val updateCall = AiToolCall(
            toolName = "update_task",
            targetTaskId = targetTask.id,
            dayOffset = temporal.dayOffset ?: existingDayOffset,
            hour24 = finalHour,
            minute = finalMinute
        )
        memory.updateState(AgentExecutionState.EXECUTING)
        val (report, verification) = executionLayer.executeAndVerifyTools(
            toolCalls = listOf(updateCall),
            prefs = prefs,
            nowUtc = nowUtc
        )
        if (!verification.verified || report.executedSummariesFa.isEmpty()) {
            return AgentTurnOutcome(
                state = AgentExecutionState.FAILED,
                intent = UserIntentType.TASK_MODIFICATION,
                replyFa = verification.verificationErrorFa ?: "امکان اصلاح زمان وجود نداشت.",
                verification = verification,
                detailedStatus = AgentExecutionState.FAILED
            )
        }
        val reloaded = repo.getTaskById(targetTask.id)
        val formattedWhen = reloaded?.scheduledAtUtc?.let {
            JalaliCalendar.formatRelativeDateTimeFa(it, nowUtc, prefs.timeZoneId, prefs.usePersianDigits)
        } ?: "زمان جدید"
        memory.updateState(AgentExecutionState.SUCCEEDED)
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.TASK_MODIFICATION,
            replyFa = "اصلاح شد! زمان «${targetTask.title}» و یادآور مرتبط به $formattedWhen تغییر کرد.",
            actionSummary = "اصلاح زمان «${targetTask.title}»",
            verification = verification,
            detailedStatus = verification.executionStatus
        )
    }

    private fun adjustHourForPeriod(baseHour24: Int, normPeriod: String): Int {
        val h12 = if (baseHour24 > 12) baseHour24 - 12 else baseHour24
        return when {
            "شب" in normPeriod || "عصر" in normPeriod || "بعدازظهر" in normPeriod -> {
                if (h12 == 12) 0 else (h12 + 12).coerceIn(0, 23)
            }
            "ظهر" in normPeriod -> if (h12 in 1..11) h12 + 12 else 12
            "صبح" in normPeriod || "بامداد" in normPeriod -> if (h12 == 12) 0 else h12
            else -> baseHour24
        }
    }

    private fun isCancelFollowUpPhrase(norm: String): Boolean {
        val trimmed = norm.trim('؟', '?', '!', '.', '،', ' ')
        return trimmed in setOf("بیخیال", "بی خیال", "لغو", "لغوش کن", "کنسل", "انصراف", "نمیخوام", "نمی خوام") ||
            listOf("لغوش کن", "بیخیال شو", "بی خیال شو", "کنسل کن").any { it in trimmed }
    }

    private suspend fun processRoutedAiTurn(
        userPromptText: String,
        classification: IntentClassification,
        pass1Routed: RoutedAiResponse,
        prefs: UserPreferences,
        nowUtc: Long,
        turnMemoryEpoch: Long = repo.currentMemoryEpoch()
    ): AgentTurnOutcome {
        memory.updateState(AgentExecutionState.EXECUTING)
        val readTools = setOf("search_tasks", "search_notes", "search_user_memory", "get_overdue_tasks")
        val pass1Result = pass1Routed.result
        val pass1Structured = pass1Result.structured

        // Reconcile untimed reminder requests (single create_reminder, paired create_task+create_reminder, or REMINDER_REQUEST without clock hour) into durable PendingAssistantActionEntity (`P4-CONTEXT-01`)
        val writeTools = pass1Structured.toolCalls.filter {
            it.toolName in setOf("create_task", "create_reminder")
        }
        val reconciledWriteTools = writeTools.map { call ->
            temporalResolver.reconcileToolCallWithUserText(
                call = call,
                userClauseText = userPromptText,
                nowUtc = nowUtc,
                tzId = prefs.timeZoneId
            )
        }
        val hasAnyMissingTimeReminderCall = reconciledWriteTools.any {
            it.toolName == "create_reminder" && it.hour24 == null
        } || (classification.intent == UserIntentType.REMINDER_REQUEST &&
            reconciledWriteTools.isNotEmpty() &&
            reconciledWriteTools.all { it.hour24 == null })
        val allWriteCallsUntimedAndSameIntent = reconciledWriteTools.isNotEmpty() &&
            reconciledWriteTools.all { it.hour24 == null } &&
            hasAnyMissingTimeReminderCall

        if (allWriteCallsUntimedAndSameIntent) {
            val primaryCall = reconciledWriteTools.firstOrNull { it.toolName == "create_reminder" }
                ?: reconciledWriteTools.first()
            val cleanTitle = cleanDraftTitle(primaryCall.title.orEmpty().ifBlank { userPromptText })
            val dayPrefix = when (primaryCall.dayOffset) {
                0 -> "امروز "
                1 -> "فردا "
                2 -> "پس‌فردا "
                else -> ""
            }
            val question = "متوجه شدم می‌خواهی «$cleanTitle» را یادآوری کنم؛ ${dayPrefix}چه ساعتی بهت یادآوری کنم؟"
            val pendingEntity = PendingAssistantActionEntity(
                actionId = "act_${UUID.randomUUID().toString().take(12)}",
                actionType = "CREATE_REMINDER",
                originalUserMessage = userPromptText,
                title = cleanTitle,
                description = primaryCall.description.orEmpty(),
                dayOffset = primaryCall.dayOffset,
                durationMinutes = primaryCall.estimatedMinutes,
                recurrenceRule = primaryCall.recurrenceRule ?: "NONE",
                recurrenceInterval = primaryCall.recurrenceInterval ?: 1,
                timeZoneId = prefs.timeZoneId,
                missingFieldsCsv = "hour24",
                clarificationQuestion = question,
                createdAtUtc = nowUtc,
                expiresAtUtc = nowUtc + 30 * 60_000L,
                executionStatus = "NEEDS_MORE_INFO"
            )
            memory.savePendingAction(pendingEntity)
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = question,
                providerName = "${pass1Result.providerId.displayNameFa} (${pass1Result.actualResponderModelId})",
                isOfflineFallback = pass1Result.providerId == AiProviderId.OFFLINE_NLP,
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT,
                requestedModelId = pass1Result.requestedModelId,
                actualResponderModelId = pass1Result.actualResponderModelId,
                failoverReasonFa = pass1Result.failoverReasonFa
            )
        }

        val (execReport1, verification1) = executionLayer.executeAndVerifyTools(
            toolCalls = pass1Structured.toolCalls,
            prefs = prefs,
            nowUtc = nowUtc,
            expectedMemoryEpoch = turnMemoryEpoch,
            userPromptText = userPromptText,
            userIntent = classification.intent
        )

        var finalResult = pass1Result
        var finalStructured = pass1Structured
        var failoverNote = pass1Routed.failoverNotesFa
        val allExecuted = execReport1.executedSummariesFa.toMutableList()
        var finalFindings = execReport1.dynamicFindingsFa
        var finalPending: PendingConfirmationAction? = execReport1.pendingConfirmation
        var finalVerification = verification1
        val pendingMissingReminders = execReport1.pendingMissingTimeReminders.toMutableList()

        // Multi-step cloud read-then-synthesize loop (skip slow pass-2 if all read tools returned 0 matches)
        val allObservationsEmpty = execReport1.observationsForAiFa
            .lines()
            .filter { it.isNotBlank() }
            .all { ": 0 " in it }
        val shouldSkipRedundantPass2 = allObservationsEmpty && execReport1.dynamicFindingsFa.isNotEmpty()
        if (execReport1.hadReadToolCalls &&
            execReport1.observationsForAiFa.isNotBlank() &&
            !shouldSkipRedundantPass2 &&
            pass1Result.providerId != AiProviderId.OFFLINE_NLP
        ) {
            val pass2Routed = try {
                aiRouter.sendTurn(
                    userMessage = userPromptText,
                    prefs = prefs,
                    agentObservations = execReport1.observationsForAiFa
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }

            if (turnMemoryEpoch != repo.currentMemoryEpoch()) {
                throw CancellationException("Conversation cleared during AI execution")
            }

            if (pass2Routed != null && pass2Routed.result.providerId != AiProviderId.OFFLINE_NLP) {
                val followUpCalls = pass2Routed.result.structured.toolCalls.filter { it.toolName !in readTools }
                val (execReport2, verification2) = executionLayer.executeAndVerifyTools(
                    toolCalls = followUpCalls,
                    prefs = prefs,
                    nowUtc = nowUtc,
                    expectedMemoryEpoch = turnMemoryEpoch,
                    userPromptText = userPromptText,
                    userIntent = classification.intent
                )
                allExecuted.addAll(execReport2.executedSummariesFa)
                pendingMissingReminders.addAll(execReport2.pendingMissingTimeReminders)
                if (execReport2.dynamicFindingsFa.isNotEmpty()) {
                    finalFindings = execReport2.dynamicFindingsFa
                }
                if (execReport2.pendingConfirmation != null) {
                    finalPending = execReport2.pendingConfirmation
                }
                finalVerification = verification2
                finalResult = pass2Routed.result
                finalStructured = pass2Routed.result.structured
                if (!pass2Routed.failoverNotesFa.isNullOrBlank()) {
                    failoverNote = pass2Routed.failoverNotesFa
                }
                if (finalStructured.assistantReplyFa.length > 20 && followUpCalls.isEmpty()) {
                    finalFindings = emptyList()
                }
            }
        }

        if (turnMemoryEpoch != repo.currentMemoryEpoch()) {
            throw CancellationException("Conversation cleared before committing turn state")
        }

        memory.recordCreatedTasks(finalVerification.createdTaskIds)

        val missingReminderDraft = pendingMissingReminders.firstOrNull()
        val blockedMissingReminderTime = !finalVerification.verified &&
            (finalVerification.executionStatus == AgentExecutionState.AWAITING_MISSING_SLOT ||
                missingReminderDraft != null)
        if (blockedMissingReminderTime) {
            val draftTitle = missingReminderDraft?.title?.ifBlank { null }
                ?: cleanDraftTitle(userPromptText)
            val dayPrefix = when (missingReminderDraft?.dayOffset) {
                0 -> "امروز "
                1 -> "فردا "
                2 -> "پس‌فردا "
                else -> ""
            }
            val askQuestion = "متوجه شدم می‌خواهی «$draftTitle» را یادآوری کنم؛ ${dayPrefix}چه ساعتی بهت یادآوری کنم؟"
            val pendingEntity = PendingAssistantActionEntity(
                actionId = "act_${UUID.randomUUID().toString().take(12)}",
                actionType = "CREATE_REMINDER",
                originalUserMessage = userPromptText,
                title = draftTitle,
                description = missingReminderDraft?.description.orEmpty(),
                targetTaskId = missingReminderDraft?.targetTaskId ?: finalVerification.createdTaskIds.firstOrNull(),
                dayOffset = missingReminderDraft?.dayOffset,
                durationMinutes = missingReminderDraft?.durationMinutes,
                recurrenceRule = missingReminderDraft?.recurrenceRule ?: "NONE",
                recurrenceInterval = missingReminderDraft?.recurrenceInterval ?: 1,
                timeZoneId = prefs.timeZoneId,
                missingFieldsCsv = "hour24",
                clarificationQuestion = askQuestion,
                createdAtUtc = nowUtc,
                expiresAtUtc = nowUtc + 30 * 60_000L,
                executionStatus = "NEEDS_MORE_INFO"
            )
            memory.savePendingAction(pendingEntity)
            val prefixSummary = if (allExecuted.isNotEmpty()) {
                allExecuted.distinct().joinToString(" • ") + "\n\n"
            } else ""
            return AgentTurnOutcome(
                state = AgentExecutionState.NEEDS_MORE_INFO,
                intent = UserIntentType.REMINDER_REQUEST,
                replyFa = prefixSummary + askQuestion,
                actionSummary = allExecuted.distinct().joinToString(" • "),
                providerName = "${finalResult.providerId.displayNameFa} (${finalResult.actualResponderModelId})",
                isOfflineFallback = finalResult.providerId == AiProviderId.OFFLINE_NLP,
                verification = finalVerification,
                detailedStatus = AgentExecutionState.AWAITING_MISSING_SLOT,
                requestedModelId = finalResult.requestedModelId,
                actualResponderModelId = finalResult.actualResponderModelId,
                failoverReasonFa = finalResult.failoverReasonFa ?: failoverNote
            )
        }

        val needsMoreInfo = allExecuted.isEmpty() && !finalStructured.followUpQuestionFa.isNullOrBlank()
        val failedWithoutExecution = !finalVerification.verified && allExecuted.isEmpty() && finalPending == null
        val finalState = when {
            failedWithoutExecution -> AgentExecutionState.FAILED
            needsMoreInfo -> AgentExecutionState.NEEDS_MORE_INFO
            else -> AgentExecutionState.SUCCEEDED
        }
        memory.updateState(finalState)

        val fullReply = buildString {
            if (failedWithoutExecution) {
                val honestMessage = finalFindings.distinct().joinToString("\n").ifBlank {
                    finalVerification.verificationErrorFa ?: "عملیات درخواستی انجام نشد."
                }
                append(honestMessage)
            } else {
                append(finalStructured.assistantReplyFa)
                if (finalFindings.isNotEmpty()) {
                    append("\n\n")
                    append(finalFindings.joinToString("\n"))
                }
                val partialErr = finalVerification.verificationErrorFa
                if (!partialErr.isNullOrBlank() && finalFindings.none { partialErr in it }) {
                    append("\n\n")
                    append(partialErr)
                }
            }
            if (!finalStructured.followUpQuestionFa.isNullOrBlank()) {
                append("\n\n")
                append(finalStructured.followUpQuestionFa)
            }
            if (!failoverNote.isNullOrBlank()) {
                append("\n\n")
                append("($failoverNote)")
            }
        }

        return AgentTurnOutcome(
            state = finalState,
            intent = classification.intent,
            replyFa = fullReply,
            actionSummary = allExecuted.distinct().joinToString(" • "),
            providerName = "${finalResult.providerId.displayNameFa} (${finalResult.actualResponderModelId})",
            isOfflineFallback = finalResult.providerId == AiProviderId.OFFLINE_NLP,
            pendingDeletion = finalPending,
            verification = finalVerification,
            detailedStatus = if (finalState == AgentExecutionState.SUCCEEDED) {
                finalVerification.executionStatus
            } else {
                finalState
            },
            requestedModelId = finalResult.requestedModelId,
            actualResponderModelId = finalResult.actualResponderModelId,
            failoverReasonFa = finalResult.failoverReasonFa ?: failoverNote
        )
    }

    private fun cleanDraftTitle(raw: String): String {
        var out = " $raw "
        listOf(" یادم بنداز که ", " یادم بنداز ", " یادآوری کن ", " فراموش نکنم ", " یادم نره ").forEach {
            out = out.replace(it, " ")
        }
        return out.replace(Regex("\\s+"), " ").trim().take(48)
    }

    /** Direct read-only evaluation helper for automated QA/eval benchmarks */
    fun getValidationLayerForTest(): ExecutionAndValidationLayer = executionLayer
}
