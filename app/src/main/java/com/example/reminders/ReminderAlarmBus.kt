package com.example.reminders

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates live active reminder alarms between BroadcastReceiver, MainActivity foreground popup,
 * and lock-screen ReminderAlarmActivity so dismissing/completing from any surface stops sound everywhere.
 */
object ReminderAlarmBus {
    private val _triggeredReminderIds = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val triggeredReminderIds: SharedFlow<Long> = _triggeredReminderIds.asSharedFlow()

    private val _dismissedReminderIds = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    val dismissedReminderIds: SharedFlow<Long> = _dismissedReminderIds.asSharedFlow()

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    fun setAppForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun emitTriggered(reminderId: Long) {
        _triggeredReminderIds.tryEmit(reminderId)
    }

    fun emitDismissed(reminderId: Long) {
        _dismissedReminderIds.tryEmit(reminderId)
    }
}
