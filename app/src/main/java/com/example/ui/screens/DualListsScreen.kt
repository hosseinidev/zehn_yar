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
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDarkHero
import com.example.ui.theme.isClayDarkTheme
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor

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
    onActiveTabChanged: ((Boolean) -> Unit)? = null,
    onDismissAiError: (() -> Unit)? = null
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
    var selectedListKey by rememberSaveable {
        mutableStateOf(
            if (initialShowReminders) "__REMINDERS__"
            else displayLists.firstOrNull()?.listKey ?: TaskListType.PRIMARY_FOCUS.name
        )
    }
    LaunchedEffect(initialShowReminders) {
        if (initialShowReminders) {
            selectedListKey = "__REMINDERS__"
        } else if (selectedListKey == "__REMINDERS__") {
            selectedListKey = displayLists.firstOrNull()?.listKey ?: TaskListType.PRIMARY_FOCUS.name
        }
    }
    LaunchedEffect(displayLists) {
        if (selectedListKey != "__REMINDERS__" && displayLists.none { it.listKey == selectedListKey }) {
            selectedListKey = displayLists.firstOrNull()?.listKey ?: TaskListType.PRIMARY_FOCUS.name
        }
    }
    var selectedCategory by rememberSaveable { mutableStateOf("ALL") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf("ACTIVE") } // ACTIVE, URGENT, DONE
    var reminderFilterMode by rememberSaveable { mutableStateOf("ACTIVE") } // ACTIVE, ALL, INACTIVE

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

    val filteredReminders = remember(uiState.reminders, reminderFilterMode) {
        when (reminderFilterMode) {
            "ACTIVE" -> uiState.reminders.filter { it.isActive }
            "INACTIVE" -> uiState.reminders.filter { !it.isActive }
            else -> uiState.reminders
        }
    }
    val importantReminders = remember(filteredReminders) {
        filteredReminders.filter { rem ->
            val p = runCatching { TaskPriority.valueOf(rem.priority) }.getOrDefault(TaskPriority.HIGH)
            rem.isImportant || p == TaskPriority.URGENT || p == TaskPriority.HIGH
        }.sortedBy { it.triggerAtUtc }
    }
    val normalReminders = remember(filteredReminders) {
        filteredReminders.filter { rem ->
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

            val isDark = isClayDarkTheme()
            val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
            // Horizontal Clay Pill Tabs for Custom Lists + Reminders
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                itemsIndexed(displayLists, key = { _, l -> l.listKey }) { index, list ->
                    val selected = !isRemindersTab && activeList.listKey == list.listKey
                    ClayPill(
                        color = activeViolet,
                        selected = selected,
                        onClick = { selectedListKey = list.listKey },
                        modifier = Modifier.testTag("dual_list_tab_$index")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ClayDotBadge(
                                color = if (selected) Color.White else Color(list.colorHex),
                                size = 10.dp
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
                    val remCountLabel = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(remCount.toString()) else remCount.toString()
                    ClayPill(
                        color = activeViolet,
                        selected = isRemindersTab,
                        onClick = { selectedListKey = "__REMINDERS__" },
                        modifier = Modifier.testTag("dual_list_tab_reminders")
                    ) {
                        Text(
                            text = "یادآورها ($remCountLabel)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isRemindersTab) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            uiState.aiErrorMessage?.takeIf { it.isNotBlank() }?.let { errMsg ->
                Spacer(Modifier.height(8.dp))
                ClayInsetWell(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("dual_lists_ai_error_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = errMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        if (onDismissAiError != null) {
                            androidx.compose.material3.TextButton(
                                onClick = onDismissAiError,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("بستن")
                            }
                        }
                    }
                }
            }
        }

        if (!isRemindersTab) {
            item(key = "filters", contentType = "filters") {
                val isDark = isClayDarkTheme()
                val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
                ClayCard(
                    shape = RoundedCornerShape(24.dp),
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
                        ClayInsetWell(
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            "جست‌وجو در این فهرست...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    BasicTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        // Category filter row
                        if (uiState.categories.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                item(key = "cat_all") {
                                    ClayPill(
                                        selected = selectedCategory == "ALL",
                                        color = activeViolet,
                                        minHeight = 40.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        onClick = { selectedCategory = "ALL" }
                                    ) {
                                        Text("همه دسته‌ها", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                items(uiState.categories, key = { "cat_${it.id}" }) { cat ->
                                    val catSelected = selectedCategory == cat.name
                                    ClayPill(
                                        selected = catSelected,
                                        color = activeViolet,
                                        minHeight = 40.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        onClick = { selectedCategory = cat.name }
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ClayDotBadge(
                                                color = if (catSelected) Color.White else Color(cat.colorHex),
                                                size = 8.dp
                                            )
                                            Text(cat.name, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf("ACTIVE" to "کارهای باز", "URGENT" to "مهم و فوری", "DONE" to "انجام‌شده").forEach { (key, label) ->
                                ClayPill(
                                    selected = filterMode == key,
                                    color = activeViolet,
                                    minHeight = 40.dp,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    onClick = { filterMode = key }
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            ClayPrimaryButton(
                                onClick = { onOpenAddTask(activeList.listKey) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("add_task_in_list_button")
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
                val isDark = isClayDarkTheme()
                val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "یادآورهای زمان‌بندی‌شده (با اولویت و هشدار سفارشی)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 180.dp)
                        )
                        ClayPrimaryButton(
                            onClick = onOpenAddReminder,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("add_reminder_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("یادآوری")
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val activeRemCount = uiState.reminders.count { it.isActive }
                        val allRemCount = uiState.reminders.size
                        val inactiveRemCount = uiState.reminders.count { !it.isActive }
                        fun fmt(n: Int): String =
                            if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(n.toString()) else n.toString()
                        listOf(
                            "ACTIVE" to "فعال‌ها (${fmt(activeRemCount)})",
                            "ALL" to "همه (${fmt(allRemCount)})",
                            "INACTIVE" to "غیرفعال‌ها (${fmt(inactiveRemCount)})"
                        ).forEach { (key, label) ->
                            ClayPill(
                                selected = reminderFilterMode == key,
                                color = activeViolet,
                                minHeight = 40.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = { reminderFilterMode = key },
                                modifier = Modifier.testTag("reminder_filter_${key.lowercase()}")
                            ) {
                                Text(label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            if (filteredReminders.isEmpty()) {
                item(key = "empty_reminders", contentType = "empty") {
                    CalmEmptyState(
                        title = when (reminderFilterMode) {
                            "ACTIVE" -> "یادآوری فعالی تنظیم نشده"
                            "INACTIVE" -> "یادآور غیرفعالی وجود ندارد"
                            else -> "هنوز یادآوری ثبت نشده"
                        },
                        subtitle = if (reminderFilterMode == "ACTIVE" && uiState.reminders.any { !it.isActive }) {
                            "یادآورهای غیرفعال یا گذشته در بخش «همه» و «غیرفعال‌ها» در دسترس هستند."
                        } else {
                            "برای هر کار یا به صورت مستقل می‌توانی چند یادآور با اولویت و صدای متفاوت بسازی."
                        },
                        actionLabel = "تنظیم یادآوری",
                        onAction = onOpenAddReminder
                    )
                }
            } else {
                if (importantReminders.isNotEmpty()) {
                    item(key = "urgent_rem_section", contentType = "section_header") {
                        val isDark = isClayDarkTheme()
                        val impCountStr = if (prefs.usePersianDigits) {
                            JalaliCalendar.toPersianDigits(importantReminders.size.toString())
                        } else {
                            importantReminders.size.toString()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ClayDotBadge(
                                color = if (isDark) ClayCoralDark else ClayCoral,
                                size = 24.dp,
                                icon = Icons.Rounded.PriorityHigh,
                                contentDescription = null
                            )
                            Text(
                                text = "یادآورهای فوری و مهم ($impCountStr)",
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
                        val normCountStr = if (prefs.usePersianDigits) {
                            JalaliCalendar.toPersianDigits(normalReminders.size.toString())
                        } else {
                            normalReminders.size.toString()
                        }
                        Text(
                            text = "سایر یادآورها ($normCountStr)",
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
