package com.example.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.components.AdhdFocusTimerDialog
import com.example.ui.components.CalmEmptyState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayScreen(
    uiState: MainUiState,
    onOpenAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQuickAddTask: () -> Unit,
    onSelectEnergy: (EnergyLevel) -> Unit,
    onRegeneratePlan: () -> Unit,
    onTogglePlanSlot: (DailyPlanSlotEntity) -> Unit,
    onToggleTaskDone: (TaskEntity) -> Unit,
    onPostponeOverdue: () -> Unit,
    onLogFocusMinutes: (String, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs = uiState.prefs
    val nowUtc = remember { System.currentTimeMillis() }
    val jalaliToday = remember(prefs.timeZoneId) {
        JalaliCalendar.fromUtcMillis(nowUtc, prefs.timeZoneId)
    }

    val activeTasks = remember(uiState.tasks) {
        uiState.tasks.filter { it.status != TaskStatus.DONE.name }
    }
    val overdueTasks = remember(activeTasks) {
        activeTasks.filter {
            (it.scheduledAtUtc != null && it.scheduledAtUtc < nowUtc) ||
                (it.deadlineUtc != null && it.deadlineUtc < nowUtc)
        }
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
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Calm Hero Header
        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Box {
                    Image(
                        painter = painterResource(id = R.drawable.hero_calm_morning_1796920515216),
                        contentDescription = "نمای آرام روز",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(156.dp),
                        contentScale = ContentScale.Crop
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(156.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.15f),
                                        Color.Black.copy(alpha = 0.62f)
                                    )
                                )
                            )
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = jalaliToday.formatFa(prefs.usePersianDigits),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                                .testTag("open_settings_button")
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = "تنظیمات")
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "ذهن‌یار کنار توست",
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "نیازی نیست همه چیز را با هم نگه داری؛ فقط قدم الان مهم است.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.92f)
                        )
                    }
                }
            }
        }

        // 2. Quick Talk-to-Assistant Bar (Primary Entry Point!)
        item {
            Card(
                onClick = onOpenAssistant,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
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
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "با دستیار صحبت کن یا بنویس...",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "«فردا ساعت ۱۰ جلسه دارم، یادم بنداز گزارش بنویسم»",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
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

        // 3. Energy Check-in (Adaptive ADHD Planning)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "الان سطحت از نظر انرژی چطوره؟",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EnergyLevel.entries.forEach { level ->
                            FilterChip(
                                selected = prefs.currentEnergyLevel == level,
                                onClick = { onSelectEnergy(level) },
                                label = { Text(level.labelFa) },
                                modifier = Modifier.testTag("energy_chip_${level.name}")
                            )
                        }
                    }
                }
            }
        }

        // 4. Single Next Right Action Card (Anti-Overwhelm!)
        item {
            if (nextActionTask != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "الان چه کاری انجام بدهم؟",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            nextActionTask.estimatedMinutes?.let { mins ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = "${JalaliCalendar.toPersianDigits(mins.toString())} دقیقه",
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = nextActionTask.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold
                        )

                        if (!nextStepText.isNullOrBlank()) {
                            Text(
                                text = "قدم اول: $nextStepText",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { focusTimerTaskTitle = nextActionTask.title },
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

        // 5. Gentle Overdue Notice (Zero Guilt)
        if (overdueTasks.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    shape = MaterialTheme.shapes.medium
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
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "${JalaliCalendar.toPersianDigits(overdueTasks.size.toString())} کار از زمان قبلی مانده",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = "مشکلی نیست؛ می‌توانی آرام به فردا منتقلشان کنی.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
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

        // 6. Adaptive Daily Plan Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "برنامه تطبیقی امروز",
                    style = MaterialTheme.typography.titleLarge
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
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "هنوز برنامه زمانی امروز ساخته نشده است.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onRegeneratePlan) {
                            Text("ساخت برنامه متعادل امروز")
                        }
                    }
                }
            }
        } else {
            items(uiState.todayPlanSlots, key = { it.id }) { slot ->
                DailyPlanSlotCard(
                    slot = slot,
                    usePersianDigits = prefs.usePersianDigits,
                    onToggle = { onTogglePlanSlot(slot) }
                )
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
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

    Card(
        onClick = { if (!isBreak) onToggle() },
        colors = CardDefaults.cardColors(
            containerColor = when {
                isBreak -> MaterialTheme.colorScheme.surface
                slot.isCompleted -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        ),
        shape = MaterialTheme.shapes.medium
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
                tint = if (slot.isCompleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
