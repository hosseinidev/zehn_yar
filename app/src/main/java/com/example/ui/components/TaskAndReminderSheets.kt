package com.example.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Timer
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.db.TaskCategoryEntity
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

data class ReminderDraft(
    val id: Long = 0L,
    val title: String = "",
    val message: String = "",
    val triggerAtUtc: Long = System.currentTimeMillis() + 30 * 60_000L,
    val priority: TaskPriority = TaskPriority.HIGH,
    val alertMode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
    val repeatRule: RecurrenceRule = RecurrenceRule.NONE,
    val repeatInterval: Int = 1,
    val isImportant: Boolean = false,
    val offsetMinutesBeforeTask: Int? = null,
    val isActive: Boolean = true,
    val isFired: Boolean = false,
    val snoozeCount: Int = 0,
    val baseTriggerAtUtc: Long = 0L,
    val scheduleLinkType: String = "",
    val isSnoozed: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskEditorSheet(
    prefs: UserPreferences,
    existingTask: TaskEntity? = null,
    existingReminders: List<ReminderEntity> = emptyList(),
    defaultListKey: String,
    customLists: List<CustomTaskListEntity>,
    categories: List<TaskCategoryEntity>,
    onOpenListsManager: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        description: String,
        listKey: String,
        category: String,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        scheduledAtUtc: Long?,
        isFixedEvent: Boolean,
        recurrenceRule: RecurrenceRule,
        recurrenceInterval: Int,
        nextStepHint: String,
        reminders: List<ReminderDraft>
    ) -> Unit,
    onExplicitlyRemovedRemindersChange: (Boolean) -> Unit = {}
) {
    val tzId = prefs.timeZoneId
    val taskKey = existingTask?.id ?: -1L
    val now = remember(taskKey) { System.currentTimeMillis() }
    val initialUtc = existingTask?.scheduledAtUtc
    val initialJalali = remember(taskKey, initialUtc, tzId) {
        initialUtc?.let { JalaliCalendar.fromUtcMillis(it, tzId) }
    }
    val initialTimeParts = remember(taskKey, initialUtc, tzId) {
        initialUtc?.let { JalaliCalendar.getLocalTimeParts(it, tzId) }
    }

    var title by remember(taskKey) { mutableStateOf(existingTask?.title.orEmpty()) }
    var description by remember(taskKey) { mutableStateOf(existingTask?.description.orEmpty()) }
    var nextStepHint by remember(taskKey) { mutableStateOf(existingTask?.nextStepHint.orEmpty()) }
    var selectedListKey by remember(taskKey, defaultListKey) {
        mutableStateOf(
            existingTask?.listType
                ?: customLists.firstOrNull { it.listKey == defaultListKey }?.listKey
                ?: customLists.firstOrNull()?.listKey
                ?: defaultListKey
        )
    }
    var selectedCategory by remember(taskKey) {
        mutableStateOf(existingTask?.category?.ifBlank { "عمومی" } ?: "عمومی")
    }
    var priority by remember(taskKey) {
        mutableStateOf(
            existingTask?.let { runCatching { TaskPriority.valueOf(it.priority) }.getOrNull() }
                ?: prefs.defaultTaskPriority
        )
    }
    var isFixedEvent by remember(taskKey) { mutableStateOf(existingTask?.isFixedEvent ?: false) }

    var pickedJalaliTriple by remember(taskKey, initialUtc, tzId) {
        mutableStateOf(initialJalali?.let { Triple(it.year, it.month, it.day) })
    }
    var pickedHour by remember(taskKey, initialUtc, tzId) { mutableStateOf(initialTimeParts?.first) }
    var pickedMinute by remember(taskKey, initialUtc, tzId) { mutableStateOf(initialTimeParts?.second) }

    var estimatedMinutes by remember(taskKey) { mutableStateOf(existingTask?.estimatedMinutes) }
    var recurrenceRule by remember(taskKey) {
        mutableStateOf(
            existingTask?.let { runCatching { RecurrenceRule.valueOf(it.recurrenceRule) }.getOrNull() }
                ?: RecurrenceRule.NONE
        )
    }
    var recurrenceInterval by remember(taskKey) {
        mutableIntStateOf((existingTask?.recurrenceInterval ?: 1).coerceAtLeast(1))
    }

    val reminderDrafts = remember(taskKey) {
        mutableStateListOf<ReminderDraft>().apply {
            existingReminders.forEach { r ->
                add(
                    ReminderDraft(
                        id = r.id,
                        title = r.title,
                        message = r.message,
                        triggerAtUtc = r.triggerAtUtc,
                        priority = runCatching { TaskPriority.valueOf(r.priority) }.getOrDefault(TaskPriority.HIGH),
                        alertMode = runCatching { ReminderAlertMode.valueOf(r.alertMode) }
                            .getOrDefault(prefs.reminderAlertMode),
                        repeatRule = runCatching { RecurrenceRule.valueOf(r.repeatRule) }.getOrDefault(RecurrenceRule.NONE),
                        repeatInterval = r.repeatInterval.coerceAtLeast(1),
                        isImportant = r.isImportant,
                        offsetMinutesBeforeTask = r.offsetMinutesBeforeTask,
                        isActive = r.isActive,
                        isFired = r.isFired,
                        snoozeCount = r.snoozeCount,
                        baseTriggerAtUtc = r.effectiveBaseTriggerAtUtc(),
                        scheduleLinkType = r.scheduleLinkType,
                        isSnoozed = r.isSnoozed
                    )
                )
            }
        }
    }

    var showDatePicker by remember(taskKey) { mutableStateOf(false) }
    var showTimePicker by remember(taskKey) { mutableStateOf(false) }
    var editingReminderIdx by remember(taskKey) { mutableIntStateOf(-1) }
    var showNestedReminderDialog by remember(taskKey) { mutableStateOf(false) }
    var userExplicitlyRemovedAllReminders by remember(taskKey) {
        mutableStateOf(existingTask?.reminderDisabledByUser ?: false)
    }

    fun computeScheduledUtc(): Long? {
        if (pickedJalaliTriple == null && pickedHour == null) return null
        val today = JalaliCalendar.fromUtcMillis(now, tzId)
        val (jy, jm, jd) = pickedJalaliTriple ?: Triple(today.year, today.month, today.day)
        val h = pickedHour ?: 9
        val m = pickedMinute ?: 0
        return JalaliCalendar.jalaliDateToUtcMillis(jy, jm, jd, h, m, tzId)
    }

    if (showDatePicker) {
        val seedUtc = computeScheduledUtc() ?: now
        LiquidJalaliDatePickerDialog(
            initialUtcMillis = seedUtc,
            timeZoneId = tzId,
            usePersianDigits = prefs.usePersianDigits,
            onDismiss = { showDatePicker = false },
            onDateSelected = { y, m, d -> pickedJalaliTriple = Triple(y, m, d) },
            onClearDate = {
                pickedJalaliTriple = null
                pickedHour = null
                pickedMinute = null
                for (i in reminderDrafts.indices) {
                    val d = reminderDrafts[i]
                    if (d.offsetMinutesBeforeTask != null) {
                        reminderDrafts[i] = d.copy(
                            offsetMinutesBeforeTask = null,
                            scheduleLinkType = ReminderLinkType.INDEPENDENT.name
                        )
                    }
                }
            }
        )
    }

    if (showTimePicker) {
        LiquidTimePickerDialog(
            initialHour24 = pickedHour ?: 10,
            initialMinute = pickedMinute ?: 0,
            usePersianDigits = prefs.usePersianDigits,
            onDismiss = { showTimePicker = false },
            onTimeSelected = { h, min ->
                pickedHour = h
                pickedMinute = min
                if (pickedJalaliTriple == null) {
                    val today = JalaliCalendar.fromUtcMillis(now, tzId)
                    pickedJalaliTriple = Triple(today.year, today.month, today.day)
                }
            },
            onClearTime = {
                pickedHour = null
                pickedMinute = null
            }
        )
    }

    // Use a Dialog instead of stacking a second ModalBottomSheet over an active ModalBottomSheet
    if (showNestedReminderDialog) {
        val currentDraft = reminderDrafts.getOrNull(editingReminderIdx) ?: ReminderDraft(
            title = title.ifBlank { "یادآوری کار" },
            message = prefs.customReminderMessage,
            triggerAtUtc = (computeScheduledUtc() ?: (now + 30 * 60_000L)),
            priority = priority,
            alertMode = prefs.reminderAlertMode,
            isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH
        )
        ReminderEditorDialog(
            prefs = prefs,
            initialDraft = currentDraft,
            tasks = emptyList(),
            selectedTaskId = existingTask?.id,
            taskScheduledUtc = computeScheduledUtc(),
            onDismiss = {
                showNestedReminderDialog = false
                editingReminderIdx = -1
            },
            onSave = { savedDraft, _ ->
                if (editingReminderIdx in reminderDrafts.indices) {
                    reminderDrafts[editingReminderIdx] = savedDraft
                } else {
                    reminderDrafts.add(savedDraft)
                }
                userExplicitlyRemovedAllReminders = false
                showNestedReminderDialog = false
                editingReminderIdx = -1
            }
        )
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scrollState = rememberScrollState()
    val isDark = isClayDarkTheme()
    val accentViolet = if (isDark) ClayVioletDark else ClayViolet

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = ClaySheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Sticky Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (existingTask == null) "ایجاد وظیفه و زمان‌بندی دقیق" else "ویرایش وظیفه",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_task_editor_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "بستن فرم", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            // Bounded Scrollable Form Body (never locks scroll; IME and footer stay cleanly separated)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("task_editor_scroll_container"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان وظیفه") },
                    placeholder = { Text("مثلاً: ارسال گزارش مالی ماهانه") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("task_editor_title_input")
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات (اختیاری)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = nextStepHint,
                    onValueChange = { nextStepHint = it },
                    label = { Text("کوچک‌ترین قدم شروع (اختیاری)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // List & Category Selection
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("فهرست مقصد", style = MaterialTheme.typography.labelLarge)
                    TextButton(
                        onClick = onOpenListsManager,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("مدیریت فهرست و دسته‌ها")
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    customLists.forEach { list ->
                        ClayPill(
                            selected = selectedListKey == list.listKey,
                            color = Color(list.colorHex),
                            onClick = { selectedListKey = list.listKey }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (selectedListKey == list.listKey) Color.White else Color(list.colorHex))
                            )
                            Text(list.title, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Text("دسته‌بندی", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { cat ->
                        ClayPill(
                            selected = selectedCategory == cat.name,
                            color = Color(cat.colorHex),
                            onClick = { selectedCategory = cat.name }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (selectedCategory == cat.name) Color.White else Color(cat.colorHex))
                            )
                            Text(cat.name, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // Date & Time Pickers
                Text(
                    text = "تاریخ و ساعت دقیق (${JalaliCalendar.formatZoneSummaryFa(tzId, now, prefs.usePersianDigits)})",
                    style = MaterialTheme.typography.labelLarge
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val dateText = pickedJalaliTriple?.let { (y, m, d) ->
                        JalaliCalendar.fromUtcMillis(
                            JalaliCalendar.jalaliDateToUtcMillis(y, m, d, 12, 0, tzId),
                            tzId
                        ).formatFa(prefs.usePersianDigits, includeDayOfWeek = false)
                    } ?: "انتخاب تاریخ"
                    ClayTonalButton(
                        onClick = { showDatePicker = true },
                        modifier = Modifier
                            .widthIn(min = 140.dp)
                            .testTag("task_editor_pick_date_button")
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(dateText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    val timeText = if (pickedHour != null) {
                        val raw = "%02d:%02d".format(pickedHour, pickedMinute ?: 0)
                        if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(raw) else raw
                    } else {
                        "انتخاب ساعت"
                    }
                    ClayTonalButton(
                        onClick = { showTimePicker = true },
                        modifier = Modifier
                            .widthIn(min = 132.dp)
                            .testTag("task_editor_pick_time_button")
                    ) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(timeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "قرار قطعی (زمان ثابت و بدون جابه‌جایی)",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = isFixedEvent, onCheckedChange = { isFixedEvent = it })
                }

                // Duration Selection
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("مدت‌زمان انجام کار", style = MaterialTheme.typography.labelLarge)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "نامشخص", 15 to "۱۵د", 30 to "۳۰د", 45 to "۴۵د", 60 to "۶۰د", 90 to "۹۰د").forEach { (m, label) ->
                        val chipLabel = if (prefs.usePersianDigits) label else JalaliCalendar.toEnglishDigits(label)
                        ClayPill(
                            selected = estimatedMinutes == m,
                            color = accentViolet,
                            onClick = { estimatedMinutes = m }
                        ) {
                            Text(chipLabel, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("مدت سفارشی:", style = MaterialTheme.typography.bodySmall)
                    IconButton(
                        onClick = {
                            val cur = estimatedMinutes ?: 25
                            estimatedMinutes = (cur - 5).coerceAtLeast(5)
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "کاهش مدت")
                    }
                    val estLabel = estimatedMinutes?.let {
                        val v = "$it دقیقه"
                        if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(v) else v
                    } ?: "تعیین نشده"
                    Text(estLabel, fontWeight = FontWeight.SemiBold)
                    IconButton(
                        onClick = {
                            val cur = estimatedMinutes ?: 20
                            estimatedMinutes = (cur + 5).coerceAtMost(480)
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "افزایش مدت")
                    }
                }

                // Priority
                Text("اولویت", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TaskPriority.entries.forEach { p ->
                        ClayPill(
                            selected = priority == p,
                            color = accentViolet,
                            onClick = { priority = p }
                        ) {
                            Text(prefs.priorityLabel(p), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                // Recurrence
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Repeat, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("الگوی تکرار", style = MaterialTheme.typography.labelLarge)
                }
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
                            selected = recurrenceRule == r,
                            color = accentViolet,
                            onClick = { recurrenceRule = r },
                            modifier = Modifier.testTag("recurrence_chip_${r.name}")
                        ) {
                            Text(r.labelFa, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (recurrenceRule != RecurrenceRule.NONE) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("بازه تکرار:", style = MaterialTheme.typography.bodySmall)
                        IconButton(
                            onClick = { recurrenceInterval = (recurrenceInterval - 1).coerceAtLeast(1) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "کاهش بازه")
                        }
                        Text(
                            text = recurrenceRule.formatFa(recurrenceInterval, prefs.usePersianDigits),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        IconButton(
                            onClick = { recurrenceInterval = (recurrenceInterval + 1).coerceAtMost(90) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "افزایش بازه")
                        }
                    }
                }

                HorizontalDivider()

                // Multiple Independent Reminders per Task
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        val countStr = if (prefs.usePersianDigits) {
                            JalaliCalendar.toPersianDigits(reminderDrafts.size.toString())
                        } else {
                            reminderDrafts.size.toString()
                        }
                        Text(
                            text = "یادآورهای این کار ($countStr)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    ClayTonalButton(
                        onClick = {
                            editingReminderIdx = -1
                            showNestedReminderDialog = true
                        },
                        modifier = Modifier.testTag("task_editor_add_reminder_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("افزودن یادآور")
                    }
                }

                reminderDrafts.forEachIndexed { idx, draft ->
                    ClayCard(shape = RoundedCornerShape(18.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = draft.title.ifBlank { title.ifBlank { "یادآور" } },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val whenText = if (draft.offsetMinutesBeforeTask != null) {
                                    val minStr = if (prefs.usePersianDigits) {
                                        JalaliCalendar.toPersianDigits(draft.offsetMinutesBeforeTask.toString())
                                    } else {
                                        draft.offsetMinutesBeforeTask.toString()
                                    }
                                    "$minStr دقیقه قبل از کار"
                                } else {
                                    JalaliCalendar.formatRelativeDateTimeFa(draft.triggerAtUtc, now, tzId, prefs.usePersianDigits)
                                }
                                Text(
                                    text = "$whenText • ${prefs.priorityLabel(draft.priority)} • ${draft.alertMode.labelFa}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    editingReminderIdx = idx
                                    showNestedReminderDialog = true
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "ویرایش یادآور", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(
                                onClick = {
                                    if (reminderDrafts.size <= 1) {
                                        userExplicitlyRemovedAllReminders = true
                                    }
                                    reminderDrafts.removeAt(idx)
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف یادآور", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
            }

            // Sticky Action Footer (always visible & clickable, never trapped off-screen)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                ClayPrimaryButton(
                    onClick = {
                        val scheduledUtc = computeScheduledUtc()
                        val taskScheduleActuallyChanged = scheduledUtc != existingTask?.scheduledAtUtc
                        val existingTriggerById = existingReminders.associate { it.id to it.triggerAtUtc }
                        val normalizedDrafts = reminderDrafts.map { d ->
                            val offsetMinutes = d.offsetMinutesBeforeTask
                            val isRelative = offsetMinutes != null && scheduledUtc != null
                            if (isRelative) {
                                val shouldRecomputeRelative = d.id <= 0L || taskScheduleActuallyChanged
                                if (shouldRecomputeRelative) {
                                    val resolvedTrigger = scheduledUtc - offsetMinutes * 60_000L
                                    d.copy(
                                        title = d.title.ifBlank { title.trim() },
                                        triggerAtUtc = resolvedTrigger,
                                        baseTriggerAtUtc = resolvedTrigger,
                                        isFired = false,
                                        isSnoozed = false,
                                        scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                                    )
                                } else {
                                    d.copy(
                                        title = d.title.ifBlank { title.trim() },
                                        triggerAtUtc = d.triggerAtUtc,
                                        baseTriggerAtUtc = if (d.baseTriggerAtUtc > 0L) d.baseTriggerAtUtc else d.triggerAtUtc,
                                        isFired = d.isFired,
                                        isSnoozed = d.isSnoozed,
                                        scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                                    )
                                }
                            } else {
                                val originalTrigger = if (d.id > 0L) existingTriggerById[d.id] else null
                                val triggerChanged = d.id <= 0L || (originalTrigger != null && d.triggerAtUtc != originalTrigger)
                                d.copy(
                                    title = d.title.ifBlank { title.trim() },
                                    triggerAtUtc = d.triggerAtUtc,
                                    baseTriggerAtUtc = if (!triggerChanged && d.baseTriggerAtUtc > 0L) d.baseTriggerAtUtc else d.triggerAtUtc,
                                    offsetMinutesBeforeTask = if (scheduledUtc == null) null else d.offsetMinutesBeforeTask,
                                    isFired = if (triggerChanged) false else d.isFired,
                                    isSnoozed = if (triggerChanged) false else d.isSnoozed,
                                    scheduleLinkType = ReminderLinkType.INDEPENDENT.name
                                )
                            }
                        }
                        onExplicitlyRemovedRemindersChange(
                            reminderDrafts.isEmpty() && userExplicitlyRemovedAllReminders
                        )
                        onSave(
                            title.trim(),
                            description.trim(),
                            selectedListKey,
                            selectedCategory,
                            priority,
                            estimatedMinutes,
                            scheduledUtc,
                            isFixedEvent && scheduledUtc != null,
                            recurrenceRule,
                            recurrenceInterval,
                            nextStepHint.trim(),
                            normalizedDrafts
                        )
                        onDismiss()
                    },
                    enabled = title.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("save_task_editor_button")
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (existingTask == null) "ثبت وظیفه" else "ذخیره تغییرات")
                }
            }
        }
    }
}
