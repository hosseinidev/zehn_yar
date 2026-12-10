package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.theme.auroraCardBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackingScreen(
    uiState: MainUiState,
    onBack: () -> Unit,
    onDeleteMemoryFact: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs = uiState.prefs
    val completedTasksCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status == TaskStatus.DONE.name }
    }
    val openTasksCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status != TaskStatus.DONE.name }
    }
    val totalFocusMinutes = remember(uiState.activityLogs) {
        uiState.activityLogs.sumOf { it.durationMinutes }
    }

    val planSlotsNonBreak = uiState.todayPlanSlots.filter { it.slotType != "BREAK" }
    val planDoneCount = planSlotsNonBreak.count { it.isCompleted }
    val planRatio = if (planSlotsNonBreak.isNotEmpty()) {
        planDoneCount.toFloat() / planSlotsNonBreak.size.toFloat()
    } else 0f

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("روند آرام و حافظه دستیار") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("insights_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = "گزارش بدون قضاوت و بدون فشار؛ هر قدم کوچک ارزشمند است.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricTile(
                        icon = Icons.Rounded.CheckCircle,
                        label = "کارهای انجام‌شده",
                        value = JalaliCalendar.toPersianDigits(completedTasksCount.toString()),
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        icon = Icons.Rounded.Timer,
                        label = "دقایق تمرکز",
                        value = JalaliCalendar.toPersianDigits(totalFocusMinutes.toString()),
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        icon = Icons.Rounded.Psychology,
                        label = "در انتظار اقدام",
                        value = JalaliCalendar.toPersianDigits(openTasksCount.toString()),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder(),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("پیشرفت برنامه امروز", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = JalaliCalendar.toPersianDigits("$planDoneCount از ${planSlotsNonBreak.size}"),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { planRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                        )
                        Text(
                            text = "اگر امروز کمتر پیش رفت، کاملاً طبیعی است؛ برنامه فردا با انرژی واقعی تو تنظیم می‌شود.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("حافظه ساختاریافته دستیار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "اطلاعاتی که دستیار از صحبت‌ها و یادداشت‌هایت برای بازیابی سریع به خاطر سپرده است.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (uiState.memoryFacts.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = auroraCardBorder()
                    ) {
                        Text(
                            text = "هنوز نکته‌ای در حافظه ثبت نشده است. با ثبت یادداشت یا گفتگو با دستیار، موارد مهم اینجا ذخیره می‌شوند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(uiState.memoryFacts.take(10), key = { it.id }) { fact ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = auroraCardBorder()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fact.factKey, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    fact.content,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteMemoryFact(fact.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف از حافظه")
                            }
                        }
                    }
                }
            }

            item {
                Text("گزارش مصرف و سرعت هوش مصنوعی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            if (uiState.aiUsageLogs.isEmpty()) {
                item {
                    Text(
                        text = "هنوز درخواستی به مدل‌های هوش مصنوعی ارسال نشده است.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(uiState.aiUsageLogs.take(8), key = { it.id }) { log ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = auroraCardBorder()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${log.providerId} • ${log.modelId}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = if (log.success) {
                                        "موفق (${JalaliCalendar.toPersianDigits(log.latencyMs.toString())} میلی‌ثانیه)"
                                    } else {
                                        "ناموفق: ${log.errorSummary}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (log.success) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                )
                            }
                            Text(
                                text = JalaliCalendar.formatTime24h(log.timestampUtc, prefs.timeZoneId, prefs.usePersianDigits),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun MetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = auroraCardBorder(),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
