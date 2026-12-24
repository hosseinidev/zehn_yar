package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Upcoming
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.ui.theme.LiquidGlassPill
import com.example.ui.theme.liquidGlassBorder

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
    onShiftPlanSlot: (DailyPlanSlotEntity, Int) -> Unit = { _, _ -> },
    onMoveSlotToTomorrow: (DailyPlanSlotEntity) -> Unit = {},
    onToggleTaskDone: (TaskEntity) -> Unit,
    onPostponeOverdue: () -> Unit,
    onLogFocusMinutes: (String, Int) -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
    onOpenExactAlarmSettings: () -> Unit = {},
    onOpenBatteryOptimizationSettings: () -> Unit = {},
    onOpenFullScreenIntentSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val prefs = uiState.prefs
    val nowUtc = uiState.currentTimeUtc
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
    val todayFocusCandidates = remember(
        uiState.tasks,
        nowUtc,
        prefs.timeZoneId,
        prefs.prioritizeUrgentFirst
    ) {
        com.example.planner.AdaptivePlannerEngine.selectTodayFocusCandidates(
            tasks = uiState.tasks,
            nowUtc = nowUtc,
            timeZoneId = prefs.timeZoneId,
            prioritizeUrgentFirst = prefs.prioritizeUrgentFirst
        )
    }
    val doneTodayCount = remember(uiState.tasks, nowUtc, prefs.timeZoneId) {
        com.example.planner.AdaptivePlannerEngine.countCompletedToday(
            tasks = uiState.tasks,
            nowUtc = nowUtc,
            timeZoneId = prefs.timeZoneId
        )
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
    val nextActionTask = todayFocusCandidates.firstOrNull()
    val nextSubSteps = nextActionTask?.let { uiState.subStepsByTask[it.id].orEmpty() }.orEmpty()
    val nextStepText = nextSubSteps.firstOrNull { !it.isDone }?.title
        ?: nextActionTask?.nextStepHint?.takeIf { it.isNotBlank() }
    val tasksById = remember(uiState.tasks) { uiState.tasks.associateBy { it.id } }
    val nowMinutesOfDay = remember(nowUtc, prefs.timeZoneId) {
        val (h, m) = JalaliCalendar.getLocalTimeParts(nowUtc, prefs.timeZoneId)
        h * 60 + m
    }
    val nonBreakSlots = remember(uiState.todayPlanSlots) {
        uiState.todayPlanSlots.filter { it.slotType != "BREAK" }
    }
    val completedSlotsCount = remember(nonBreakSlots) {
        nonBreakSlots.count { it.isCompleted }
    }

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
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Aurora Luminous Glass Hero Card
        item(key = "hero_card") {
            val heroShape = RoundedCornerShape(26.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .clip(heroShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF1D4ED8),
                                Color(0xFF0E7490),
                                Color(0xFF0F766E)
                            )
                        )
                    )
                    .border(
                        BorderStroke(
                            1.25.dp,
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.55f),
                                    Color.White.copy(alpha = 0.14f)
                                )
                            )
                        ),
                        heroShape
                    )
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = Color.White.copy(alpha = 0.18f),
                            contentColor = Color.White,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = jalaliToday.formatFa(prefs.usePersianDigits),
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HeroActionGlassIcon(
                                onClick = onOpenSettings,
                                icon = if (isSignedIn) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                contentDescription = if (isSignedIn) "همگام‌سازی ابری فعال" else "حالت محلی • ذخیره ابری اختیاری",
                                testTag = "cloud_sync_status_button"
                            )
                            HeroActionGlassIcon(
                                onClick = onOpenInsights,
                                icon = Icons.Rounded.Insights,
                                contentDescription = "روند و حافظه",
                                testTag = "open_insights_button"
                            )
                            HeroActionGlassIcon(
                                onClick = onOpenSettings,
                                icon = Icons.Rounded.Settings,
                                contentDescription = "تنظیمات",
                                testTag = "open_settings_button"
                            )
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
                            color = Color.White.copy(alpha = 0.92f)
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

        // 1.5 Lockscreen / Exact Alarm Readiness Banner
        val hasInexactActiveReminders = uiState.reminders.any { it.isActive && it.schedulingState == "SCHEDULED_INEXACT" }
        val hasFailedActiveReminders = uiState.reminders.any { it.isActive && it.schedulingState == "FAILED" }
        if ((uiState.reminders.any { it.isActive } && !uiState.reminderCapabilities.isFullyReadyForLockScreen) ||
            hasInexactActiveReminders || hasFailedActiveReminders
        ) {
            val caps = uiState.reminderCapabilities
            item(key = "lockscreen_capability_warning") {
                LiquidGlassCard(
                    accentColor = MaterialTheme.colorScheme.error,
                    elevated = true,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("lockscreen_capability_warning_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "برای زنگ خوردن یادآورها روی صفحه خاموش و قفل:",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (hasInexactActiveReminders || hasFailedActiveReminders) {
                            Text(
                                text = if (hasFailedActiveReminders) {
                                    "هشدار: یک یا چند یادآور با خطای زمان‌بندی مواجه شده‌اند یا در حالت تقریبی هستند."
                                } else {
                                    "هشدار: یادآورهای فعال شما فعلاً در حالت «تقریبی» تنظیم شده‌اند و ممکن است سر وقت زنگ نزنند."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("today_inexact_warning_text")
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!caps.postNotificationsGranted) {
                                OutlinedButton(
                                    onClick = onRequestNotificationPermission,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fix_notification_permission_button")
                                ) {
                                    Text("فعال‌سازی مجوز اعلان")
                                }
                            }
                            if (!caps.exactAlarmsAllowed) {
                                OutlinedButton(
                                    onClick = onOpenExactAlarmSettings,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fix_exact_alarm_button")
                                ) {
                                    Text("اجازه آلارم دقیق")
                                }
                            }
                            if (!caps.batteryOptimizationIgnored) {
                                OutlinedButton(
                                    onClick = onOpenBatteryOptimizationSettings,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fix_battery_optimization_button")
                                ) {
                                    Text("بهینه‌سازی باتری")
                                }
                            }
                            if (!caps.fullScreenIntentAllowed) {
                                OutlinedButton(
                                    onClick = onOpenFullScreenIntentSettings,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fix_fullscreen_intent_button")
                                ) {
                                    Text("اجازه نمایش تمام‌صفحه")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Quick Talk-to-Assistant Glass Launcher
        item(key = "talk_card") {
            LiquidGlassCard(
                onClick = onOpenAssistant,
                elevated = true,
                accentColor = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(22.dp),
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
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(14.dp),
                            border = liquidGlassBorder(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "با دستیار صحبت کن یا بنویس...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "«فردا ساعت ۱۰ جلسه دارم، یادم بنداز گزارش بنویسم»",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = "ورودی صوتی",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }
        }

        // 3. Compact Quick Notes & Brain-Dump Dock
        item(key = "notes_card") {
            val latestNote = uiState.notes.firstOrNull()
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                accentColor = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .testTag("today_notes_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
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
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.EditNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = "یادداشت‌ها و افکار لحظه‌ای",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (latestNote != null) {
                                        "آخرین یادداشت: ${latestNote.title}"
                                    } else {
                                        "ایده‌ها و افکار پراکنده را سریع ثبت کن."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenQuickAddNote,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("today_quick_add_note_button")
                        ) {
                            Text(
                                "ثبت یادداشت",
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenNotes,
                            shape = RoundedCornerShape(14.dp),
                            border = liquidGlassBorder(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("today_open_notes_button")
                        ) {
                            Text(
                                "بخش یادداشت‌ها",
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        // 4. Balanced Inline Energy Check-in
        item(key = "energy_card") {
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "الان سطح انرژیت چطوره؟",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EnergyLevel.entries.forEach { level ->
                            val selected = prefs.currentEnergyLevel == level
                            LiquidGlassPill(
                                selected = selected,
                                color = MaterialTheme.colorScheme.primary,
                                onClick = { onSelectEnergy(level) },
                                modifier = Modifier
                                    .widthIn(min = 92.dp)
                                    .heightIn(min = 48.dp)
                                    .testTag("energy_chip_${level.name}")
                            ) {
                                Text(
                                    text = level.labelFa,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Spotlight Next Right Action Card
        item(key = "next_action_card") {
            if (nextActionTask != null) {
                LiquidGlassCard(
                    elevated = true,
                    accentColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("next_action_card")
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
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "قدم بعدی پیشنهادی",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                nextActionTask.estimatedMinutes?.let { mins ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    Icon(
                                        Icons.Rounded.Edit,
                                        contentDescription = "ویرایش کار",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { focusTimerTaskTitle = nextActionTask.title },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("start_focus_timer_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "شروع ۵ دقیقه‌ای",
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                            OutlinedButton(
                                onClick = { onToggleTaskDone(nextActionTask) },
                                shape = RoundedCornerShape(14.dp),
                                border = liquidGlassBorder(),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("complete_next_task_button")
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "انجام شد",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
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

        // 6. Gentle Overdue Notice
        if (overdueTasks.isNotEmpty()) {
            item(key = "overdue_card") {
                LiquidGlassCard(
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    elevated = true,
                    shape = RoundedCornerShape(20.dp),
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
                            Text("انتقال به فردا", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // 6.5 Upcoming Reminders Preview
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
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("today_upcoming_reminders_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    if (hasUrgentReminder) Icons.Rounded.PriorityHigh else Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (hasUrgentReminder) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "یادآورهای پیش‌رو (${JalaliCalendar.toPersianDigits(upcomingReminders.size.toString())})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "مدیریت یادآورها",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        sortedUpcoming.take(3).forEach { rem ->
                            val isUrg = rem.isImportant || rem.priority == TaskPriority.URGENT.name
                            val isInexact = rem.schedulingState == "SCHEDULED_INEXACT"
                            val isFailed = rem.schedulingState == "FAILED"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (isUrg) "★ " else "• "}${rem.title.removePrefix("یادآوری: ").trim()}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isUrg || isInexact || isFailed) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isUrg || isInexact || isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isInexact || isFailed) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.testTag("today_reminder_inexact_badge_${rem.id}")
                                    ) {
                                        Text(
                                            text = if (isFailed) "خطای زنگ" else "تقریبی",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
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
                                        color = if (isUrg || isInexact || isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Adaptive Daily Plan Header & Dynamic Live Timeline
        item(key = "plan_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "برنامه تطبیقی امروز",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onRegeneratePlan,
                    modifier = Modifier.testTag("regenerate_plan_button")
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("چینش هوشمند", color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        if (uiState.todayPlanSlots.isEmpty()) {
            item(key = "empty_plan") {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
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
                        OutlinedButton(
                            onClick = onRegeneratePlan,
                            shape = RoundedCornerShape(14.dp),
                            border = liquidGlassBorder()
                        ) {
                            Text("ساخت برنامه متعادل امروز", color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        } else {
            item(key = "plan_progress_summary") {
                val totalNonBreak = nonBreakSlots.size.coerceAtLeast(1)
                val progressFraction = (completedSlotsCount.toFloat() / totalNonBreak.toFloat()).coerceIn(0f, 1f)
                LiquidGlassCard(
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("today_plan_progress_card")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "پیشرفت زنده امروز (${prefs.currentEnergyLevel.labelFa})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${JalaliCalendar.toPersianDigits(completedSlotsCount.toString())} از ${JalaliCalendar.toPersianDigits(nonBreakSlots.size.toString())}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(50))
                        )
                    }
                }
            }

            items(uiState.todayPlanSlots, key = { it.id }, contentType = { "plan_slot" }) { slot ->
                val linkedTask = slot.taskId?.let { tasksById[it] }
                val isBreak = slot.slotType == "BREAK"
                val isNow = !isBreak && !slot.isCompleted &&
                    nowMinutesOfDay in slot.startMinuteOfDay until (slot.startMinuteOfDay + slot.durationMinutes)
                DailyPlanSlotCard(
                    slot = slot,
                    isNow = isNow,
                    hasLinkedTask = linkedTask != null,
                    usePersianDigits = prefs.usePersianDigits,
                    onToggle = { onTogglePlanSlot(slot) },
                    onStartFocus = { focusTimerTaskTitle = slot.title },
                    onShiftPlus30 = { onShiftPlanSlot(slot, 30) },
                    onMoveToTomorrow = { onMoveSlotToTomorrow(slot) },
                    onEditTask = { linkedTask?.let(onEditTask) }
                )
            }
        }

        item(key = "today_bottom_spacer") { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun HeroActionGlassIcon(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    testTag: String
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.18f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White
        )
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
        contentColor = Color.White,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.90f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyPlanSlotCard(
    slot: DailyPlanSlotEntity,
    isNow: Boolean,
    hasLinkedTask: Boolean,
    usePersianDigits: Boolean,
    onToggle: () -> Unit,
    onStartFocus: () -> Unit,
    onShiftPlus30: () -> Unit,
    onMoveToTomorrow: () -> Unit,
    onEditTask: () -> Unit
) {
    val isBreak = slot.slotType == "BREAK"
    val isFixed = slot.slotType == "FIXED_EVENT"
    val timeLabel = JalaliCalendar.formatMinutesOfDay(slot.startMinuteOfDay, usePersianDigits)
    val durLabel = JalaliCalendar.toPersianDigits(slot.durationMinutes.toString())

    LiquidGlassCard(
        onClick = { if (!isBreak) onToggle() },
        elevated = isNow,
        accentColor = when {
            isNow -> MaterialTheme.colorScheme.primary
            slot.isCompleted -> MaterialTheme.colorScheme.secondary
            else -> null
        },
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 860.dp)
            .testTag("plan_slot_card_${slot.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (isNow) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.60f)
                    },
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.widthIn(min = 68.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                    ) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = "$durLabel د",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = slot.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = if (slot.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isNow) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "هم‌اکنون",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    if (slot.reasonFa.isNotBlank()) {
                        Text(
                            text = slot.reasonFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                IconButton(
                    onClick = { if (!isBreak) onToggle() },
                    enabled = !isBreak,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isBreak -> Icons.Rounded.Coffee
                            isFixed && !slot.isCompleted -> Icons.Rounded.Lock
                            slot.isCompleted -> Icons.Rounded.CheckCircle
                            else -> Icons.Rounded.Schedule
                        },
                        contentDescription = if (slot.isCompleted) "انجام‌شده" else "تغییر وضعیت",
                        tint = when {
                            slot.isCompleted -> MaterialTheme.colorScheme.secondary
                            isNow -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            if (!isBreak && !slot.isCompleted) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onStartFocus,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 42.dp)
                            .testTag("slot_focus_${slot.id}")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تمرکز ۵د", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!isFixed) {
                        OutlinedButton(
                            onClick = onShiftPlus30,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .testTag("shift_slot_${slot.id}")
                        ) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("+۳۰ دقیقه", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (hasLinkedTask) {
                            OutlinedButton(
                                onClick = onMoveToTomorrow,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 42.dp)
                                    .testTag("postpone_slot_${slot.id}")
                            ) {
                                Icon(Icons.Rounded.Upcoming, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("فردا", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (hasLinkedTask) {
                        TextButton(
                            onClick = onEditTask,
                            modifier = Modifier.heightIn(min = 42.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("ویرایش", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
