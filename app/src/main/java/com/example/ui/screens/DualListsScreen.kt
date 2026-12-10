package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.components.CalmEmptyState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualListsScreen(
    uiState: MainUiState,
    onToggleTaskDone: (TaskEntity) -> Unit,
    onMoveBetweenLists: (TaskEntity) -> Unit,
    onPostponeTask: (TaskEntity) -> Unit,
    onDeleteTask: (Long) -> Unit,
    onAddSubStep: (Long, String) -> Unit,
    onToggleSubStep: (SubStepEntity) -> Unit,
    onBreakDownWithAi: (TaskEntity) -> Unit,
    onRenameLists: (String, String, String, String) -> Unit,
    onOpenQuickAddTask: (TaskListType) -> Unit,
    onOpenQuickAddReminder: () -> Unit,
    onSnoozeReminder: (ReminderEntity) -> Unit,
    onDeleteReminder: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs = uiState.prefs
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = List 1, 1 = List 2, 2 = Reminders
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ACTIVE") } // ACTIVE, URGENT, DONE
    var showRenameDialog by remember { mutableStateOf(false) }

    if (showRenameDialog) {
        RenameListsDialog(
            l1Title = prefs.listOneTitle,
            l1Sub = prefs.listOneSubtitle,
            l2Title = prefs.listTwoTitle,
            l2Sub = prefs.listTwoSubtitle,
            onDismiss = { showRenameDialog = false },
            onSave = { t1, s1, t2, s2 ->
                onRenameLists(t1, s1, t2, s2)
                showRenameDialog = false
            }
        )
    }

    val activeListType = if (selectedTab == 0) TaskListType.PRIMARY_FOCUS else TaskListType.BACKLOG_LIFE
    val filteredTasks = remember(uiState.tasks, selectedTab, searchQuery, filterMode, prefs.prioritizeUrgentFirst) {
        val base = uiState.tasks.filter { t ->
            val matchesList = t.listType == activeListType.name
            val matchesQuery = searchQuery.isBlank() ||
                t.title.contains(searchQuery, ignoreCase = true) ||
                t.category.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (filterMode) {
                "URGENT" -> t.status != TaskStatus.DONE.name &&
                    (t.priority == TaskPriority.URGENT.name || t.priority == TaskPriority.HIGH.name)
                "DONE" -> t.status == TaskStatus.DONE.name
                else -> t.status != TaskStatus.DONE.name
            }
            matchesList && matchesQuery && matchesFilter
        }
        if (prefs.prioritizeUrgentFirst) {
            base.sortedByDescending { t ->
                runCatching { TaskPriority.valueOf(t.priority).weight }.getOrDefault(2)
            }
        } else {
            base
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Dual Lists + Reminders Switcher
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("سازمان‌دهی دو فهرست اصلی", style = MaterialTheme.typography.titleLarge)
                IconButton(
                    onClick = { showRenameDialog = true },
                    modifier = Modifier.testTag("rename_dual_lists_button")
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "تغییر نام فهرست‌ها")
                }
            }
            Spacer(Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val tabs = listOf(
                    prefs.listOneTitle.take(16),
                    prefs.listTwoTitle.take(16),
                    "یادآورها (${JalaliCalendar.toPersianDigits(uiState.reminders.count { it.isActive }.toString())})"
                )
                tabs.forEachIndexed { index, label ->
                    SegmentedButton(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                        modifier = Modifier.testTag("dual_list_tab_$index")
                    ) {
                        Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        if (selectedTab < 2) {
            item {
                val subtitle = if (selectedTab == 0) prefs.listOneSubtitle else prefs.listTwoSubtitle
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("جست‌وجو در این فهرست...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilterChip(
                        selected = filterMode == "ACTIVE",
                        onClick = { filterMode = "ACTIVE" },
                        label = { Text("کارهای باز") }
                    )
                    FilterChip(
                        selected = filterMode == "URGENT",
                        onClick = { filterMode = "URGENT" },
                        label = { Text("مهم و فوری") }
                    )
                    FilterChip(
                        selected = filterMode == "DONE",
                        onClick = { filterMode = "DONE" },
                        label = { Text("انجام‌شده") }
                    )
                    OutlinedButton(
                        onClick = { onOpenQuickAddTask(activeListType) },
                        modifier = Modifier.testTag("add_task_in_list_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("افزودن کار")
                    }
                }
            }

            if (filteredTasks.isEmpty()) {
                item {
                    CalmEmptyState(
                        title = "این بخش فعلاً خلوت است",
                        subtitle = "می‌توانی با صحبت با دستیار یا دکمه بالا کار جدیدی اضافه کنی.",
                        actionLabel = "ثبت کار جدید",
                        onAction = { onOpenQuickAddTask(activeListType) }
                    )
                }
            } else {
                items(filteredTasks, key = { it.id }) { task ->
                    val prioEnum = runCatching { TaskPriority.valueOf(task.priority) }.getOrDefault(TaskPriority.MEDIUM)
                    TaskExpandableCard(
                        task = task,
                        priorityLabel = prefs.priorityLabel(prioEnum),
                        subSteps = uiState.subStepsByTask[task.id].orEmpty(),
                        timeZoneId = prefs.timeZoneId,
                        usePersianDigits = prefs.usePersianDigits,
                        otherListName = if (selectedTab == 0) prefs.listTwoTitle else prefs.listOneTitle,
                        onToggleDone = { onToggleTaskDone(task) },
                        onMoveList = { onMoveBetweenLists(task) },
                        onPostpone = { onPostponeTask(task) },
                        onDelete = { onDeleteTask(task.id) },
                        onAddSubStep = { stepTitle -> onAddSubStep(task.id, stepTitle) },
                        onToggleSubStep = onToggleSubStep,
                        onBreakDownAi = { onBreakDownWithAi(task) }
                    )
                }
            }
        } else {
            // Reminders tab inside DualLists
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "یادآورهای زمان‌بندی‌شده (مستقل از اینترنت)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onOpenQuickAddReminder,
                        modifier = Modifier.testTag("add_reminder_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("یادآوری")
                    }
                }
            }

            if (uiState.reminders.isEmpty()) {
                item {
                    CalmEmptyState(
                        title = "یادآوری فعالی تنظیم نشده",
                        subtitle = "هنگام ثبت تسک زمان‌دار یا با گفتن «یادم بنداز...» به دستیار، یادآوری خودکار ساخته می‌شود.",
                        actionLabel = "تنظیم یادآوری",
                        onAction = onOpenQuickAddReminder
                    )
                }
            } else {
                items(uiState.reminders, key = { it.id }) { rem ->
                    ReminderItemCard(
                        reminder = rem,
                        timeZoneId = prefs.timeZoneId,
                        usePersianDigits = prefs.usePersianDigits,
                        onSnooze = { onSnoozeReminder(rem) },
                        onDelete = { onDeleteReminder(rem.id) }
                    )
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
private fun TaskExpandableCard(
    task: TaskEntity,
    priorityLabel: String,
    subSteps: List<SubStepEntity>,
    timeZoneId: String,
    usePersianDigits: Boolean,
    otherListName: String,
    onToggleDone: () -> Unit,
    onMoveList: () -> Unit,
    onPostpone: () -> Unit,
    onDelete: () -> Unit,
    onAddSubStep: (String) -> Unit,
    onToggleSubStep: (SubStepEntity) -> Unit,
    onBreakDownAi: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var newStepText by remember { mutableStateOf("") }
    val isDone = task.status == TaskStatus.DONE.name

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = com.example.ui.theme.auroraCardBorder(),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleDone,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("toggle_task_${task.id}")
                ) {
                    Icon(
                        if (isDone) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = "تغییر وضعیت انجام",
                        tint = if (isDone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = priorityLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        task.scheduledAtUtc?.let { sched ->
                            Text(
                                text = "• ${JalaliCalendar.formatRelativeDateTimeFa(sched, timeZoneId = timeZoneId, usePersianDigits = usePersianDigits)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (subSteps.isNotEmpty()) {
                            val doneCount = subSteps.count { it.isDone }
                            Text(
                                text = "• ${JalaliCalendar.toPersianDigits("$doneCount/${subSteps.size}")} مرحله",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "جزئیات"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (task.description.isNotBlank()) {
                        Text(
                            text = task.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Sub-steps (ADHD micro-steps)
                    subSteps.forEach { step ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = step.isDone,
                                onCheckedChange = { onToggleSubStep(step) }
                            )
                            Text(
                                text = step.title,
                                style = MaterialTheme.typography.bodyMedium,
                                textDecoration = if (step.isDone) TextDecoration.LineThrough else TextDecoration.None
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newStepText,
                            onValueChange = { newStepText = it },
                            placeholder = { Text("افزودن یک قدم کوچک...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        IconButton(
                            onClick = {
                                if (newStepText.isNotBlank()) {
                                    onAddSubStep(newStepText)
                                    newStepText = ""
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "افزودن مرحله")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onBreakDownAi,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("خرد کردن با AI", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onMoveList,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("انتقال به ${otherListName.take(10)}", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = onPostpone) {
                            Text("انتقال به فردا")
                        }
                        TextButton(onClick = onDelete) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("حذف")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReminderItemCard(
    reminder: ReminderEntity,
    timeZoneId: String,
    usePersianDigits: Boolean,
    onSnooze: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = com.example.ui.theme.auroraCardBorder(),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (reminder.isActive) Icons.Rounded.NotificationsActive else Icons.Rounded.Alarm,
                contentDescription = null,
                tint = if (reminder.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(reminder.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = JalaliCalendar.formatRelativeDateTimeFa(
                        reminder.triggerAtUtc,
                        timeZoneId = timeZoneId,
                        usePersianDigits = usePersianDigits
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onSnooze) {
                Icon(Icons.Rounded.Snooze, contentDescription = "تعویق ۱۵ دقیقه")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف یادآور")
            }
        }
    }
}

@Composable
private fun RenameListsDialog(
    l1Title: String,
    l1Sub: String,
    l2Title: String,
    l2Sub: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit
) {
    var t1 by remember { mutableStateOf(l1Title) }
    var s1 by remember { mutableStateOf(l1Sub) }
    var t2 by remember { mutableStateOf(l2Title) }
    var s2 by remember { mutableStateOf(l2Sub) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("سفارشی‌سازی دو فهرست اصلی") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = t1, onValueChange = { t1 = it }, label = { Text("نام فهرست اول") })
                OutlinedTextField(value = s1, onValueChange = { s1 = it }, label = { Text("توضیح فهرست اول") })
                OutlinedTextField(value = t2, onValueChange = { t2 = it }, label = { Text("نام فهرست دوم") })
                OutlinedTextField(value = s2, onValueChange = { s2 = it }, label = { Text("توضیح فهرست دوم") })
            }
        },
        confirmButton = {
            Button(onClick = { onSave(t1, s1, t2, s2) }) {
                Text("ذخیره")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("لغو") }
        }
    )
}
