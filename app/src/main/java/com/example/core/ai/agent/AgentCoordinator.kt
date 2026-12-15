package com.example.core.ai.agent

import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.RoutedAiResponse
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import kotlinx.coroutines.CancellationException

/**
 * Coordinates the modular multi-agent pipeline:
 * IntentUnderstandingAgent -> TaskPlanningAgent / SchedulingAgent / ReminderAgent /
 * ConversationAgent -> ExecutionAndValidationLayer with explicit lifecycle tracking.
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
        val classification = intentAgent.classify(rawMessage, memory)
        memory.updateState(AgentExecutionState.ANALYZED)

        when (classification.intent) {
            UserIntentType.PLAN_DRAFT_REJECT -> {
                memory.clearPlanningState()
                memory.updateState(AgentExecutionState.SUCCEEDED)
                return AgentTurnOutcome(
                    state = AgentExecutionState.SUCCEEDED,
                    intent = classification.intent,
                    replyFa = "باشه، پیش‌نویس این برنامه لغو شد و چیزی در کارهایت ثبت نشد.",
                    actionSummary = "لغو پیش‌نویس برنامه"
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
                        proposedPlan = updatedPlan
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
                            clarification = outcome.clarification
                        )
                    }
                    is PlanningOutcome.DraftReady -> {
                        memory.setProposedPlan(outcome.plan)
                        AgentTurnOutcome(
                            state = AgentExecutionState.AWAITING_CONFIRMATION,
                            intent = UserIntentType.COMPLEX_GOAL_OR_PROJECT,
                            replyFa = outcome.replyFa,
                            proposedPlan = outcome.plan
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
        memory.updateState(AgentExecutionState.RECEIVED)
        val routed = aiRouter.sendVoiceTurn(audioBytes, mimeType, prefs)
        val transcript = routed.result.structured.transcribedUserTextFa
            ?.takeIf { it.isNotBlank() }
            ?: "پیام صوتی ارسال‌شده"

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
                replyFa = "پیش‌نویس فعالی برای ثبت وجود ندارد."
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
                verification = verification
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
            verification = verification
        )
    }

    fun rejectCurrentProposedPlan(): AgentTurnOutcome {
        memory.clearPlanningState()
        memory.updateState(AgentExecutionState.SUCCEEDED)
        return AgentTurnOutcome(
            state = AgentExecutionState.SUCCEEDED,
            intent = UserIntentType.PLAN_DRAFT_REJECT,
            replyFa = "باشه، پیش‌نویس برنامه کنار گذاشته شد."
        )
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

        val (execReport1, verification1) = executionLayer.executeAndVerifyTools(
            toolCalls = pass1Structured.toolCalls,
            prefs = prefs,
            nowUtc = nowUtc,
            expectedMemoryEpoch = turnMemoryEpoch
        )

        var finalResult = pass1Result
        var finalStructured = pass1Structured
        var failoverNote = pass1Routed.failoverNotesFa
        val allExecuted = execReport1.executedSummariesFa.toMutableList()
        var finalFindings = execReport1.dynamicFindingsFa
        var finalPending: PendingConfirmationAction? = execReport1.pendingConfirmation
        var finalVerification = verification1

        // Multi-step cloud read-then-synthesize loop
        if (execReport1.hadReadToolCalls &&
            execReport1.observationsForAiFa.isNotBlank() &&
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
                    expectedMemoryEpoch = turnMemoryEpoch
                )
                allExecuted.addAll(execReport2.executedSummariesFa)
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
            providerName = "${finalResult.providerId.displayNameFa} (${finalResult.modelId})",
            isOfflineFallback = finalResult.providerId == AiProviderId.OFFLINE_NLP,
            pendingDeletion = finalPending,
            verification = finalVerification
        )
    }

    /** Direct read-only evaluation helper for automated QA/eval benchmarks */
    fun getValidationLayerForTest(): ExecutionAndValidationLayer = executionLayer
}
