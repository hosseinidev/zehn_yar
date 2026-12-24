package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import com.example.ui.theme.LiquidGlassCard
import com.example.ui.theme.readableAccentColor

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskExpandableCard(
    task: TaskEntity,
    prefs: UserPreferences,
    customLists: List<CustomTaskListEntity>,
    categories: List<TaskCategoryEntity>,
    subSteps: List<SubStepEntity>,
    attachedReminders: List<ReminderEntity>,
    onToggleDone: () -> Unit,
    onEditTask: () -> Unit,
    onMoveToList: (String) -> Unit,
    onMoveToCategory: (String) -> Unit,
    onPostpone: () -> Unit,
    onDelete: () -> Unit,
    onAddSubStep: (String) -> Unit,
    onToggleSubStep: (SubStepEntity) -> Unit,
    onBreakDownAi: () -> Unit,
    nowUtc: Long = System.currentTimeMillis()
) {
    var expanded by remember { mutableStateOf(false) }
    var newStepText by remember { mutableStateOf("") }
    val isDone = task.status == TaskStatus.DONE.name
    val isOverdue = !isDone && (
        (task.scheduledAtUtc != null && task.scheduledAtUtc < nowUtc) ||
            (task.deadlineUtc != null && task.deadlineUtc < nowUtc)
        )
    val prioEnum = runCatching { TaskPriority.valueOf(task.priority) }.getOrDefault(TaskPriority.MEDIUM)
    val recurrence = runCatching { RecurrenceRule.valueOf(task.recurrenceRule) }.getOrDefault(RecurrenceRule.NONE)
    val categoryColor = remember(categories, task.category) {
        categories.firstOrNull { it.name == task.category }?.colorHex ?: 0xFF2563EBL
    }
    val rawAccent = when {
        prioEnum == TaskPriority.URGENT -> MaterialTheme.colorScheme.error
        isOverdue -> MaterialTheme.colorScheme.error
        prioEnum == TaskPriority.HIGH -> MaterialTheme.colorScheme.tertiary
        else -> Color(categoryColor)
    }
    val accent = readableAccentColor(rawAccent)

    LiquidGlassCard(
        accentColor = rawAccent,
        elevated = prioEnum == TaskPriority.URGENT || isOverdue,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
            .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Category tag with color dot
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(Color(categoryColor))
                            )
                            Text(
                                text = task.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "• ${prefs.priorityLabel(prioEnum)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.SemiBold
                        )
                        task.scheduledAtUtc?.let { sched ->
                            Text(
                                text = "• ${
                                    JalaliCalendar.formatRelativeDateTimeFa(
                                        sched,
                                        timeZoneId = prefs.timeZoneId,
                                        usePersianDigits = prefs.usePersianDigits
                                    )
                                }",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        task.estimatedMinutes?.let { mins ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.secondary)
                                Text(
                                    text = "${JalaliCalendar.toPersianDigits(mins.toString())}د",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                        if (recurrence != RecurrenceRule.NONE) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Rounded.Repeat, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.tertiary)
                                Text(
                                    text = recurrence.formatFa(task.recurrenceInterval, prefs.usePersianDigits),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                        if (isOverdue) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f),
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "عقب‌افتاده",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (attachedReminders.isNotEmpty()) {
                            val hasInexactAttached = attachedReminders.any {
                                it.isActive && it.schedulingState == "SCHEDULED_INEXACT"
                            }
                            val hasFailedAttached = attachedReminders.any {
                                it.isActive && it.schedulingState == "FAILED"
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = "${JalaliCalendar.toPersianDigits(attachedReminders.size.toString())} یادآور",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (hasInexactAttached) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.testTag("task_inexact_reminder_badge_${task.id}")
                                ) {
                                    Text(
                                        text = "یادآور تقریبی",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (hasFailedAttached) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.testTag("task_failed_reminder_badge_${task.id}")
                                ) {
                                    Text(
                                        text = "خطای زمان‌بندی",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                IconButton(
                    onClick = onEditTask,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("edit_task_${task.id}")
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "ویرایش وظیفه", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("expand_task_${task.id}")
                ) {
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "جزئیات وظیفه",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (task.description.isNotBlank()) {
                        Text(
                            text = task.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Move between lists & categories right inside task card
                    if (customLists.size > 1) {
                        Text("انتقال به فهرست:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            customLists.forEach { l ->
                                FilterChip(
                                    selected = task.listType == l.listKey,
                                    onClick = { if (task.listType != l.listKey) onMoveToList(l.listKey) },
                                    label = {
                                        Text(
                                            text = l.title,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (categories.isNotEmpty()) {
                        Text("دسته‌بندی:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            categories.forEach { c ->
                                FilterChip(
                                    selected = task.category == c.name,
                                    onClick = { if (task.category != c.name) onMoveToCategory(c.name) },
                                    label = { Text(c.name) }
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    subSteps.forEach { step ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = step.isDone,
                                onCheckedChange = { onToggleSubStep(step) }
                            )
                            Text(
                                text = step.title,
                                style = MaterialTheme.typography.bodyMedium,
                                textDecoration = if (step.isDone) TextDecoration.LineThrough else TextDecoration.None,
                                modifier = Modifier.weight(1f)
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
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("add_substep_${task.id}")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "افزودن مرحله")
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onBreakDownAi,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .widthIn(min = 132.dp)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "خرد کردن با AI",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                        OutlinedButton(
                            onClick = onEditTask,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .widthIn(min = 132.dp)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "ویرایش کامل",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(
                            onClick = onPostpone,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("انتقال به فردا") }
                        TextButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("delete_task_${task.id}")
                        ) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderGlassCard(
    reminder: ReminderEntity,
    linkedTaskTitle: String?,
    prefs: UserPreferences,
    onEdit: () -> Unit,
    onToggleActive: () -> Unit,
    onSnooze: () -> Unit,
    onDelete: () -> Unit,
    nowUtc: Long = System.currentTimeMillis()
) {
    val prio = runCatching { TaskPriority.valueOf(reminder.priority) }.getOrDefault(TaskPriority.HIGH)
    val alertMode = runCatching { ReminderAlertMode.valueOf(reminder.alertMode) }
        .getOrDefault(prefs.reminderAlertMode)
    val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }.getOrDefault(RecurrenceRule.NONE)
    val isUrgentOrImportant = reminder.isImportant || prio == TaskPriority.URGENT || prio == TaskPriority.HIGH
    val isOverdueReminder = reminder.isActive && !reminder.isFired && reminder.triggerAtUtc < nowUtc
    val isInexactSchedule = reminder.isActive && reminder.schedulingState == "SCHEDULED_INEXACT"
    val isFailedSchedule = reminder.isActive && reminder.schedulingState == "FAILED"
    val rawAccent = when {
        isFailedSchedule || isInexactSchedule -> MaterialTheme.colorScheme.error
        prio == TaskPriority.URGENT || alertMode == ReminderAlertMode.PERSISTENT_URGENT -> MaterialTheme.colorScheme.error
        isOverdueReminder -> MaterialTheme.colorScheme.error
        isUrgentOrImportant -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val accent = readableAccentColor(rawAccent)

    LiquidGlassCard(
        accentColor = rawAccent,
        elevated = (isUrgentOrImportant || isOverdueReminder || isInexactSchedule || isFailedSchedule) && reminder.isActive,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp),
        onClick = onEdit
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = accent.copy(alpha = 0.18f),
                    contentColor = accent,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when {
                                !reminder.isActive -> Icons.Rounded.NotificationsOff
                                isUrgentOrImportant -> Icons.Rounded.PriorityHigh
                                else -> Icons.Rounded.NotificationsActive
                            },
                            contentDescription = null,
                            tint = if (reminder.isActive) accent else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = reminder.title.removePrefix("یادآوری: ").trim(),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (reminder.isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isUrgentOrImportant) FontWeight.Bold else FontWeight.SemiBold,
                        textDecoration = if (!reminder.isActive) TextDecoration.LineThrough else TextDecoration.None
                    )
                    if (!linkedTaskTitle.isNullOrBlank()) {
                        Text(
                            text = "متصل به کار: $linkedTaskTitle",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("edit_reminder_${reminder.id}")
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "ویرایش یادآور", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (reminder.message.isNotBlank()) {
                Text(
                    text = reminder.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    color = accent.copy(alpha = 0.16f),
                    contentColor = accent,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "${prefs.priorityLabel(prio)}${if (reminder.isImportant) " • ویژه" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = JalaliCalendar.formatRelativeDateTimeFa(
                            reminder.triggerAtUtc,
                            timeZoneId = prefs.timeZoneId,
                            usePersianDigits = prefs.usePersianDigits
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = alertMode.labelFa,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                if (repeatRule != RecurrenceRule.NONE) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = repeatRule.formatFa(reminder.repeatInterval, prefs.usePersianDigits),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (reminder.isActive && reminder.isSnoozed) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("reminder_snoozed_badge_${reminder.id}")
                    ) {
                        Text(
                            text = "به تعویق افتاده",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (isOverdueReminder) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "گذشته از موعد",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (isInexactSchedule) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("reminder_inexact_badge_${reminder.id}")
                    ) {
                        Text(
                            text = "تقریبی (احتمال تاخیر)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (isFailedSchedule) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("reminder_failed_badge_${reminder.id}")
                    ) {
                        Text(
                            text = "خطا در زمان‌بندی",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            if ((isInexactSchedule || isFailedSchedule) && reminder.lastScheduleError.isNotBlank()) {
                Text(
                    text = reminder.lastScheduleError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = onToggleActive,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        if (reminder.isActive) Icons.Rounded.Alarm else Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (reminder.isActive) "غیرفعال‌سازی" else "فعال‌سازی مجدد")
                }
                Row {
                    IconButton(
                        onClick = onSnooze,
                        enabled = reminder.isActive,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("snooze_reminder_${reminder.id}")
                    ) {
                        Icon(
                            Icons.Rounded.Snooze,
                            contentDescription = "تعویق ۱۵ دقیقه",
                            tint = if (reminder.isActive) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                            }
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("delete_reminder_${reminder.id}")
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف یادآور", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
