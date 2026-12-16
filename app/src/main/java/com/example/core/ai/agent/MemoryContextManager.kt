package com.example.core.ai.agent

import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.PendingAssistantActionEntity
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.repo.ZehnYarRepository
import kotlinx.coroutines.flow.first

data class AgentMemorySnapshot(
    val activeTasks: List<TaskEntity>,
    val activeReminders: List<ReminderEntity>,
    val recentNotes: List<NoteEntity>,
    val memoryFacts: List<MemoryFactEntity>,
    val recentChat: List<ChatMessageEntity>,
    val subStepsByTaskId: Map<Long, List<SubStepEntity>>,
    val activePendingAction: PendingAssistantActionEntity? = null
)

class MemoryContextManager(
    private val repo: ZehnYarRepository
) {
    var activeProposedPlan: ProposedTaskPlan? = null
        private set

    var activeClarification: ClarifyingPromptState? = null
        private set

    var activePendingAction: PendingAssistantActionEntity? = null
        private set

    var lastCreatedTaskIds: List<Long> = emptyList()
        private set

    var lastTurnState: AgentExecutionState = AgentExecutionState.RECEIVED
        private set

    fun setClarification(state: ClarifyingPromptState?) {
        activeClarification = state
        if (state != null) {
            activeProposedPlan = null
            lastTurnState = AgentExecutionState.NEEDS_MORE_INFO
        }
    }

    fun setProposedPlan(plan: ProposedTaskPlan?) {
        activeProposedPlan = plan
        if (plan != null) {
            activeClarification = null
            lastTurnState = AgentExecutionState.AWAITING_CONFIRMATION
        }
    }

    fun updateState(state: AgentExecutionState) {
        lastTurnState = state
    }

    fun clearPlanningState() {
        activeProposedPlan = null
        activeClarification = null
        lastCreatedTaskIds = emptyList()
    }

    suspend fun syncPendingActionFromDb(nowUtc: Long = System.currentTimeMillis()): PendingAssistantActionEntity? {
        activePendingAction = repo.getLatestActivePendingAction(nowUtc = nowUtc)
        return activePendingAction
    }

    suspend fun savePendingAction(action: PendingAssistantActionEntity) {
        repo.upsertPendingAssistantAction(action)
        activePendingAction = action
        lastTurnState = AgentExecutionState.NEEDS_MORE_INFO
    }

    suspend fun completePendingAction(actionId: String, status: String = "CONFIRMED") {
        repo.updatePendingAssistantActionStatus(actionId, status)
        if (activePendingAction?.actionId == actionId) {
            activePendingAction = null
        }
    }

    suspend fun cancelPendingAction() {
        repo.cancelActivePendingAssistantActions()
        activePendingAction = null
    }

    fun recordCreatedTasks(taskIds: List<Long>) {
        if (taskIds.isNotEmpty()) {
            lastCreatedTaskIds = taskIds
        }
    }

    suspend fun loadSnapshot(nowUtc: Long = System.currentTimeMillis()): AgentMemorySnapshot {
        val activeTasks = repo.getActiveTasksOnce()
        val activeReminders = repo.getPendingReminders()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(8)
        val subSteps = runCatching { repo.allSubSteps.first().groupBy { it.taskId } }
            .getOrDefault(emptyMap())
        val pending = repo.getLatestActivePendingAction(nowUtc = nowUtc)
        activePendingAction = pending
        return AgentMemorySnapshot(
            activeTasks = activeTasks,
            activeReminders = activeReminders,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat,
            subStepsByTaskId = subSteps,
            activePendingAction = pending
        )
    }
}
