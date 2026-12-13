package com.example.core.ai.agent

import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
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
    val subStepsByTaskId: Map<Long, List<SubStepEntity>>
)

class MemoryContextManager(
    private val repo: ZehnYarRepository
) {
    var activeProposedPlan: ProposedTaskPlan? = null
        private set

    var activeClarification: ClarifyingPromptState? = null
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

    fun recordCreatedTasks(taskIds: List<Long>) {
        if (taskIds.isNotEmpty()) {
            lastCreatedTaskIds = taskIds
        }
    }

    suspend fun loadSnapshot(): AgentMemorySnapshot {
        val activeTasks = repo.getActiveTasksOnce()
        val activeReminders = repo.getPendingReminders()
        val recentNotes = repo.searchNotes("")
        val memoryFacts = repo.getTopMemoryFacts()
        val recentChat = repo.getRecentChatMessages(8)
        val subSteps = runCatching { repo.allSubSteps.first().groupBy { it.taskId } }
            .getOrDefault(emptyMap())
        return AgentMemorySnapshot(
            activeTasks = activeTasks,
            activeReminders = activeReminders,
            recentNotes = recentNotes,
            memoryFacts = memoryFacts,
            recentChat = recentChat,
            subStepsByTaskId = subSteps
        )
    }
}
