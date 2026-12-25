package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.time.JalaliCalendar
import com.example.core.time.JalaliDate
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.isClayDarkTheme
import java.util.Calendar

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiquidJalaliDatePickerDialog(
    initialUtcMillis: Long?,
    timeZoneId: String,
    usePersianDigits: Boolean = true,
    onDismiss: () -> Unit,
    onDateSelected: (jalaliYear: Int, jalaliMonth: Int, jalaliDay: Int) -> Unit,
    onClearDate: (() -> Unit)? = null
) {
    val now = remember { System.currentTimeMillis() }
    val todayJalali = remember(timeZoneId) { JalaliCalendar.fromUtcMillis(now, timeZoneId) }
    val initialJalali = remember(initialUtcMillis, timeZoneId) {
        initialUtcMillis?.let { JalaliCalendar.fromUtcMillis(it, timeZoneId) } ?: todayJalali
    }

    var viewYear by remember { mutableIntStateOf(initialJalali.year) }
    var viewMonth by remember { mutableIntStateOf(initialJalali.month) }
    var selectedYear by remember { mutableIntStateOf(initialJalali.year) }
    var selectedMonth by remember { mutableIntStateOf(initialJalali.month) }
    var selectedDay by remember { mutableIntStateOf(initialJalali.day) }

    val daysInMonth = remember(viewYear, viewMonth) {
        JalaliCalendar.getJalaliMonthDays(viewYear, viewMonth)
    }
    val firstDayCol = remember(viewYear, viewMonth, timeZoneId) {
        JalaliCalendar.getJalaliMonthFirstDayIndex(viewYear, viewMonth, timeZoneId)
    }
    val monthName = JalaliDate.PERSIAN_MONTHS.getOrElse(viewMonth - 1) { "" }
    val yearStr = if (usePersianDigits) JalaliCalendar.toPersianDigits(viewYear.toString()) else viewYear.toString()

    val isDark = isClayDarkTheme()
    val accentViolet = if (isDark) ClayVioletDark else ClayViolet

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ClayCard(
            elevated = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .heightIn(max = 680.dp)
                .padding(horizontal = 18.dp, vertical = 12.dp)
                .imePadding()
                .testTag("jalali_date_picker_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp)
                    .testTag("jalali_date_picker_scroll_container"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(
                                "انتخاب تاریخ شمسی",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            val selectedLabel = JalaliDate(selectedYear, selectedMonth, selectedDay, Calendar.SATURDAY)
                                .formatFa(usePersianDigits, includeDayOfWeek = false)
                            Text(
                                text = selectedLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (onClearDate != null) {
                        TextButton(onClick = {
                            onClearDate()
                            onDismiss()
                        }) {
                            Text("بدون تاریخ")
                        }
                    }
                }

                // Quick Relative Jump Clay Pills
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "امروز", 1 to "فردا", 2 to "پس‌فردا", 7 to "هفته بعد").forEach { (off, label) ->
                        val target = remember(off, timeZoneId) {
                            JalaliCalendar.fromUtcMillis(
                                JalaliCalendar.combineDayOffsetAndTime(now, off, 12, 0, timeZoneId),
                                timeZoneId
                            )
                        }
                        val isCur = selectedYear == target.year && selectedMonth == target.month && selectedDay == target.day
                        ClayPill(
                            selected = isCur,
                            color = accentViolet,
                            onClick = {
                                selectedYear = target.year
                                selectedMonth = target.month
                                selectedDay = target.day
                                viewYear = target.year
                                viewMonth = target.month
                            }
                        ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                    }
                }

                // Month Switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (viewMonth == 1) {
                                viewMonth = 12
                                viewYear--
                            } else {
                                viewMonth--
                            }
                        },
                        modifier = Modifier.testTag("date_picker_prev_month")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "ماه قبل")
                    }
                    Text(
                        text = "$monthName $yearStr",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(
                        onClick = {
                            if (viewMonth == 12) {
                                viewMonth = 1
                                viewYear++
                            } else {
                                viewMonth++
                            }
                        },
                        modifier = Modifier.testTag("date_picker_next_month")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "ماه بعد")
                    }
                }

                // Weekday headers (Sat -> Fri)
                val weekHeaders = listOf("ش", "ی", "د", "س", "چ", "پ", "ج")
                Row(modifier = Modifier.fillMaxWidth()) {
                    weekHeaders.forEachIndexed { idx, w ->
                        Text(
                            text = w,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (idx == 6) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Monthly Calendar Grid (6 rows max)
                val totalCells = firstDayCol + daysInMonth
                val rows = (totalCells + 6) / 7
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (r in 0 until rows) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (c in 0 until 7) {
                                val cellIndex = r * 7 + c
                                val dayNum = cellIndex - firstDayCol + 1
                                if (dayNum !in 1..daysInMonth) {
                                    Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                                } else {
                                    val isSelected = selectedYear == viewYear && selectedMonth == viewMonth && selectedDay == dayNum
                                    val isToday = todayJalali.year == viewYear && todayJalali.month == viewMonth && todayJalali.day == dayNum
                                    val bgColor by animateColorAsState(
                                        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        label = "day_bg"
                                    )
                                    val txtColor = when {
                                        isSelected -> MaterialTheme.colorScheme.onPrimary
                                        c == 6 -> MaterialTheme.colorScheme.error
                                        isToday -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }

                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(CircleShape)
                                            .background(bgColor, CircleShape)
                                            .then(
                                                if (isToday && !isSelected) {
                                                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                                } else Modifier
                                            )
                                            .clickable {
                                                selectedYear = viewYear
                                                selectedMonth = viewMonth
                                                selectedDay = dayNum
                                            }
                                            .testTag("jalali_day_$dayNum")
                                    ) {
                                        val label = if (usePersianDigits) JalaliCalendar.toPersianDigits(dayNum.toString()) else dayNum.toString()
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                                            color = txtColor
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("لغو") }
                    Spacer(Modifier.width(8.dp))
                    ClayPrimaryButton(
                        onClick = {
                            onDateSelected(selectedYear, selectedMonth, selectedDay)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("confirm_jalali_date_button")
                    ) {
                        Text("تأیید تاریخ")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LiquidTimePickerDialog(
    initialHour24: Int,
    initialMinute: Int,
    usePersianDigits: Boolean = true,
    onDismiss: () -> Unit,
    onTimeSelected: (hour24: Int, minute: Int) -> Unit,
    onClearTime: (() -> Unit)? = null
) {
    var selectedHour by remember { mutableIntStateOf(initialHour24.coerceIn(0, 23)) }
    var selectedMinute by remember { mutableIntStateOf(initialMinute.coerceIn(0, 59)) }
    var pickerSeed by remember { mutableIntStateOf(0) }
    var useKeyboardInput by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        androidx.compose.runtime.key(pickerSeed) {
            val state = rememberTimePickerState(
                initialHour = selectedHour,
                initialMinute = selectedMinute,
                is24Hour = true
            )
            val isDark = isClayDarkTheme()
            val accentViolet = if (isDark) ClayVioletDark else ClayViolet
            ClayCard(
                elevated = true,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .heightIn(max = 680.dp)
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .imePadding()
                    .testTag("liquid_time_picker_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp)
                        .testTag("time_picker_scroll_container"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "انتخاب ساعت دقیق (۲۴ ساعته)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(
                            onClick = {
                                selectedHour = state.hour
                                selectedMinute = state.minute
                                useKeyboardInput = !useKeyboardInput
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("time_picker_toggle_input_button")
                        ) {
                            Icon(
                                imageVector = if (useKeyboardInput) Icons.Rounded.Schedule else Icons.Rounded.Keyboard,
                                contentDescription = "تغییر حالت ورودی ساعت",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Quick Preset Clay Pills
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            8 to 0, 10 to 0, 12 to 30, 15 to 0, 18 to 0, 20 to 0, 22 to 0
                        ).forEach { (h, m) ->
                            val raw = "%02d:%02d".format(h, m)
                            val label = if (usePersianDigits) JalaliCalendar.toPersianDigits(raw) else raw
                            ClayPill(
                                selected = state.hour == h && state.minute == m,
                                color = accentViolet,
                                onClick = {
                                    selectedHour = h
                                    selectedMinute = m
                                    pickerSeed++
                                }
                            ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                        }
                    }

                    val pickerColors = TimePickerDefaults.colors(
                        clockDialColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                        clockDialSelectedContentColor = MaterialTheme.colorScheme.onPrimary,
                        clockDialUnselectedContentColor = MaterialTheme.colorScheme.onSurface,
                        selectorColor = MaterialTheme.colorScheme.primary,
                        containerColor = Color.Transparent,
                        periodSelectorBorderColor = MaterialTheme.colorScheme.outline,
                        timeSelectorSelectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        timeSelectorSelectedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        timeSelectorUnselectedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        timeSelectorUnselectedContentColor = MaterialTheme.colorScheme.onSurface
                    )

                    if (useKeyboardInput) {
                        TimeInput(state = state, colors = pickerColors)
                    } else {
                        TimePicker(state = state, colors = pickerColors)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onClearTime != null) {
                            TextButton(onClick = {
                                onClearTime()
                                onDismiss()
                            }) {
                                Text("حذف ساعت")
                            }
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        Row {
                            TextButton(onClick = onDismiss) { Text("لغو") }
                            Spacer(Modifier.width(8.dp))
                            ClayPrimaryButton(
                                onClick = {
                                    onTimeSelected(state.hour, state.minute)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("confirm_time_picker_button")
                            ) {
                                Text("تأیید ساعت")
                            }
                        }
                    }
                }
            }
        }
    }
}
