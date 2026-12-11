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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.components.AdhdFocusTimerDialog
import com.example.ui.components.CalmEmptyState
import com.example.ui.theme.LiquidGlassCard
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PriorityHigh

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayScreen(
    uiState: MainUiState,
    isSignedIn: Boolean = false,
    onOpenAssistant: () -> Unit,
    onOpenNotes: () -> Unit = {},
    onOpenLists: () -> Unit = {},
    onOpenReminders: () -> Unit = onOpenLists,
    onOpenQuickAddNote: () -> Unit = {},
    onOpenInsights: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQuickAddTask: () -> Unit,
    onEditTask: (TaskEntity) -> Unit = {},
    onEditReminder: (ReminderEntity) -> Unit = {},
    onSelectEnergy: (EnergyLevel) -> Unit,
    onRegeneratePlan: () -> Unit,
    onTogglePlanSlot: (DailyPlanSlotEntity) -> Unit,
    onToggleTaskDone: (TaskEntity) -> Unit,
    onPostponeOverdue: () -> Unit,
    onLogFocusMinutes: (String, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs = uiState.prefs
    val nowUtc = remember(uiState.tasks, uiState.reminders, prefs.timeZoneId) {
        System.currentTimeMillis()
    }
    val jalaliToday = remember(prefs.timeZoneId, nowUtc) {
        JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
    }

    val activeTasks = remember(uiState.tasks, prefs.prioritizeUrgentFirst) {
        val base = uiState.tasks.filter { it.status != TaskStatus.DONE.name }
        if (prefs.prioritizeUrgentFirst) {
            base.sortedByDescending { t ->
                runCatching { TaskPriority.valueOf(t.priority).weight }.getOrDefault(2)
            }
        } else {
            base
        }
    }
    val doneTodayCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status == TaskStatus.DONE.name }
    }
    val overdueTasks = remember(activeTasks, nowUtc) {
        activeTasks.filter {
            (it.scheduledAtUtc != null && it.scheduledAtUtc < nowUtc) ||
                (it.deadlineUtc != null && it.deadlineUtc < nowUtc)
        }
    }
    val upcomingReminders = remember(uiState.reminders, nowUtc) {
        uiState.reminders
            .filter { it.isActive && !it.isFired && it.triggerAtUtc > nowUtc }
            .sortedBy { it.triggerAtUtc }
    }
    val nextActionTask = activeTasks.firstOrNull()
    val nextSubSteps = nextActionTask?.let { uiState.subStepsByTask[it.id].orEmpty() }.orEmpty()
    val nextStepText = nextSubSteps.firstOrNull { !it.isDone }?.title
        ?: nextActionTask?.nextStepHint?.takeIf { it.isNotBlank() }

    var focusTimerTaskTitle by remember { mutableStateOf<String?>(null) }

    focusTimerTaskTitle?.let { title ->
        AdhdFocusTimerDialog(
            taskTitle = title,
            onDismiss = { focusTimerTaskTitle = null },
            onCompleteSession = { mins -> onLogFocusMinutes(title, mins) }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("today_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Aurora Gradient Hero Card with Jalali Date, Insights & Settings buttons
        item(key = "hero_card") {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary
                                )
                            )
                        )
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = Color.White.copy(alpha = 0.20f),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = jalaliToday.formatFa(prefs.usePersianDigits),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(
                                    onClick = onOpenSettings,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.18f))
                                        .testTag("cloud_sync_status_button")
                                ) {
                                    Icon(
                                        imageVector = if (isSignedIn) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                        contentDescription = if (isSignedIn) "همگام‌سازی ابری فعال" else "حالت محلی • ذخیره ابری اختیاری",
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = onOpenInsights,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.18f))
                                        .testTag("open_insights_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.Insights,
                                        contentDescription = "روند و حافظه",
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = onOpenSettings,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.18f))
                                        .testTag("open_settings_button")
                                ) {
                                    Icon(
                                        Icons.Rounded.Settings,
                                        contentDescription = "تنظیمات",
                                        tint = Color.White
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = prefs.heroGreetingTitle.ifBlank { "ذهن‌یار کنار توست" },
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = prefs.heroGreetingSubtitle.ifBlank { "فقط قدم بعدی مهم است؛ بقیه افکار را به من بسپار." },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.90f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            HeroPillStat(
                                label = "کار باز",
                                value = JalaliCalendar.toPersianDigits(activeTasks.size.toString()),
                                modifier = Modifier.weight(1f)
                            )
                            HeroPillStat(
                                label = "تکمیل‌شده",
                                value = JalaliCalendar.toPersianDigits(doneTodayCount.toString()),
                                modifier = Modifier.weight(1f)
                            )
                            HeroPillStat(
                                label = "انرژی",
                                value = prefs.currentEnergyLevel.labelFa,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // 2. Quick Talk-to-Assistant Launch Card
        item(key = "talk_card") {
            LiquidGlassCard(
                onClick = onOpenAssistant,
                elevated = true,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .testTag("today_talk_assistant_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "با دستیار صحبت کن یا بنویس...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "«فردا ساعت ۱۰ جلسه دارم، یادم بنداز گزارش بنویسم»",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Mic,
                            contentDescription = "ورودی صوتی",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        // 2.5 Quick Notes & Brain-Dump Card
        item(key = "notes_card") {
            val latestNote = uiState.notes.firstOrNull()
            LiquidGlassCard(
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .testTag("today_notes_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.EditNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "یادداشت‌ها و افکار لحظه‌ای",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (latestNote != null) {
                                        "آخرین یادداشت: ${latestNote.title}"
                                    } else {
                                        "ایده‌ها و افکار پراکنده را قبل از فراموشی سریع ثبت کن."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "${JalaliCalendar.toPersianDigits(uiState.notes.size.toString())} مورد",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onOpenQuickAddNote,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("today_quick_add_note_button")
                        ) {
                            Text("ثبت یادداشت")
                        }
                        OutlinedButton(
                            onClick = onOpenNotes,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("today_open_notes_button")
                        ) {
                            Text("بخش یادداشت‌ها")
                        }
                    }
                }
            }
        }

        // 3. Energy Check-in
        item(key = "energy_card") {
            LiquidGlassCard(
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "الان سطح انرژیت چطوره؟",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EnergyLevel.entries.forEach { level ->
                            val selected = prefs.currentEnergyLevel == level
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectEnergy(level) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                label = { Text(level.labelFa) },
                                modifier = Modifier.testTag("energy_chip_${level.name}")
                            )
                        }
                    }
                }
            }
        }

        // 4. Single Next Right Action Card
        item(key = "next_action_card") {
            if (nextActionTask != null) {
                LiquidGlassCard(
                    elevated = true,
                    accentColor = MaterialTheme.colorScheme.primary,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "قدم بعدی پیشنهادی",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                nextActionTask.estimatedMinutes?.let { mins ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = "${JalaliCalendar.toPersianDigits(mins.toString())} دقیقه",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onEditTask(nextActionTask) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "ویرایش کار", modifier = Modifier.size(20.dp))
                                }
                            }
                        }

                        Text(
                            text = nextActionTask.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )

                        if (!nextStepText.isNullOrBlank()) {
                            Text(
                                text = "شروع از: $nextStepText",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { focusTimerTaskTitle = nextActionTask.title },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("start_focus_timer_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("شروع ۵ دقیقه‌ای")
                            }
                            OutlinedButton(
                                onClick = { onToggleTaskDone(nextActionTask) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("complete_next_task_button")
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("انجام شد")
                            }
                        }
                    }
                }
            } else {
                CalmEmptyState(
                    title = "ذهنت آزاد و لیست امروز خلوت است!",
                    subtitle = "هر زمان کاری به ذهنت رسید، کافیست به دستیار بگویی یا با دکمه زیر ثبت کنی.",
                    actionLabel = "ثبت اولین کار",
                    onAction = onOpenQuickAddTask
                )
            }
        }

        // 5. Gentle Overdue Notice
        if (overdueTasks.isNotEmpty()) {
            item(key = "overdue_card") {
                LiquidGlassCard(
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    elevated = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "${JalaliCalendar.toPersianDigits(overdueTasks.size.toString())} کار از زمان قبلی مانده",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "بدون استرس می‌توانی به فردا منتقلشان کنی.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        TextButton(
                            onClick = onPostponeOverdue,
                            modifier = Modifier.testTag("postpone_overdue_button")
                        ) {
                            Text("انتقال به فردا")
                        }
                    }
                }
            }
        }

        // 5.5 Upcoming Reminders Preview (highlighting Urgent & Important)
        if (upcomingReminders.isNotEmpty()) {
            item(key = "upcoming_reminders_card") {
                val hasUrgentReminder = upcomingReminders.any {
                    it.isImportant || it.priority == TaskPriority.URGENT.name || it.priority == TaskPriority.HIGH.name
                }
                val sortedUpcoming = upcomingReminders.sortedWith(
                    compareByDescending<ReminderEntity> {
                        it.isImportant || it.priority == TaskPriority.URGENT.name || it.priority == TaskPriority.HIGH.name
                    }.thenBy { it.triggerAtUtc }
                )
                LiquidGlassCard(
                    onClick = onOpenReminders,
                    accentColor = if (hasUrgentReminder) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    elevated = hasUrgentReminder,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("today_upcoming_reminders_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    if (hasUrgentReminder) Icons.Rounded.PriorityHigh else Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (hasUrgentReminder) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "یادآورهای پیش‌رو (${JalaliCalendar.toPersianDigits(upcomingReminders.size.toString())})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "مدیریت یادآورها",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        sortedUpcoming.take(3).forEach { rem ->
                            val isUrg = rem.isImportant || rem.priority == TaskPriority.URGENT.name
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (isUrg) "★ " else "• "}${rem.title.removePrefix("یادآوری: ").trim()}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isUrg) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isUrg) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1
                                )
                                Spacer(Modifier.width(8.dp))
                                TextButton(onClick = { onEditReminder(rem) }) {
                                    Text(
                                        text = JalaliCalendar.formatRelativeDateTimeFa(
                                            rem.triggerAtUtc,
                                            nowUtc,
                                            prefs.timeZoneId,
                                            prefs.usePersianDigits
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isUrg) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Adaptive Daily Plan Header
        item(key = "plan_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "برنامه تطبیقی امروز",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = onRegeneratePlan,
                    modifier = Modifier.testTag("regenerate_plan_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("چینش هوشمند")
                }
            }
        }

        if (uiState.todayPlanSlots.isEmpty()) {
            item(key = "empty_plan") {
                LiquidGlassCard(
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "هنوز برنامه زمانی امروز چیده نشده است.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onRegeneratePlan, shape = RoundedCornerShape(14.dp)) {
                            Text("ساخت برنامه متعادل امروز")
                        }
                    }
                }
            }
        } else {
            items(uiState.todayPlanSlots, key = { it.id }, contentType = { "plan_slot" }) { slot ->
                DailyPlanSlotCard(
                    slot = slot,
                    usePersianDigits = prefs.usePersianDigits,
                    onToggle = { onTogglePlanSlot(slot) }
                )
            }
        }

        item(key = "today_bottom_spacer") { Spacer(Modifier.height(76.dp)) }
    }
}

