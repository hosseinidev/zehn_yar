package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.components.CalmEmptyState
import com.example.ui.theme.LiquidGlassPill

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualListsScreen(
    uiState: MainUiState,
    initialShowReminders: Boolean = false,
    onToggleTaskDone: (TaskEntity) -> Unit,
    onEditTask: (TaskEntity) -> Unit,
    onMoveToList: (TaskEntity, String) -> Unit,
    onMoveToCategory: (TaskEntity, String) -> Unit,
    onPostponeTask: (TaskEntity) -> Unit,
    onDeleteTask: (Long) -> Unit,
    onAddSubStep: (Long, String) -> Unit,
    onToggleSubStep: (SubStepEntity) -> Unit,
    onBreakDownWithAi: (TaskEntity) -> Unit,
    onOpenListsManager: () -> Unit,
    onOpenAddTask: (String) -> Unit,
    onOpenAddReminder: () -> Unit,
    onEditReminder: (ReminderEntity) -> Unit,
    onToggleReminderActive: (ReminderEntity) -> Unit,
    onSnoozeReminder: (ReminderEntity) -> Unit,
    onDeleteReminder: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onActiveTabChanged: ((Boolean) -> Unit)? = null
) {
    val prefs = uiState.prefs
    val displayLists = remember(uiState.customLists, prefs.listOneTitle, prefs.listTwoTitle) {
        if (uiState.customLists.isNotEmpty()) {
            uiState.customLists
        } else {
            listOf(
                CustomTaskListEntity(
                    id = 1L,
                    listKey = TaskListType.PRIMARY_FOCUS.name,
                    title = prefs.listOneTitle,
                    subtitle = prefs.listOneSubtitle,
                    colorHex = 0xFF2563EBL,
                    sortOrder = 0,
                    isDefault = true
                ),
                CustomTaskListEntity(
                    id = 2L,
                    listKey = TaskListType.BACKLOG_LIFE.name,
                    title = prefs.listTwoTitle,
                    subtitle = prefs.listTwoSubtitle,
                    colorHex = 0xFF0D9488L,
                    sortOrder = 1,
                    isDefault = true
                )
            )
        }
    }

    val nowUtc = uiState.currentTimeUtc
    var selectedListKey by rememberSaveable(initialShowReminders) {
        mutableStateOf(
            if (initialShowReminders) "__REMINDERS__"
            else displayLists.firstOrNull()?.listKey ?: TaskListType.PRIMARY_FOCUS.name
        )
    }
    LaunchedEffect(displayLists) {
        if (selectedListKey != "__REMINDERS__" && displayLists.none { it.listKey == selectedListKey }) {
            selectedListKey = displayLists.firstOrNull()?.listKey ?: TaskListType.PRIMARY_FOCUS.name
        }
    }
    var selectedCategory by rememberSaveable { mutableStateOf("ALL") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf("ACTIVE") } // ACTIVE, URGENT, DONE

    val isRemindersTab = selectedListKey == "__REMINDERS__"
    LaunchedEffect(isRemindersTab) {
        onActiveTabChanged?.invoke(isRemindersTab)
    }
    val activeList = remember(displayLists, selectedListKey) {
        displayLists.firstOrNull { it.listKey == selectedListKey } ?: displayLists.first()
    }
    val taskTitleById = remember(uiState.tasks) {
        uiState.tasks.associateBy({ it.id }, { it.title })
    }

    val filteredTasks = remember(
        uiState.tasks,
        activeList.listKey,
        selectedCategory,
        searchQuery,
        filterMode,
        prefs.prioritizeUrgentFirst
    ) {
        val normQuery = com.example.core.ai.PersianTextNormalizer.normalizeForSearch(searchQuery)
        val base = uiState.tasks.filter { t ->
            val matchesList = t.listType == activeList.listKey
            val matchesCat = selectedCategory == "ALL" || t.category == selectedCategory
            val matchesQuery = normQuery.isBlank() ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(t.title).contains(normQuery) ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(t.category).contains(normQuery) ||
                com.example.core.ai.PersianTextNormalizer.normalizeForSearch(t.description).contains(normQuery)
            val matchesFilter = when (filterMode) {
                "URGENT" -> t.status != TaskStatus.DONE.name &&
                    (t.priority == TaskPriority.URGENT.name || t.priority == TaskPriority.HIGH.name)
                "DONE" -> t.status == TaskStatus.DONE.name
                else -> t.status != TaskStatus.DONE.name
            }
            matchesList && matchesCat && matchesQuery && matchesFilter
        }
        if (prefs.prioritizeUrgentFirst) {
            base.sortedByDescending { t ->
                runCatching { TaskPriority.valueOf(t.priority).weight }.getOrDefault(2)
            }
        } else {
            base
        }
    }

    val importantReminders = remember(uiState.reminders) {
        uiState.reminders.filter { rem ->
            val p = runCatching { TaskPriority.valueOf(rem.priority) }.getOrDefault(TaskPriority.HIGH)
            rem.isImportant || p == TaskPriority.URGENT || p == TaskPriority.HIGH
        }.sortedBy { it.triggerAtUtc }
    }
    val normalReminders = remember(uiState.reminders) {
        uiState.reminders.filter { rem ->
            val p = runCatching { TaskPriority.valueOf(rem.priority) }.getOrDefault(TaskPriority.HIGH)
            !rem.isImportant && p != TaskPriority.URGENT && p != TaskPriority.HIGH
        }.sortedBy { it.triggerAtUtc }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("dual_lists_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + List/Category Manager
        item(key = "header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "فهرست‌ها، دسته‌ها و یادآورها",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isRemindersTab) {
                            "مدیریت هوشمند یادآورهای مهم و زمان‌بندی دقیق"
                        } else {
                            activeList.subtitle.ifBlank { "سازمان‌دهی وظایف با اولویت شفاف" }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onOpenListsManager,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("rename_dual_lists_button")
                ) {
                    Icon(
                        Icons.Rounded.Category,
                        contentDescription = "مدیریت فهرست‌ها و دسته‌بندی‌ها",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            // Horizontal Liquid Glass Tabs for Custom Lists + Reminders
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                itemsIndexed(displayLists, key = { _, l -> l.listKey }) { index, list ->
                    val selected = !isRemindersTab && activeList.listKey == list.listKey
                    LiquidGlassPill(
                        color = Color(list.colorHex),
                        selected = selected,
                        onClick = { selectedListKey = list.listKey },
                        modifier = Modifier.testTag("dual_list_tab_$index")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(Color(list.colorHex))
                            )
                            Text(
                                text = list.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                item(key = "tab_reminders") {
                    val remCount = uiState.reminders.count { it.isActive }
                    LiquidGlassPill(
                        color = MaterialTheme.colorScheme.tertiary,
                        selected = isRemindersTab,
                        onClick = { selectedListKey = "__REMINDERS__" },
                        modifier = Modifier.testTag("dual_list_tab_reminders")
                    ) {
                        Text(
                            text = "یادآورها (${JalaliCalendar.toPersianDigits(remCount.toString())})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isRemindersTab) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (!isRemindersTab) {
            item(key = "filters", contentType = "filters") {
                com.example.ui.theme.LiquidGlassCard(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    "جست‌وجو در این فهرست...",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Category filter row
                        if (uiState.categories.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                item(key = "cat_all") {
                                    FilterChip(
                                        selected = selectedCategory == "ALL",
                                        onClick = { selectedCategory = "ALL" },
                                        label = { Text("همه دسته‌ها") }
                                    )
                                }
                                items(uiState.categories, key = { "cat_${it.id}" }) { cat ->
                                    FilterChip(
                                        selected = selectedCategory == cat.name,
                                        onClick = { selectedCategory = cat.name },
                                        leadingIcon = {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(cat.colorHex))
                                            )
                                        },
                                        label = { Text(cat.name) }
                                    )
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            Button(
                                onClick = { onOpenAddTask(activeList.listKey) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("add_task_in_list_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("افزودن کار")
                            }
                        }
                    }
                }
            }

            if (filteredTasks.isEmpty()) {
                item(key = "empty_tasks", contentType = "empty") {
                    CalmEmptyState(
                        title = "این فهرست فعلاً خلوت است",
                        subtitle = "با دکمه زیر تاریخ، ساعت، تکرار، دسته و یادآورهای دقیق ثبت کن.",
                        actionLabel = "ثبت کار جدید",
                        onAction = { onOpenAddTask(activeList.listKey) }
                    )
                }
            } else {
                items(
                    items = filteredTasks,
                    key = { "task_${it.id}" },
                    contentType = { "task" }
                ) { task ->
                    TaskExpandableCard(
                        task = task,
                        prefs = prefs,
                        nowUtc = nowUtc,
                        customLists = displayLists,
                        categories = uiState.categories,
                        subSteps = uiState.subStepsByTask[task.id].orEmpty(),
                        attachedReminders = uiState.remindersByTaskId[task.id].orEmpty(),
                        onToggleDone = { onToggleTaskDone(task) },
                        onEditTask = { onEditTask(task) },
                        onMoveToList = { targetKey -> onMoveToList(task, targetKey) },
                        onMoveToCategory = { targetCat -> onMoveToCategory(task, targetCat) },
                        onPostpone = { onPostponeTask(task) },
                        onDelete = { onDeleteTask(task.id) },
                        onAddSubStep = { stepTitle -> onAddSubStep(task.id, stepTitle) },
                        onToggleSubStep = onToggleSubStep,
                        onBreakDownAi = { onBreakDownWithAi(task) }
                    )
                }
            }
        } else {
            item(key = "reminders_header", contentType = "reminders_header") {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "یادآورهای زمان‌بندی‌شده (با اولویت و هشدار سفارشی)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(min = 180.dp)
                    )
                    Button(
                        onClick = onOpenAddReminder,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_reminder_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("یادآوری")
                    }
                }
            }

            if (uiState.reminders.isEmpty()) {
                item(key = "empty_reminders", contentType = "empty") {
                    CalmEmptyState(
                        title = "یادآوری فعالی تنظیم نشده",
                        subtitle = "برای هر کار یا به صورت مستقل می‌توانی چند یادآور با اولویت و صدای متفاوت بسازی.",
                        actionLabel = "تنظیم یادآوری",
                        onAction = onOpenAddReminder
                    )
                }
            } else {
                if (importantReminders.isNotEmpty()) {
                    item(key = "urgent_rem_section", contentType = "section_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.PriorityHigh, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(
                                text = "یادآورهای فوری و مهم (${JalaliCalendar.toPersianDigits(importantReminders.size.toString())})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    items(
                        items = importantReminders,
                        key = { "imp_${it.id}" },
                        contentType = { "reminder_urgent" }
                    ) { rem ->
                        ReminderGlassCard(
                            reminder = rem,
                            linkedTaskTitle = rem.taskId?.let { taskTitleById[it] },
                            prefs = prefs,
                            nowUtc = nowUtc,
                            onEdit = { onEditReminder(rem) },
                            onToggleActive = { onToggleReminderActive(rem) },
                            onSnooze = { onSnoozeReminder(rem) },
                            onDelete = { onDeleteReminder(rem.id) }
                        )
                    }
                }

                if (normalReminders.isNotEmpty()) {
                    item(key = "normal_rem_section", contentType = "section_header") {
                        Text(
                            text = "سایر یادآورها (${JalaliCalendar.toPersianDigits(normalReminders.size.toString())})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp)
                        )
                    }
                    items(
                        items = normalReminders,
                        key = { "norm_${it.id}" },
                        contentType = { "reminder_normal" }
                    ) { rem ->
                        ReminderGlassCard(
                            reminder = rem,
                            linkedTaskTitle = rem.taskId?.let { taskTitleById[it] },
                            prefs = prefs,
                            nowUtc = nowUtc,
                            onEdit = { onEditReminder(rem) },
                            onToggleActive = { onToggleReminderActive(rem) },
                            onSnooze = { onSnoozeReminder(rem) },
                            onDelete = { onDeleteReminder(rem.id) }
                        )
                    }
                }
            }
        }

        item(key = "bottom_spacer") { Spacer(Modifier.height(76.dp)) }
    }
}
