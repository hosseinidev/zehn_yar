package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.example.core.time.JalaliCalendar
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClaySheetContainerColor
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.isClayDarkTheme
import kotlinx.coroutines.delay

@Composable
fun CalmEmptyState(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    ClayCard(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp),
        shape = RoundedCornerShape(28.dp)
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
                    .clip(RoundedCornerShape(22.dp)),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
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
                ClayPrimaryButton(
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scrollState = rememberScrollState()

    val isDark = isClayDarkTheme()
    val accentViolet = if (isDark) ClayVioletDark else ClayViolet

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = ClaySheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        contentWindowInsets = { WindowInsets(0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Sticky Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isEditing) "ویرایش یادداشت" else "ثبت سریع فکر یا یادداشت",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_quick_note_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "بستن", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            // Scrollable Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .testTag("quick_note_scroll_container"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("عنوان کوتاه (اختیاری)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_note_title_input")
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("ایده", "کار", "شخصی", "خرید", "یادگیری").forEach { cat ->
                        ClayPill(
                            selected = category == cat,
                            color = accentViolet,
                            onClick = { category = cat }
                        ) {
                            Text(cat, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            // Sticky Footer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                ClayPrimaryButton(
                    onClick = {
                        onSave(title, content, category)
                        onDismiss()
                    },
                    enabled = content.isNotBlank() || title.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("save_quick_note_button")
                ) {
                    Text(if (isEditing) "ثبت تغییرات" else "ذخیره یادداشت")
                }
            }
        }
    }
}

fun computeElapsedFocusMinutes(workedMs: Long): Int =
    (workedMs.coerceAtLeast(0L) / 60_000L).toInt()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdhdFocusTimerDialog(
    taskTitle: String,
    initialMinutes: Int = 5,
    usePersianDigits: Boolean = true,
    clockMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    onDismiss: () -> Unit,
    onCompleteSession: (minutes: Int) -> Unit
) {
    var totalSeconds by rememberSaveable(taskTitle, initialMinutes) { mutableIntStateOf(initialMinutes * 60) }
    var remainingMsAtRunStart by rememberSaveable(taskTitle, initialMinutes) { mutableLongStateOf(initialMinutes * 60_000L) }
    var remainingSeconds by rememberSaveable(taskTitle, initialMinutes) { mutableIntStateOf(initialMinutes * 60) }
    var accumulatedWorkedMs by rememberSaveable(taskTitle, initialMinutes) { mutableLongStateOf(0L) }
    var activeRunStartMs by rememberSaveable(taskTitle, initialMinutes) { mutableLongStateOf(clockMillis()) }
    var running by rememberSaveable(taskTitle, initialMinutes) { mutableStateOf(true) }
    var sessionCompleted by rememberSaveable(taskTitle, initialMinutes) { mutableStateOf(false) }

    fun flushActiveRunMs(): Long {
        val startedAt = activeRunStartMs
        val delta = if (startedAt >= 0L) (clockMillis() - startedAt).coerceAtLeast(0L) else 0L
        if (delta > 0L) {
            accumulatedWorkedMs += delta
            remainingMsAtRunStart = (remainingMsAtRunStart - delta).coerceAtLeast(0L)
            remainingSeconds = ((remainingMsAtRunStart + 999L) / 1_000L).toInt().coerceAtLeast(0)
        }
        activeRunStartMs = -1L
        return accumulatedWorkedMs
    }

    fun switchPreset(targetMinutes: Int) {
        if (sessionCompleted) return
        if (running) {
            flushActiveRunMs()
            activeRunStartMs = clockMillis()
        }
        val nextTotal = targetMinutes * 60
        totalSeconds = nextTotal
        remainingSeconds = nextTotal
        remainingMsAtRunStart = nextTotal * 1_000L
    }

    LaunchedEffect(running, totalSeconds) {
        if (!running || sessionCompleted) return@LaunchedEffect
        if (activeRunStartMs < 0L) {
            activeRunStartMs = clockMillis()
        }
        while (running && !sessionCompleted) {
            val startedAt = activeRunStartMs
            val elapsed = if (startedAt >= 0L) (clockMillis() - startedAt).coerceAtLeast(0L) else 0L
            val leftMs = (remainingMsAtRunStart - elapsed).coerceAtLeast(0L)
            remainingSeconds = ((leftMs + 999L) / 1_000L).toInt().coerceAtLeast(0)
            if (leftMs <= 0L) break
            delay(minOf(250L, leftMs))
        }
        if (running && remainingSeconds == 0 && !sessionCompleted) {
            sessionCompleted = true
            val workedMs = flushActiveRunMs()
            running = false
            val completedMinutes = computeElapsedFocusMinutes(workedMs)
            onCompleteSession(completedMinutes)
            onDismiss()
        }
    }

    val mins = remainingSeconds / 60
    val secs = remainingSeconds % 60
    val clockRaw = "%02d:%02d".format(mins, secs)
    val clockStr = if (usePersianDigits) JalaliCalendar.toPersianDigits(clockRaw) else clockRaw
    val activePresetMinutes = (totalSeconds / 60).coerceAtLeast(1)
    val presetLabel = if (usePersianDigits) JalaliCalendar.toPersianDigits(activePresetMinutes.toString()) else activePresetMinutes.toString()

    val isDark = isClayDarkTheme()
    val accentViolet = if (isDark) ClayVioletDark else ClayViolet

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = ClaySheetContainerColor(),
        title = {
            Text(
                "تمرکز آرام ($presetLabel دقیقه‌ای)",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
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
                    fontWeight = FontWeight.Bold,
                    color = accentViolet
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "فقط چند دقیقه بدون وسواس شروع کن؛ همین کافیست.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5, 15, 25).forEach { preset ->
                        val pStr = if (usePersianDigits) JalaliCalendar.toPersianDigits(preset.toString()) else preset.toString()
                        ClayPill(
                            selected = totalSeconds == preset * 60,
                            color = accentViolet,
                            onClick = { switchPreset(preset) }
                        ) {
                            Text("$pStr دقیقه", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            ClayPrimaryButton(
                onClick = {
                    if (!sessionCompleted) {
                        sessionCompleted = true
                        val workedMs = flushActiveRunMs()
                        running = false
                        val elapsedMin = computeElapsedFocusMinutes(workedMs)
                        onCompleteSession(elapsedMin)
                        onDismiss()
                    }
                }
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("ثبت تمرکز")
            }
        },
        dismissButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ClayTonalButton(
                    onClick = {
                        if (sessionCompleted) return@ClayTonalButton
                        if (running) {
                            flushActiveRunMs()
                            running = false
                        } else {
                            activeRunStartMs = clockMillis()
                            running = true
                        }
                    }
                ) {
                    Icon(
                        if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (running) "مکث" else "ادامه")
                }
                TextButton(
                    onClick = {
                        flushActiveRunMs()
                        running = false
                        onDismiss()
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("بستن")
                }
            }
        }
    )
}
