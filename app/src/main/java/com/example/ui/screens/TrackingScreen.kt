package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.data.db.TaskStatus
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.theme.ClayAmbientBackground
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayMintDark
import com.example.ui.theme.ClayMintText
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPeachDark
import com.example.ui.theme.ClayTopBarColors
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.isClayDarkTheme
import com.example.ui.theme.readableClayAccent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackingScreen(
    uiState: MainUiState,
    onBack: () -> Unit,
    onDeleteMemoryFact: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = isClayDarkTheme()
    val mintColor = if (isDark) ClayMintDark else ClayMint
    val violetColor = if (isDark) ClayVioletDark else ClayViolet
    val peachColor = if (isDark) ClayPeachDark else ClayPeach
    val coralColor = if (isDark) ClayCoralDark else ClayCoral

    val prefs = uiState.prefs
    val completedTasksCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status == TaskStatus.DONE.name }
    }
    val openTasksCount = remember(uiState.tasks) {
        uiState.tasks.count { it.status != TaskStatus.DONE.name }
    }
    val totalFocusMinutes = uiState.totalFocusMinutes

    val planSlotsNonBreak = uiState.todayPlanSlots.filter { it.slotType != "BREAK" }
    val planDoneCount = planSlotsNonBreak.count { it.isCompleted }
    val planRatio = if (planSlotsNonBreak.isNotEmpty()) {
        (planDoneCount.toFloat() / planSlotsNonBreak.size.toFloat()).coerceIn(0f, 1f)
    } else 0f

    ClayAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                TopAppBar(
                    colors = ClayTopBarColors(),
                    title = {
                        Text(
                            "روند آرام و حافظه دستیار",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("insights_back_button")) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "بازگشت",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            LazyColumn(
                modifier = modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("tracking_lazy_column"),
                contentPadding = PaddingValues(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "subtitle", contentType = "header") {
                    Text(
                        text = "گزارش بدون قضاوت و بدون فشار؛ هر قدم کوچک ارزشمند است.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 860.dp)
                    )
                }

                item(key = "metrics_row", contentType = "metrics") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 860.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MetricTile(
                            icon = Icons.Rounded.CheckCircle,
                            label = "کارهای انجام‌شده",
                            value = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(completedTasksCount.toString()) else completedTasksCount.toString(),
                            accentColor = mintColor,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            icon = Icons.Rounded.Timer,
                            label = "دقایق تمرکز",
                            value = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(totalFocusMinutes.toString()) else totalFocusMinutes.toString(),
                            accentColor = violetColor,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            icon = Icons.Rounded.Psychology,
                            label = "در انتظار اقدام",
                            value = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(openTasksCount.toString()) else openTasksCount.toString(),
                            accentColor = peachColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                item(key = "plan_progress", contentType = "progress") {
                    ClayCard(
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 860.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "پیشرفت برنامه امروز",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (prefs.usePersianDigits) {
                                        JalaliCalendar.toPersianDigits("$planDoneCount از ${planSlotsNonBreak.size}")
                                    } else {
                                        "$planDoneCount از ${planSlotsNonBreak.size}"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isDark) ClayMintDark else ClayMintText,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            ClayInsetWell(
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(planRatio)
                                        .height(14.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(mintColor, RoundedCornerShape(50))
                                )
                            }
                            Text(
                                text = "اگر امروز کمتر پیش رفت، کاملاً طبیعی است؛ برنامه فردا با انرژی واقعی تو تنظیم می‌شود.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                item(key = "memory_header", contentType = "section_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 860.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ClayDotBadge(
                                color = violetColor,
                                size = 26.dp,
                                icon = Icons.Rounded.Memory,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "حافظه ساختاریافته دستیار",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "اطلاعاتی که دستیار از صحبت‌ها و یادداشت‌هایت برای بازیابی سریع به خاطر سپرده است.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (uiState.memoryFacts.isEmpty()) {
                    item(key = "memory_empty", contentType = "empty") {
                        ClayCard(
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp)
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
                    items(
                        items = uiState.memoryFacts.take(10),
                        key = { "mem_${it.id}" },
                        contentType = { "memory_fact" }
                    ) { fact ->
                        ClayCard(
                            shape = RoundedCornerShape(22.dp),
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
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        fact.factKey,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        fact.content,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteMemoryFact(fact.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("delete_memory_fact_${fact.id}")
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "حذف از حافظه",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "usage_header", contentType = "section_header") {
                    Text(
                        text = "گزارش مصرف و سرعت هوش مصنوعی",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 860.dp)
                    )
                }

                if (uiState.aiUsageLogs.isEmpty()) {
                    item(key = "usage_empty", contentType = "empty") {
                        Text(
                            text = "هنوز درخواستی به مدل‌های هوش مصنوعی ارسال نشده است.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp)
                        )
                    }
                } else {
                    items(
                        items = uiState.aiUsageLogs.take(8),
                        key = { "usage_${it.id}" },
                        contentType = { "usage_log" }
                    ) { log ->
                        val statusAccent = if (log.success) mintColor else coralColor
                        val statusColor = readableClayAccent(statusAccent)
                        ClayCard(
                            accentColor = statusAccent,
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 860.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ClayDotBadge(color = statusAccent, size = 12.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${log.providerId} • ${log.modelId}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (log.success) {
                                            val latStr = if (prefs.usePersianDigits) {
                                                JalaliCalendar.toPersianDigits(log.latencyMs.toString())
                                            } else {
                                                log.latencyMs.toString()
                                            }
                                            "موفق ($latStr میلی‌ثانیه)"
                                        } else {
                                            "ناموفق: ${log.errorSummary}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = statusColor
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = JalaliCalendar.formatTime24h(log.timestampUtc, prefs.timeZoneId, prefs.usePersianDigits),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                item(key = "tracking_bottom_spacer") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

@Composable
private fun MetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    ClayCard(
        modifier = modifier,
        accentColor = accentColor,
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ClayDotBadge(
                color = accentColor,
                size = 36.dp,
                icon = icon,
                contentDescription = null
            )
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
