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
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClaySheetContainerColor
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.isClayDarkTheme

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
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = ClaySheetContainerColor(),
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
        ClayCard(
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
    val draftKey = initialDraft.id to selectedTaskId
    val now = remember(draftKey) { System.currentTimeMillis() }

    var title by remember(draftKey, initialDraft.title) { mutableStateOf(initialDraft.title) }
    var message by remember(draftKey, initialDraft.message) { mutableStateOf(initialDraft.message.ifBlank { prefs.customReminderMessage }) }
    var linkedTaskId by remember(draftKey) { mutableStateOf(selectedTaskId) }
    var taskSearchQuery by remember(draftKey) { mutableStateOf("") }
    var priority by remember(draftKey) { mutableStateOf(initialDraft.priority) }
    var alertMode by remember(draftKey) { mutableStateOf(initialDraft.alertMode) }
    var isImportant by remember(draftKey) { mutableStateOf(initialDraft.isImportant) }
    var repeatRule by remember(draftKey) { mutableStateOf(initialDraft.repeatRule) }
    var repeatInterval by remember(draftKey) { mutableIntStateOf(initialDraft.repeatInterval.coerceAtLeast(1)) }
    var offsetMinutes by remember(draftKey) { mutableStateOf(initialDraft.offsetMinutesBeforeTask) }
    var isActive by remember(draftKey) { mutableStateOf(initialDraft.isActive) }

    val initTrigger = if (initialDraft.triggerAtUtc > 0L) initialDraft.triggerAtUtc else now + 30 * 60_000L
    val initJalali = remember(draftKey, initTrigger, tzId) { JalaliCalendar.fromUtcMillis(initTrigger, tzId) }
    val initTime = remember(draftKey, initTrigger, tzId) { JalaliCalendar.getLocalTimeParts(initTrigger, tzId) }

    var pickedYear by remember(draftKey, initTrigger, tzId) { mutableIntStateOf(initJalali.year) }
    var pickedMonth by remember(draftKey, initTrigger, tzId) { mutableIntStateOf(initJalali.month) }
    var pickedDay by remember(draftKey, initTrigger, tzId) { mutableIntStateOf(initJalali.day) }
    var pickedHour by remember(draftKey, initTrigger, tzId) { mutableIntStateOf(initTime.first) }
    var pickedMinute by remember(draftKey, initTrigger, tzId) { mutableIntStateOf(initTime.second) }

    var showDatePicker by remember(draftKey) { mutableStateOf(false) }
    var showTimePicker by remember(draftKey) { mutableStateOf(false) }
    var pastRelativeWarning by remember(draftKey) { mutableStateOf<String?>(null) }

    fun currentRawTriggerUtc(): Long {
        val selectedTaskUtc = taskScheduledUtc
            ?: tasks.firstOrNull { it.id == linkedTaskId }?.scheduledAtUtc
        val safeOffset = offsetMinutes
        if (safeOffset != null && selectedTaskUtc != null) {
            return selectedTaskUtc - safeOffset * 60_000L
        }
        return JalaliCalendar.jalaliDateToUtcMillis(pickedYear, pickedMonth, pickedDay, pickedHour, pickedMinute, tzId)
    }

    fun currentTriggerUtc(): Long = currentRawTriggerUtc()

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
        val isDark = isClayDarkTheme()
        val accentViolet = if (isDark) ClayVioletDark else ClayViolet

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
                val activeTasks = remember(tasks) {
                    tasks.filter { it.status != com.example.core.data.db.TaskStatus.DONE.name }
                }
                val filteredTasks = remember(activeTasks, taskSearchQuery, linkedTaskId) {
                    val q = taskSearchQuery.trim()
                    if (q.isBlank()) {
                        activeTasks
                    } else {
                        activeTasks.filter {
                            it.title.contains(q, ignoreCase = true) ||
                                it.category.contains(q, ignoreCase = true) ||
                                it.id == linkedTaskId
                        }
                    }
                }
                Text("اتصال به وظیفه (اختیاری)", style = MaterialTheme.typography.labelLarge)
                if (activeTasks.size > 6) {
                    OutlinedTextField(
                        value = taskSearchQuery,
                        onValueChange = { taskSearchQuery = it },
                        label = { Text("جستجو در کارهای فعال") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reminder_editor_task_search_input")
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClayPill(
                        selected = linkedTaskId == null,
                        color = accentViolet,
                        onClick = {
                            linkedTaskId = null
                            offsetMinutes = null
                            pastRelativeWarning = null
                        }
                    ) { Text("یادآور مستقل", style = MaterialTheme.typography.labelMedium) }
                    filteredTasks.forEach { t ->
                        ClayPill(
                            selected = linkedTaskId == t.id,
                            color = accentViolet,
                            onClick = {
                                linkedTaskId = t.id
                                pastRelativeWarning = null
                            }
                        ) { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }

            val hasTaskSchedule = taskScheduledUtc != null ||
                tasks.firstOrNull { it.id == linkedTaskId }?.scheduledAtUtc != null
            if (hasTaskSchedule) {
                Text("زمان‌بندی نسبت به ساعت انجام کار (اختیاری)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ClayPill(
                        selected = offsetMinutes == null,
                        color = accentViolet,
                        onClick = {
                            offsetMinutes = null
                            pastRelativeWarning = null
                        }
                    ) { Text("تاریخ و ساعت مستقل", style = MaterialTheme.typography.labelMedium) }
                    listOf(0 to "سرتایم کار", 10 to "۱۰د قبل", 30 to "۳۰د قبل", 60 to "۱ ساعت قبل").forEach { (off, label) ->
                        val chipLabel = if (prefs.usePersianDigits) label else JalaliCalendar.toEnglishDigits(label)
                        ClayPill(
                            selected = offsetMinutes == off,
                            color = accentViolet,
                            onClick = {
                                offsetMinutes = off
                                val rawRel = (taskScheduledUtc ?: tasks.firstOrNull { it.id == linkedTaskId }?.scheduledAtUtc)
                                    ?.let { it - off * 60_000L }
                                pastRelativeWarning = if (rawRel != null && rawRel <= System.currentTimeMillis() + 5_000L) {
                                    "زمان محاسبه‌شده برای این یادآور نسبی در گذشته است. یک ساعت مستقل آینده انتخاب کن یا ساعت کار را جلو ببر."
                                } else {
                                    null
                                }
                            }
                        ) { Text(chipLabel, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                pastRelativeWarning?.let { warn ->
                    Text(
                        text = warn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    ClayTonalButton(
                        onClick = {
                            val suggested = System.currentTimeMillis() + 30 * 60_000L
                            val sj = JalaliCalendar.fromUtcMillis(suggested, tzId)
                            val st = JalaliCalendar.getLocalTimeParts(suggested, tzId)
                            offsetMinutes = null
                            pickedYear = sj.year
                            pickedMonth = sj.month
                            pickedDay = sj.day
                            pickedHour = st.first
                            pickedMinute = st.second
                            pastRelativeWarning = null
                        },
                        modifier = Modifier.testTag("reminder_editor_suggest_future_button")
                    ) {
                        val suggestionLabel = if (prefs.usePersianDigits) "تنظیم برای ۳۰ دقیقه دیگر" else "تنظیم برای 30 دقیقه دیگر"
                        Text(suggestionLabel)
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
                    ClayTonalButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier
                            .widthIn(min = 140.dp)
                            .testTag("reminder_editor_pick_date_button")
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(dateLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val timeRaw = "%02d:%02d".format(pickedHour, pickedMinute)
                    val timeLabel = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(timeRaw) else timeRaw
                    ClayTonalButton(
                        onClick = { showTimePicker = true },
                        modifier = Modifier
                            .widthIn(min = 132.dp)
                            .testTag("reminder_editor_pick_time_button")
                    ) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(timeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            Text("اهمیت و اولویت یادآور", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskPriority.entries.forEach { p ->
                    ClayPill(
                        selected = priority == p,
                        color = accentViolet,
                        onClick = {
                            priority = p
                            if (p == TaskPriority.URGENT || p == TaskPriority.HIGH) {
                                isImportant = true
                            }
                        }
                    ) { Text(prefs.priorityLabel(p), style = MaterialTheme.typography.labelMedium) }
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReminderAlertMode.entries.forEach { mode ->
                    ClayPill(
                        selected = alertMode == mode,
                        color = accentViolet,
                        onClick = { alertMode = mode }
                    ) { Text(mode.labelFa, style = MaterialTheme.typography.labelMedium) }
                }
            }

            Text("تکرار یادآوری", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    RecurrenceRule.NONE,
                    RecurrenceRule.DAILY,
                    RecurrenceRule.WEEKLY,
                    RecurrenceRule.MONTHLY,
                    RecurrenceRule.CUSTOM_HOURS,
                    RecurrenceRule.CUSTOM_DAYS,
                    RecurrenceRule.CUSTOM_WEEKS
                ).forEach { r ->
                    ClayPill(
                        selected = repeatRule == r,
                        color = accentViolet,
                        onClick = { repeatRule = r }
                    ) { Text(r.labelFa, style = MaterialTheme.typography.labelMedium) }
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            ClayPrimaryButton(
                onClick = {
                    val rawTrigger = currentRawTriggerUtc()
                    val currentNow = System.currentTimeMillis()
                    if (offsetMinutes != null && isActive && rawTrigger <= currentNow + 5_000L) {
                        pastRelativeWarning = "زمان یادآور نسبی در گذشته است؛ لطفاً زمان مستقل آینده انتخاب کن یا ساعت کار را به‌روزرسانی کن."
                        return@ClayPrimaryButton
                    }
                    val resolvedTrigger = rawTrigger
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
                        offsetMinutesBeforeTask = if (linkedTaskId != null) offsetMinutes else null,
                        isActive = isActive,
                        isFired = if (scheduleChanged || reActivated) false else initialDraft.isFired,
                        isSnoozed = if (scheduleChanged || reActivated) false else initialDraft.isSnoozed,
                        baseTriggerAtUtc = if (scheduleChanged || reActivated || initialDraft.baseTriggerAtUtc <= 0L) {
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
