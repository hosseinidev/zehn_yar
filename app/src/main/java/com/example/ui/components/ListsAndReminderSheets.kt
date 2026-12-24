package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AlarmAdd
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import com.example.ui.theme.LiquidGlassCard
import com.example.ui.theme.liquidGlassSheetContainerColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderEditorSheet(
    prefs: UserPreferences,
    initialDraft: ReminderDraft = ReminderDraft(),
    tasks: List<TaskEntity> = emptyList(),
    selectedTaskId: Long? = null,
    taskScheduledUtc: Long? = null,
    onDismiss: () -> Unit,
    onSave: (draft: ReminderDraft, linkedTaskId: Long?) -> Unit,
    autoDismissOnSave: Boolean = true
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = liquidGlassSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        ReminderEditorScaffoldContent(
            prefs = prefs,
            initialDraft = initialDraft,
            tasks = tasks,
            selectedTaskId = selectedTaskId,
            taskScheduledUtc = taskScheduledUtc,
            onDismiss = onDismiss,
            onSave = onSave,
            autoDismissOnSave = autoDismissOnSave,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        )
    }
}

@Composable
fun ReminderEditorDialog(
    prefs: UserPreferences,
    initialDraft: ReminderDraft = ReminderDraft(),
    tasks: List<TaskEntity> = emptyList(),
    selectedTaskId: Long? = null,
    taskScheduledUtc: Long? = null,
    onDismiss: () -> Unit,
    onSave: (draft: ReminderDraft, linkedTaskId: Long?) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LiquidGlassCard(
            elevated = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .imePadding()
        ) {
            ReminderEditorScaffoldContent(
                prefs = prefs,
                initialDraft = initialDraft,
                tasks = tasks,
                selectedTaskId = selectedTaskId,
                taskScheduledUtc = taskScheduledUtc,
                onDismiss = onDismiss,
                onSave = onSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderEditorScaffoldContent(
    prefs: UserPreferences,
    initialDraft: ReminderDraft,
    tasks: List<TaskEntity>,
    selectedTaskId: Long?,
    taskScheduledUtc: Long?,
    onDismiss: () -> Unit,
    onSave: (draft: ReminderDraft, linkedTaskId: Long?) -> Unit,
    modifier: Modifier = Modifier,
    autoDismissOnSave: Boolean = true
) {
    val tzId = prefs.timeZoneId
    val now = remember { System.currentTimeMillis() }

    var title by remember { mutableStateOf(initialDraft.title) }
    var message by remember { mutableStateOf(initialDraft.message.ifBlank { prefs.customReminderMessage }) }
    var linkedTaskId by remember { mutableStateOf(selectedTaskId) }
    var priority by remember { mutableStateOf(initialDraft.priority) }
    var alertMode by remember { mutableStateOf(initialDraft.alertMode) }
    var isImportant by remember { mutableStateOf(initialDraft.isImportant) }
    var repeatRule by remember { mutableStateOf(initialDraft.repeatRule) }
    var repeatInterval by remember { mutableIntStateOf(initialDraft.repeatInterval.coerceAtLeast(1)) }
    var offsetMinutes by remember { mutableStateOf(initialDraft.offsetMinutesBeforeTask) }
    var isActive by remember { mutableStateOf(initialDraft.isActive) }

    val initTrigger = if (initialDraft.triggerAtUtc > 0L) initialDraft.triggerAtUtc else now + 30 * 60_000L
    val initJalali = remember(initTrigger, tzId) { JalaliCalendar.fromUtcMillis(initTrigger, tzId) }
    val initTime = remember(initTrigger, tzId) { JalaliCalendar.getLocalTimeParts(initTrigger, tzId) }

    var pickedYear by remember { mutableIntStateOf(initJalali.year) }
    var pickedMonth by remember { mutableIntStateOf(initJalali.month) }
    var pickedDay by remember { mutableIntStateOf(initJalali.day) }
    var pickedHour by remember { mutableIntStateOf(initTime.first) }
    var pickedMinute by remember { mutableIntStateOf(initTime.second) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    fun currentTriggerUtc(): Long {
        val selectedTaskUtc = taskScheduledUtc
            ?: tasks.firstOrNull { it.id == linkedTaskId }?.scheduledAtUtc
        if (offsetMinutes != null && selectedTaskUtc != null) {
            return (selectedTaskUtc - offsetMinutes!! * 60_000L).coerceAtLeast(now + 10_000L)
        }
        return JalaliCalendar.jalaliDateToUtcMillis(pickedYear, pickedMonth, pickedDay, pickedHour, pickedMinute, tzId)
    }

    if (showDatePicker) {
        LiquidJalaliDatePickerDialog(
            initialUtcMillis = currentTriggerUtc(),
            timeZoneId = tzId,
            usePersianDigits = prefs.usePersianDigits,
            onDismiss = { showDatePicker = false },
            onDateSelected = { y, m, d ->
                offsetMinutes = null
                pickedYear = y
                pickedMonth = m
                pickedDay = d
            }
        )
    }

    if (showTimePicker) {
        LiquidTimePickerDialog(
            initialHour24 = pickedHour,
            initialMinute = pickedMinute,
            usePersianDigits = prefs.usePersianDigits,
            onDismiss = { showTimePicker = false },
            onTimeSelected = { h, m ->
                offsetMinutes = null
                pickedHour = h
                pickedMinute = m
            }
        )
    }

    val scrollState = rememberScrollState()

    Column(modifier = modifier) {
        // Sticky Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.AlarmAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = if (initialDraft.id > 0L) "ویرایش یادآور" else "تنظیم یادآور هوشمند",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "بستن", tint = MaterialTheme.colorScheme.onSurface)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        // Bounded Scrollable Body
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("reminder_editor_scroll_container"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("عنوان یادآوری") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reminder_editor_title_input")
            )

            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                label = { Text("متن اعلان و پیام") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (tasks.isNotEmpty()) {
                Text("اتصال به وظیفه (اختیاری)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = linkedTaskId == null,
                        onClick = {
                            linkedTaskId = null
                            offsetMinutes = null
                        },
                        label = { Text("یادآور مستقل") }
                    )
                    tasks.take(8).forEach { t ->
                        FilterChip(
                            selected = linkedTaskId == t.id,
                            onClick = { linkedTaskId = t.id },
                            label = { Text(t.title.take(18)) }
                        )
                    }
                }
            }

            val hasTaskSchedule = taskScheduledUtc != null ||
                tasks.firstOrNull { it.id == linkedTaskId }?.scheduledAtUtc != null
            if (hasTaskSchedule) {
                Text("زمان‌بندی نسبت به ساعت انجام کار (اختیاری)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = offsetMinutes == null,
                        onClick = { offsetMinutes = null },
                        label = { Text("تاریخ و ساعت مستقل") }
                    )
                    listOf(0 to "سرتایم کار", 10 to "۱۰د قبل", 30 to "۳۰د قبل", 60 to "۱ ساعت قبل").forEach { (off, label) ->
                        FilterChip(
                            selected = offsetMinutes == off,
                            onClick = { offsetMinutes = off },
                            label = { Text(label) }
                        )
                    }
                }
            }

            if (offsetMinutes == null) {
                Text("تاریخ و ساعت دقیق یادآوری", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val dateLabel = JalaliCalendar.fromUtcMillis(
                        JalaliCalendar.jalaliDateToUtcMillis(pickedYear, pickedMonth, pickedDay, 12, 0, tzId),
                        tzId
                    ).formatFa(prefs.usePersianDigits, includeDayOfWeek = false)
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier
                            .widthIn(min = 140.dp)
                            .heightIn(min = 48.dp)
                            .testTag("reminder_editor_pick_date_button")
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(dateLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val timeRaw = "%02d:%02d".format(pickedHour, pickedMinute)
                    val timeLabel = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(timeRaw) else timeRaw
                    OutlinedButton(
                        onClick = { showTimePicker = true },
                        modifier = Modifier
                            .widthIn(min = 132.dp)
                            .heightIn(min = 48.dp)
                            .testTag("reminder_editor_pick_time_button")
                    ) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(timeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Text("اهمیت و اولویت یادآور", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TaskPriority.entries.forEach { p ->
                    FilterChip(
                        selected = priority == p,
                        onClick = {
                            priority = p
                            if (p == TaskPriority.URGENT || p == TaskPriority.HIGH) {
                                isImportant = true
                            }
                        },
                        label = { Text(prefs.priorityLabel(p)) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "نمایش برجسته و مهم (عبور از حالت سکوت)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = isImportant, onCheckedChange = { isImportant = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "وضعیت فعال بودن یادآور",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = isActive,
                    onCheckedChange = { isActive = it },
                    modifier = Modifier.testTag("reminder_editor_active_switch")
                )
            }

            Text("نوع اعلان و نمایش", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReminderAlertMode.entries.forEach { mode ->
                    FilterChip(
                        selected = alertMode == mode,
                        onClick = { alertMode = mode },
                        label = { Text(mode.labelFa) }
                    )
                }
            }

            Text("تکرار یادآوری", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    RecurrenceRule.NONE,
                    RecurrenceRule.DAILY,
                    RecurrenceRule.WEEKLY,
                    RecurrenceRule.MONTHLY,
                    RecurrenceRule.CUSTOM_HOURS,
                    RecurrenceRule.CUSTOM_DAYS
                ).forEach { r ->
                    FilterChip(
                        selected = repeatRule == r,
                        onClick = { repeatRule = r },
                        label = { Text(r.labelFa) }
                    )
                }
            }
            if (repeatRule != RecurrenceRule.NONE) {
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { repeatInterval = (repeatInterval - 1).coerceAtLeast(1) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "کاهش بازه")
                    }
                    Text(
                        repeatRule.formatFa(repeatInterval, prefs.usePersianDigits),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    IconButton(
                        onClick = { repeatInterval = (repeatInterval + 1).coerceAtMost(60) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "افزایش بازه")
                    }
                }
            }
        }

        // Sticky Action Footer
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Button(
                onClick = {
                    val resolvedTrigger = currentTriggerUtc()
                    val resolvedLinkType = if (linkedTaskId != null && offsetMinutes != null) {
                        ReminderLinkType.RELATIVE_TO_TASK.name
                    } else {
                        ReminderLinkType.INDEPENDENT.name
                    }
                    val scheduleChanged = initialDraft.id <= 0L ||
                        resolvedTrigger != initialDraft.triggerAtUtc ||
                        repeatRule != initialDraft.repeatRule ||
                        repeatInterval != initialDraft.repeatInterval
                    val reActivated = isActive && !initialDraft.isActive
                    val draft = initialDraft.copy(
                        title = title.trim(),
                        message = message.trim(),
                        triggerAtUtc = resolvedTrigger,
                        priority = priority,
                        alertMode = alertMode,
                        repeatRule = repeatRule,
                        repeatInterval = repeatInterval,
                        isImportant = isImportant,
                        offsetMinutesBeforeTask = offsetMinutes,
                        isActive = isActive,
                        isFired = if (scheduleChanged || reActivated) false else initialDraft.isFired,
                        isSnoozed = if (scheduleChanged) false else initialDraft.isSnoozed,
                        baseTriggerAtUtc = if (scheduleChanged || initialDraft.baseTriggerAtUtc <= 0L) {
                            resolvedTrigger
                        } else {
                            initialDraft.baseTriggerAtUtc
                        },
                        scheduleLinkType = resolvedLinkType
                    )
                    onSave(draft, linkedTaskId)
                    if (autoDismissOnSave) onDismiss()
                },
                enabled = title.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("save_reminder_editor_button")
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("ذخیره یادآوری")
            }
        }
    }
}
