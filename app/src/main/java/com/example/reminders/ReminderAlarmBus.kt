package com.example.reminders

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Coordinates live active reminder alarms between BroadcastReceiver, MainActivity foreground popup,
 * and lock-screen ReminderAlarmActivity so dismissing/completing from any surface stops sound everywhere
 * and simultaneous/background triggers are queued rather than dropped.
 */
object ReminderAlarmBus {
    private val _triggeredReminderIds = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    val triggeredReminderIds: SharedFlow<Long> = _triggeredReminderIds.asSharedFlow()

    private val _dismissedReminderIds = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    val dismissedReminderIds: SharedFlow<Long> = _dismissedReminderIds.asSharedFlow()

    private val _activeQueue = MutableStateFlow<List<Long>>(emptyList())
    val activeQueue: StateFlow<List<Long>> = _activeQueue.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    fun setAppForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun isForegroundNow(): Boolean = _isAppInForeground.value

    fun enqueueTriggered(reminderId: Long) {
        if (reminderId <= 0L) return
        _activeQueue.update { queue ->
            if (reminderId in queue) queue else queue + reminderId
        }
    }

    fun restoreFromRecentActiveIds(reminderIds: List<Long>) {
        if (reminderIds.isEmpty()) return
        _activeQueue.update { existing ->
            val merged = existing.toMutableList()
            reminderIds.forEach { id ->
                if (id > 0L && id !in merged) {
                    merged.add(id)
                }
            }
            merged
        }
    }

    fun acknowledgeDismissed(reminderId: Long) {
        _activeQueue.update { queue ->
            queue.filterNot { it == reminderId }
        }
    }

    fun clearQueue() {
        _activeQueue.value = emptyList()
    }

    fun emitTriggered(reminderId: Long) {
        if (reminderId <= 0L) return
        enqueueTriggered(reminderId)
        _triggeredReminderIds.tryEmit(reminderId)
    }

    fun emitDismissed(reminderId: Long) {
        acknowledgeDismissed(reminderId)
        _dismissedReminderIds.tryEmit(reminderId)
    }
}
