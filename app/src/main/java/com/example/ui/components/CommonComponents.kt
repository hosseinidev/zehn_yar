package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddTask
import androidx.compose.material.icons.rounded.AlarmAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.UserPreferences
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.delay

@Composable
fun CalmEmptyState(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = com.example.ui.theme.auroraCardBorder(),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.empty_zen_state_1796920515482),
                contentDescription = title,
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(148.dp)
                    .clip(RoundedCornerShape(20.dp)),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onAction,
                    modifier = Modifier.testTag("empty_state_action_button")
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickAddTaskSheet(
    prefs: UserPreferences,
    defaultListType: TaskListType,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        listType: TaskListType,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        dayOffset: Int?,
        hour24: Int?,
        minute: Int?,
        isFixedEvent: Boolean,
        category: String,
        recurrence: RecurrenceRule
    ) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var listType by remember { mutableStateOf(defaultListType) }
    var priority by remember(prefs.defaultTaskPriority) { mutableStateOf(prefs.defaultTaskPriority) }
    var selectedDayOffset by remember { mutableStateOf<Int?>(0) }
    var selectedHour by remember { mutableStateOf<Int?>(null) }
    var selectedEst by remember { mutableStateOf<Int?>(null) }
    var isFixed by remember { mutableStateOf(false) }
    var recurrence by remember { mutableStateOf(RecurrenceRule.NONE) }
    var category by remember { mutableStateOf("عمومی") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AddTask, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("ثبت سریع کار", style = MaterialTheme.typography.titleLarge)
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("چه کاری در ذهنت هست؟") },
                placeholder = { Text("مثلاً: تماس با دکتر یا ارسال فایل پروژه") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_task_title_input")
            )

            Text("فهرست مقصد", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = listType == TaskListType.PRIMARY_FOCUS,
                    onClick = { listType = TaskListType.PRIMARY_FOCUS },
                    label = { Text(prefs.listOneTitle.take(20)) }
                )
                FilterChip(
                    selected = listType == TaskListType.BACKLOG_LIFE,
                    onClick = { listType = TaskListType.BACKLOG_LIFE },
                    label = { Text(prefs.listTwoTitle.take(20)) }
                )
            }

            Text("زمان و ساعت (اختیاری)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "بدون زمان", 0 to "امروز", 1 to "فردا", 2 to "پس‌فردا").forEach { (offset, label) ->
                    FilterChip(
                        selected = selectedDayOffset == offset,
                        onClick = { selectedDayOffset = offset },
                        label = { Text(label) }
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "ساعت آزاد", 9 to "۰۹:۰۰", 11 to "۱۱:۰۰", 15 to "۱۵:۰۰", 18 to "۱۸:۰۰", 20 to "۲۰:۰۰")
                    .forEach { (h, label) ->
                        FilterChip(
                            selected = selectedHour == h,
                            onClick = { selectedHour = h },
                            label = { Text(label) }
                        )
                    }
            }

            Text("اولویت و مدت تخمینی", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskPriority.entries.forEach { p ->
                    FilterChip(
                        selected = priority == p,
                        onClick = { priority = p },
                        label = { Text(prefs.priorityLabel(p)) }
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(null to "نامشخص", 15 to "۱۵ دقیقه", 30 to "۳۰ دقیقه", 60 to "۶۰ دقیقه").forEach { (m, label) ->
                    FilterChip(
                        selected = selectedEst == m,
                        onClick = { selectedEst = m },
                        label = { Text(label) }
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = isFixed,
                    onClick = { isFixed = !isFixed },
                    label = { Text("قرار قطعی (جابه‌جا نشود)") }
                )
                FilterChip(
                    selected = recurrence == RecurrenceRule.DAILY,
                    onClick = {
                        recurrence = if (recurrence == RecurrenceRule.DAILY) RecurrenceRule.NONE else RecurrenceRule.DAILY
                    },
                    label = { Text("تکرار روزانه") }
                )
            }

            Button(
                onClick = {
                    onSave(title, listType, priority, selectedEst, selectedDayOffset, selectedHour, 0, isFixed, category, recurrence)
                    onDismiss()
                },
                enabled = title.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_quick_task_button")
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("ثبت کار")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickAddNoteSheet(
    onDismiss: () -> Unit,
    onSave: (title: String, content: String, category: String) -> Unit,
    initialTitle: String = "",
    initialContent: String = "",
    initialCategory: String = "ایده",
    isEditing: Boolean = false
) {
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var content by remember(initialContent) { mutableStateOf(initialContent) }
    var category by remember(initialCategory) { mutableStateOf(initialCategory.ifBlank { "ایده" }) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isEditing) "ویرایش یادداشت" else "ثبت سریع فکر یا یادداشت",
                    style = MaterialTheme.typography.titleLarge
                )
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("عنوان کوتاه (اختیاری)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("متن یادداشت یا ایده...") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_note_content_input")
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ایده", "کار", "شخصی", "خرید", "یادگیری").forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat) }
                    )
                }
            }
            Button(
                onClick = {
                    onSave(title, content, category)
                    onDismiss()
                },
                enabled = content.isNotBlank() || title.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_quick_note_button")
            ) {
                Text(if (isEditing) "ثبت تغییرات" else "ذخیره یادداشت")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickAddReminderSheet(
    onDismiss: () -> Unit,
    onSave: (title: String, minutesFromNow: Int) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var delayMin by remember { mutableIntStateOf(30) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AlarmAdd, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("تنظیم یادآوری سریع", style = MaterialTheme.typography.titleLarge)
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("چه چیزی را یادآوری کنم؟") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_reminder_title_input")
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5 to "۵ دقیقه دیگر", 15 to "۱۵ دقیقه دیگر", 30 to "۳۰ دقیقه دیگر", 60 to "۱ ساعت دیگر", 180 to "۳ ساعت دیگر")
                    .forEach { (m, label) ->
                        FilterChip(
                            selected = delayMin == m,
                            onClick = { delayMin = m },
                            label = { Text(label) }
                        )
                    }
            }
            Button(
                onClick = {
                    onSave(title, delayMin)
                    onDismiss()
                },
                enabled = title.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_quick_reminder_button")
            ) {
                Text("فعال‌سازی یادآوری")
            }
        }
    }
}