@Composable
private fun HeroPillStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.White.copy(alpha = 0.16f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.88f)
            )
        }
    }
}

@Composable
private fun DailyPlanSlotCard(
    slot: DailyPlanSlotEntity,
    usePersianDigits: Boolean,
    onToggle: () -> Unit
) {
    val isBreak = slot.slotType == "BREAK"
    val isFixed = slot.slotType == "FIXED_EVENT"
    val timeLabel = JalaliCalendar.formatMinutesOfDay(slot.startMinuteOfDay, usePersianDigits)
    val durLabel = JalaliCalendar.toPersianDigits(slot.durationMinutes.toString())

    LiquidGlassCard(
        onClick = { if (!isBreak) onToggle() },
        accentColor = if (slot.isCompleted) MaterialTheme.colorScheme.secondary else null,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(64.dp)
            ) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$durLabel د",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = slot.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (slot.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                )
                if (slot.reasonFa.isNotBlank()) {
                    Text(
                        text = slot.reasonFa,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                imageVector = when {
                    isBreak -> Icons.Rounded.Coffee
                    isFixed -> Icons.Rounded.Lock
                    slot.isCompleted -> Icons.Rounded.CheckCircle
                    else -> Icons.Rounded.Schedule
                },
                contentDescription = null,
                tint = if (slot.isCompleted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
