package com.example.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralContainer
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayCoralDarkContainer
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayHeroCard
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayMintContainer
import com.example.ui.theme.ClayMintDark
import com.example.ui.theme.ClayMintDarkContainer
import com.example.ui.theme.ClayMintText
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPeachContainer
import com.example.ui.theme.ClayPeachDark
import com.example.ui.theme.ClayPeachDarkContainer
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.ClayVioletDarkHero
import com.example.ui.theme.ClayWhitePillButton
import com.example.ui.theme.isClayDarkTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayScreen(
    uiState: MainUiState,
    isSignedIn: Boolean = false,
    onOpenAssistant: () -> Unit,
    onStartVoiceQuickCapture: () -> Unit = onOpenAssistant,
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
    val isDark = isClayDarkTheme()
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
    val overdueTasks = remember(activeTasks, nowUtc, prefs.timeZoneId) {
        val todayStartUtc = JalaliCalendar.startOfLocalDayUtc(nowUtc, prefs.timeZoneId)
        activeTasks.filter {
            (it.scheduledAtUtc != null && it.scheduledAtUtc < todayStartUtc) ||
                (it.deadlineUtc != null && it.deadlineUtc < todayStartUtc)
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

    val mintColor = if (isDark) ClayMintDark else ClayMint
    val peachColor = if (isDark) ClayPeachDark else ClayPeach
    val coralColor = if (isDark) ClayCoralDark else ClayCoral
    val violetColor = if (isDark) ClayVioletDark else ClayViolet

    var focusTimerTaskTitle by remember { mutableStateOf<String?>(null) }

    focusTimerTaskTitle?.let { title ->
        AdhdFocusTimerDialog(
            taskTitle = title,
            usePersianDigits = prefs.usePersianDigits,
            onDismiss = { focusTimerTaskTitle = null },
            onCompleteSession = { mins -> onLogFocusMinutes(title, mins) }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("today_lazy_column"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Clean Claymorphism Header: Bold "ذهن‌یار" + Warm Greeting + Puffy Action Icons
        item(key = "clay_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "ذهن‌یار",
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = prefs.heroGreetingSubtitle.ifBlank { "سلام، امروز چطوریدی؟" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClayHeaderIconButton(
                            onClick = onOpenSettings,
                            icon = if (isSignedIn) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                            tint = if (isSignedIn) mintColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            contentDescription = if (isSignedIn) "همگام‌سازی ابری فعال" else "حالت محلی • ذخیره ابری اختیاری",
                            testTag = "cloud_sync_status_button"
                        )
                        ClayHeaderIconButton(
                            onClick = onOpenInsights,
                            icon = Icons.Rounded.Insights,
                            tint = violetColor,
                            contentDescription = "روند و حافظه",
                            testTag = "open_insights_button"
                        )
                        ClayHeaderIconButton(
                            onClick = onOpenSettings,
                            icon = Icons.Rounded.Settings,
                            tint = MaterialTheme.colorScheme.onSurface,
                            contentDescription = "تنظیمات",
                            testTag = "open_settings_button"
                        )
                    }
                }

                // Compact date pill + lightweight clay stat pills row
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ClayPill(
                        selected = false,
                        minHeight = 36.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = jalaliToday.formatFa(prefs.usePersianDigits),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ClayMiniStatPill(
                        dotColor = peachColor,
                        label = "${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(activeTasks.size.toString()) else activeTasks.size.toString()} کار باز"
                    )
                    ClayMiniStatPill(
                        dotColor = mintColor,
                        label = "${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(doneTodayCount.toString()) else doneTodayCount.toString()} تکمیل‌شده"
                    )
                }
            }
        }

        // 2. Signature 3-Pill Clay Energy Selector ("زیاد / متوسط / کم")
        item(key = "energy_card") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EnergyLevel.entries.forEach { level ->
                    val selected = prefs.currentEnergyLevel == level
                    ClayPill(
                        selected = selected,
                        color = if (isDark) ClayVioletDarkHero else ClayViolet,
                        onClick = { onSelectEnergy(level) },
                        minHeight = 48.dp,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("energy_chip_${level.name}")
                    ) {
                        Text(
                            text = level.labelFa,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        // 3. Soft Coral/Peach Lockscreen & Exact Alarm Readiness Banner
        val hasInexactActiveReminders = uiState.reminders.any { it.isActive && it.schedulingState == "SCHEDULED_INEXACT" }
        val hasFailedActiveReminders = uiState.reminders.any { it.isActive && it.schedulingState == "FAILED" }
        if ((uiState.reminders.any { it.isActive } && !uiState.reminderCapabilities.isFullyReadyForLockScreen) ||
            hasInexactActiveReminders || hasFailedActiveReminders
        ) {
            val caps = uiState.reminderCapabilities
            item(key = "lockscreen_capability_warning") {
                ClayCard(
                    containerColor = if (isDark) ClayCoralDarkContainer else ClayCoralContainer,
                    accentColor = coralColor,
                    elevated = true,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("lockscreen_capability_warning_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ClayDotBadge(
                                color = coralColor,
                                size = 32.dp,
                                icon = Icons.Rounded.WarningAmber,
                                contentDescription = "هشدار"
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
                                color = if (isDark) ClayCoralDark else Color(0xFF9F2A38),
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
                                ClayTonalButton(
                                    onClick = onRequestNotificationPermission,
                                    modifier = Modifier.testTag("fix_notification_permission_button")
                                ) {
                                    Text("فعال‌سازی مجوز اعلان", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!caps.exactAlarmsAllowed) {
                                ClayTonalButton(
                                    onClick = onOpenExactAlarmSettings,
                                    modifier = Modifier.testTag("fix_exact_alarm_button")
                                ) {
                                    Text("اجازه آلارم دقیق", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!caps.batteryOptimizationIgnored) {
                                ClayTonalButton(
                                    onClick = onOpenBatteryOptimizationSettings,
                                    modifier = Modifier.testTag("fix_battery_optimization_button")
                                ) {
                                    Text("بهینه‌سازی باتری", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (!caps.fullScreenIntentAllowed) {
                                ClayTonalButton(
                                    onClick = onOpenFullScreenIntentSettings,
                                    modifier = Modifier.testTag("fix_fullscreen_intent_button")
                                ) {
                                    Text("اجازه نمایش تمام‌صفحه", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Signature Matte Violet-Indigo Hero Card ("اقدام بعدی" + Puffy White Pill Button)
        item(key = "next_action_card") {
            if (nextActionTask != null) {
                ClayHeroCard(
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("next_action_card")
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = Color.White.copy(alpha = 0.22f),
                                contentColor = Color.White,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "اقدام بعدی",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                nextActionTask.estimatedMinutes?.let { mins ->
                                    Surface(
                                        color = Color.White.copy(alpha = 0.18f),
                                        contentColor = Color.White,
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = "${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(mins.toString()) else mins.toString()} دقیقه",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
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
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = nextActionTask.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )

                        if (!nextStepText.isNullOrBlank()) {
                            Text(
                                text = "شروع از: $nextStepText",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.90f)
                            )
                        }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ClayWhitePillButton(
                                onClick = { focusTimerTaskTitle = nextActionTask.title },
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
                                modifier = Modifier.testTag("start_focus_timer_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "شروع تمرکز",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                onClick = { onToggleTaskDone(nextActionTask) },
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.20f),
                                contentColor = Color.White,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("complete_next_task_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "انجام شد",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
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

        // 5. Recessed Clay Inset Well — Quick Talk-to-Assistant Launcher
        item(key = "talk_card") {
            ClayCard(
                onClick = onOpenAssistant,
                elevated = false,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .testTag("today_talk_assistant_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ClayInsetWell(
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = violetColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "با دستیار صحبت کن یا بنویس...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    val micHaptic = LocalHapticFeedback.current
                    val micInteraction = remember { MutableInteractionSource() }
                    val micPressed by micInteraction.collectIsPressedAsState()
                    val micScale by animateFloatAsState(
                        targetValue = if (micPressed) 0.90f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        label = "today_voice_mic_scale"
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .graphicsLayer {
                                scaleX = micScale
                                scaleY = micScale
                            }
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = micInteraction,
                                indication = androidx.compose.material3.ripple(
                                    bounded = false,
                                    color = (if (isDark) ClayVioletDarkHero else ClayViolet).copy(alpha = 0.25f)
                                ),
                                role = Role.Button,
                                onClick = {
                                    micHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onStartVoiceQuickCapture()
                                }
                            )
                            .testTag("today_voice_quick_capture_button")
                    ) {
                        ClayDotBadge(
                            color = if (isDark) ClayVioletDarkHero else ClayViolet,
                            size = 44.dp,
                            icon = Icons.Rounded.Mic,
                            contentDescription = "ثبت سریع صوتی"
                        )
                    }
                }
            }
        }

        // 6. Adaptive Daily Plan Header & Dynamic Live Timeline
        item(key = "plan_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 860.dp)
                    .padding(top = 6.dp),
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
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("regenerate_plan_button")
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("چینش هوشمند", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (uiState.todayPlanSlots.isEmpty()) {
            item(key = "empty_plan") {
                ClayCard(
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ClayInsetWell(
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "هنوز برنامه زمانی امروز چیده نشده است.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp)
                            )
                        }
                        ClayPrimaryButton(onClick = onRegeneratePlan) {
                            Text("ساخت برنامه متعادل امروز")
                        }
                    }
                }
            }
        } else {
            item(key = "plan_progress_summary") {
                val totalNonBreak = nonBreakSlots.size.coerceAtLeast(1)
                val progressFraction = (completedSlotsCount.toFloat() / totalNonBreak.toFloat()).coerceIn(0f, 1f)
                ClayCard(
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("today_plan_progress_card")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "پیشرفت امروز (${prefs.currentEnergyLevel.labelFa})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (prefs.usePersianDigits) {
                                    "${JalaliCalendar.toPersianDigits(completedSlotsCount.toString())} از ${JalaliCalendar.toPersianDigits(nonBreakSlots.size.toString())}"
                                } else {
                                    "$completedSlotsCount از ${nonBreakSlots.size}"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isDark) ClayMintDark else ClayMintText,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        // Tactile recessed clay capsule progress bar
                        val animatedProgress by animateFloatAsState(
                            targetValue = progressFraction,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
                            label = "today_plan_progress"
                        )
                        ClayInsetWell(
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedProgress)
                                    .height(12.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(mintColor, RoundedCornerShape(50))
                            )
                        }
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
                    onEditTask = { linkedTask?.let(onEditTask) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        placementSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                    )
                )
            }
        }

        // 7. Gentle Soft-Peach Overdue Notice
        if (overdueTasks.isNotEmpty()) {
            item(key = "overdue_card") {
                ClayCard(
                    containerColor = if (isDark) ClayPeachDarkContainer else ClayPeachContainer,
                    accentColor = peachColor,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ClayDotBadge(
                            color = peachColor,
                            size = 30.dp,
                            icon = Icons.Rounded.WarningAmber,
                            contentDescription = null
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(overdueTasks.size.toString()) else overdueTasks.size.toString()} کار از زمان قبلی مانده",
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
                        ClayTonalButton(
                            onClick = onPostponeOverdue,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("postpone_overdue_button")
                        ) {
                            Text("فردا", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 8. Upcoming Reminders Preview (Mint/Coral Clay Card)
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
                val badgeAccent = if (hasUrgentReminder) coralColor else violetColor
                ClayCard(
                    onClick = onOpenReminders,
                    accentColor = badgeAccent,
                    elevated = hasUrgentReminder,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                        .testTag("today_upcoming_reminders_card")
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
                                ClayDotBadge(
                                    color = badgeAccent,
                                    size = 30.dp,
                                    icon = if (hasUrgentReminder) Icons.Rounded.PriorityHigh else Icons.Rounded.NotificationsActive,
                                    contentDescription = null
                                )
                                Text(
                                    text = "یادآورهای پیش‌رو (${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(upcomingReminders.size.toString()) else upcomingReminders.size.toString()})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "مدیریت",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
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
                                ClayDotBadge(
                                    color = when {
                                        isUrg || isFailed -> coralColor
                                        isInexact -> peachColor
                                        else -> mintColor
                                    },
                                    size = 12.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = rem.title.removePrefix("یادآوری: ").trim(),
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
                                        color = if (isDark) ClayCoralDarkContainer else ClayCoralContainer,
                                        contentColor = if (isDark) ClayCoralDark else Color(0xFF9F2A38),
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.testTag("today_reminder_inexact_badge_${rem.id}")
                                    ) {
                                        Text(
                                            text = if (isFailed) "خطای زنگ" else "تقریبی",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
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

        // 9. Quick Notes & Brain-Dump Clay Card
        item(key = "notes_card") {
            val latestNote = uiState.notes.firstOrNull()
            ClayCard(
                shape = RoundedCornerShape(26.dp),
                accentColor = mintColor,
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
                            ClayDotBadge(
                                color = mintColor,
                                size = 38.dp,
                                icon = Icons.Rounded.EditNote,
                                contentDescription = null
                            )
                            Column {
                                Text(
                                    text = "یادداشت‌ها و افکار لحظه‌ای",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (latestNote != null) {
                                        "آخرین: ${latestNote.title}"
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
                            color = if (isDark) ClayMintDarkContainer else ClayMintContainer,
                            contentColor = if (isDark) ClayMintDark else ClayMintText,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "${if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(uiState.notes.size.toString()) else uiState.notes.size.toString()} مورد",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ClayPrimaryButton(
                            onClick = onOpenQuickAddNote,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("today_quick_add_note_button")
                        ) {
                            Text(
                                "ثبت یادداشت",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        ClayTonalButton(
                            onClick = onOpenNotes,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("today_open_notes_button")
                        ) {
                            Text(
                                "یادداشت‌ها",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item(key = "today_bottom_spacer") { Spacer(Modifier.height(88.dp)) }
    }
}

@Composable
private fun ClayHeaderIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    tint: Color,
    contentDescription: String,
    testTag: String
) {
    ClayCard(
        onClick = onClick,
        shape = CircleShape,
        elevated = true,
        shadowElevation = 6.dp,
        modifier = Modifier
            .size(48.dp)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun ClayMiniStatPill(
    dotColor: Color,
    label: String
) {
    ClayPill(
        selected = false,
        minHeight = 36.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ClayDotBadge(color = dotColor, size = 10.dp)
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
    onEditTask: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isClayDarkTheme()
    val isBreak = slot.slotType == "BREAK"
    val isFixed = slot.slotType == "FIXED_EVENT"
    val timeLabel = JalaliCalendar.formatMinutesOfDay(slot.startMinuteOfDay, usePersianDigits)
    val durLabel = if (usePersianDigits) JalaliCalendar.toPersianDigits(slot.durationMinutes.toString()) else slot.durationMinutes.toString()

    val dotColor = when {
        slot.isCompleted -> if (isDark) ClayMintDark else ClayMint
        isNow -> if (isDark) ClayVioletDark else ClayViolet
        isFixed || isBreak -> if (isDark) ClayPeachDark else ClayPeach
        else -> if (isDark) ClayMintDark else ClayMint
    }
    val checkPopScale by animateFloatAsState(
        targetValue = if (slot.isCompleted) 1.08f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "slot_check_pop"
    )

    ClayCard(
        onClick = { if (!isBreak) onToggle() },
        elevated = isNow,
        accentColor = if (isNow) dotColor else null,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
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
                // Raised puffy colored clay dot badge
                ClayDotBadge(
                    color = dotColor,
                    size = 18.dp,
                    icon = if (slot.isCompleted) Icons.Rounded.Check else null,
                    contentDescription = null
                )
                Spacer(Modifier.width(10.dp))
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
                                color = if (isDark) ClayVioletDarkHero else ClayViolet,
                                contentColor = Color.White,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "هم‌اکنون",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "$timeLabel • $durLabel د",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                        if (slot.reasonFa.isNotBlank()) {
                            Text(
                                text = "• ${slot.reasonFa}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                // Tactile circular clay checkbox / status icon
                IconButton(
                    onClick = { if (!isBreak) onToggle() },
                    enabled = !isBreak,
                    modifier = Modifier.size(48.dp)
                ) {
                    if (slot.isCompleted) {
                        ClayDotBadge(
                            color = if (isDark) ClayMintDark else ClayMint,
                            size = 28.dp,
                            icon = Icons.Rounded.Check,
                            contentDescription = "انجام‌شده",
                            modifier = Modifier.graphicsLayer {
                                scaleX = checkPopScale
                                scaleY = checkPopScale
                            }
                        )
                    } else if (isBreak) {
                        Icon(
                            Icons.Rounded.Coffee,
                            contentDescription = "استراحت",
                            tint = if (isDark) ClayPeachDark else ClayPeach
                        )
                    } else if (isFixed) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = "ثابت",
                            tint = if (isDark) ClayPeachDark else ClayPeach
                        )
                    } else {
                        ClayInsetWell(
                            shape = CircleShape,
                            modifier = Modifier.size(26.dp)
                        ) {}
                    }
                }
            }

            if (!isBreak && !slot.isCompleted) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ClayPill(
                        selected = false,
                        onClick = onStartFocus,
                        minHeight = 40.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("slot_focus_${slot.id}")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تمرکز ۵د", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                    if (!isFixed) {
                        ClayPill(
                            selected = false,
                            onClick = onShiftPlus30,
                            minHeight = 40.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("shift_slot_${slot.id}")
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("+۳۰ دقیقه", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                        if (hasLinkedTask) {
                            ClayPill(
                                selected = false,
                                onClick = onMoveToTomorrow,
                                minHeight = 40.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("postpone_slot_${slot.id}")
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Upcoming, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("فردا", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    if (hasLinkedTask) {
                        TextButton(
                            onClick = onEditTask,
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("ویرایش", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