@Composable
fun AdhdFocusTimerDialog(
    taskTitle: String,
    initialMinutes: Int = 5,
    onDismiss: () -> Unit,
    onCompleteSession: (minutes: Int) -> Unit
) {
    var totalSeconds by remember { mutableIntStateOf(initialMinutes * 60) }
    var remainingSeconds by remember { mutableIntStateOf(initialMinutes * 60) }
    var running by remember { mutableStateOf(true) }

    LaunchedEffect(running) {
        while (running && remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds--
        }
        if (running && remainingSeconds == 0) {
            running = false
            onCompleteSession((totalSeconds / 60).coerceAtLeast(1))
            onDismiss()
        }
    }

    val mins = remainingSeconds / 60
    val secs = remainingSeconds % 60
    val clockStr = JalaliCalendar.toPersianDigits("%02d:%02d".format(mins, secs))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("شروع آرام ۵ دقیقه‌ای") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = taskTitle,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = clockStr,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "فقط چند دقیقه بدون وسواس شروع کن؛ همین کافیست.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = totalSeconds == 5 * 60,
                        onClick = {
                            totalSeconds = 5 * 60
                            remainingSeconds = 5 * 60
                        },
                        label = { Text("۵ دقیقه") }
                    )
                    FilterChip(
                        selected = totalSeconds == 15 * 60,
                        onClick = {
                            totalSeconds = 15 * 60
                            remainingSeconds = 15 * 60
                        },
                        label = { Text("۱۵ دقیقه") }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val elapsedMin = ((totalSeconds - remainingSeconds) / 60).coerceAtLeast(1)
                    onCompleteSession(elapsedMin)
                    onDismiss()
                }
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("ثبت تمرکز")
            }
        },
        dismissButton = {
            Row {
                OutlinedButton(onClick = { running = !running }) {
                    Icon(
                        if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (running) "مکث" else "ادامه")
                }
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = onDismiss) {
                    Text("بستن")
                }
            }
        }
    )
}
