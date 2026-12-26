package com.example.reminders

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.MainActivity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.repo.ActiveOwnerResolver
import com.example.core.time.JalaliCalendar
import com.example.ui.theme.ClayAmbientBackground
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayMintDark
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPeachDark
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.isClayDarkTheme
import com.example.ui.theme.ZehnYarTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AlarmDisplayState(
    val reminderId: Long,
    val title: String,
    val message: String,
    val priority: TaskPriority,
    val alertMode: ReminderAlertMode,
    val scheduledTimeLabel: String,
    val taskTitle: String? = null,
    val subSteps: List<String> = emptyList(),
    val snoozeCount: Int = 0,
    val isPreview: Boolean = false
)

class ReminderAlarmActivity : ComponentActivity() {

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var activeReminderId: Long = -1L
    private var activeOwnerId: String = ""
    private var activeTaskId: Long? = null
    private var isPreviewMode: Boolean = false
    private var userHandledAction: Boolean = false

    private var alarmState by mutableStateOf<AlarmDisplayState?>(null)
    private var uiPrefs by mutableStateOf(UserPreferences())

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        configureLockScreenWindowFlags()
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                performAction(ReminderConstants.ACTION_DISMISS)
            }
        })

        handleIntent(intent)

        lifecycleScope.launch {
            ReminderAlarmBus.dismissedReminderIds.collect { dismissedId ->
                if (!isPreviewMode && dismissedId == activeReminderId) {
                    stopAlarmEffects()
                    finish()
                }
            }
        }

        // Safety auto-silence after 90 seconds while leaving notification on screen
        lifecycleScope.launch {
            delay(90_000L)
            stopAlarmEffects()
        }

        setContent {
            ZehnYarTheme(
                darkTheme = true,
                isRtl = uiPrefs.language == "fa",
                fontScale = uiPrefs.fontScale
            ) {
                val state = alarmState ?: AlarmDisplayState(
                    reminderId = activeReminderId,
                    title = "یادآور ذهن‌یار",
                    message = "وقت رسیدگی به این کار است.",
                    priority = TaskPriority.HIGH,
                    alertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
                    scheduledTimeLabel = "",
                    isPreview = isPreviewMode
                )
                ReminderAlarmScreen(
                    state = state,
                    onMarkDone = { performAction(ReminderConstants.ACTION_COMPLETE) },
                    onSnooze = { minutes -> performSnooze(minutes) },
                    onDismiss = { performAction(ReminderConstants.ACTION_DISMISS) },
                    onOpenInApp = { openMainAppDetails() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stopAlarmEffects()
        handleIntent(intent)
    }

    override fun onDestroy() {
        stopAlarmEffects()
        if (isFinishing && !isPreviewMode && !userHandledAction && activeReminderId > 0L) {
            ReminderAlarmBus.emitDismissed(activeReminderId)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(ReminderConstants.notificationIdFor(activeReminderId))
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenWindowFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_ALLOW_LOCK_WHILE_SCREEN_ON
        )
    }

    private fun handleIntent(intent: Intent?) {
        activeReminderId = intent?.getLongExtra(ReminderConstants.EXTRA_REMINDER_ID, -1L) ?: -1L
        isPreviewMode = intent?.getBooleanExtra(ReminderConstants.EXTRA_IS_PREVIEW, false) == true
        userHandledAction = false
        val intentOwnerId = intent?.getStringExtra(ReminderConstants.EXTRA_OWNER_ID)?.takeIf { it.isNotBlank() }

        lifecycleScope.launch {
            val resolvedOwnerId = intentOwnerId ?: ActiveOwnerResolver.resolveActiveOwnerId(applicationContext)
            activeOwnerId = resolvedOwnerId
            val prefsRepo = UserPreferencesRepository(applicationContext, resolvedOwnerId)
            val prefs = withContext(Dispatchers.IO) { prefsRepo.getSnapshot() }
            uiPrefs = prefs

            if (isPreviewMode || activeReminderId <= 0L) {
                val previewState = AlarmDisplayState(
                    reminderId = -1L,
                    title = "آزمایش یادآور تمام‌صفحه ذهن‌یار",
                    message = "این صفحه حتی زمانی که گوشی قفل یا صفحه خاموش باشد برای کارهای مهم ظاهر می‌شود و زنگ یادآوری پخش می‌کند.",
                    priority = TaskPriority.URGENT,
                    alertMode = prefs.reminderAlertMode,
                    scheduledTimeLabel = JalaliCalendar.formatDateTimeFa(
                        System.currentTimeMillis(),
                        prefs.timeZoneId,
                        prefs.usePersianDigits
                    ),
                    taskTitle = "نمونه کار متصل: آماده‌سازی جلسه",
                    subSteps = listOf("باز کردن یادداشت‌های جلسه", "مرور نکات کلیدی"),
                    isPreview = true
                )
                alarmState = previewState
                startAlarmEffects(prefs.reminderAlertMode)
                return@launch
            }

            val loaded = withContext(Dispatchers.IO) {
                val db = AppDatabase.getInstance(applicationContext)
                val rem: ReminderEntity? = db.reminderDao().getReminderById(activeReminderId)
                    ?.takeIf { it.ownerId == activeOwnerId }
                val task: TaskEntity? = rem?.taskId?.let { db.taskDao().getTaskById(it) }
                    ?.takeIf { it.ownerId == activeOwnerId }
                val steps: List<SubStepEntity> = task?.let { db.taskDao().getSubStepsOnce(it.id) }.orEmpty()
                Triple(rem, task, steps)
            }

            val rem = loaded.first
            val task = loaded.second
            val steps = loaded.third
            activeTaskId = rem?.taskId

            if (rem == null) {
                finish()
                return@launch
            }

            val mode = runCatching { ReminderAlertMode.valueOf(rem.alertMode) }
                .getOrDefault(prefs.reminderAlertMode)
            val priority = runCatching { TaskPriority.valueOf(rem.priority) }
                .getOrDefault(if (rem.isImportant) TaskPriority.HIGH else TaskPriority.MEDIUM)
            val tz = rem.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }

            alarmState = AlarmDisplayState(
                reminderId = rem.id,
                title = rem.title,
                message = rem.message.ifBlank {
                    prefs.customReminderMessage.ifBlank { "وقت انجام این کار است — فقط قدم اول را بردار." }
                },
                priority = priority,
                alertMode = mode,
                scheduledTimeLabel = JalaliCalendar.formatDateTimeFa(
                    rem.triggerAtUtc,
                    tz,
                    prefs.usePersianDigits
                ),
                taskTitle = task?.title,
                subSteps = steps.filter { !it.isDone }.take(3).map { it.title },
                snoozeCount = rem.snoozeCount,
                isPreview = false
            )
            startAlarmEffects(mode)
        }
    }

    private fun startAlarmEffects(mode: ReminderAlertMode) {
        if (mode == ReminderAlertMode.SILENT_BANNER) return

        // Vibrate pattern
        runCatching {
            val pattern = if (mode == ReminderAlertMode.PERSISTENT_URGENT) {
                longArrayOf(0, 600, 300, 600, 300)
            } else {
                longArrayOf(0, 380, 280, 380, 600)
            }
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator = vib
            if (vib != null && vib.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(pattern, 0)
                }
            }
        }

        if (mode == ReminderAlertMode.VIBRATE_ONLY) return

        // Play alarm ringtone with USAGE_ALARM and per-URI fallback if prepare() throws
        val candidateUris = listOfNotNull(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ).distinct()
        for (uri in candidateUris) {
            var player: MediaPlayer? = null
            val started = runCatching {
                player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(applicationContext, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }.isSuccess
            if (started && player != null) {
                mediaPlayer = player
                break
            } else {
                runCatching { player?.release() }
            }
        }
    }

    private fun stopAlarmEffects() {
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.reset()
                it.release()
            }
        }
        mediaPlayer = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun performAction(actionName: String) {
        userHandledAction = true
        stopAlarmEffects()
        if (!isPreviewMode && activeReminderId > 0L) {
            sendBroadcast(
                Intent(applicationContext, ReminderReceiver::class.java).apply {
                    action = actionName
                    putExtra(ReminderConstants.EXTRA_REMINDER_ID, activeReminderId)
                    if (activeOwnerId.isNotBlank()) putExtra(ReminderConstants.EXTRA_OWNER_ID, activeOwnerId)
                }
            )
        }
        finish()
    }

    private fun performSnooze(minutes: Int) {
        userHandledAction = true
        stopAlarmEffects()
        if (!isPreviewMode && activeReminderId > 0L) {
            sendBroadcast(
                Intent(applicationContext, ReminderReceiver::class.java).apply {
                    action = ReminderConstants.ACTION_SNOOZE
                    putExtra(ReminderConstants.EXTRA_REMINDER_ID, activeReminderId)
                    if (activeOwnerId.isNotBlank()) putExtra(ReminderConstants.EXTRA_OWNER_ID, activeOwnerId)
                    putExtra(ReminderConstants.EXTRA_SNOOZE_MINUTES, minutes)
                }
            )
        }
        finish()
    }

    private fun openMainAppDetails() {
        userHandledAction = true
        stopAlarmEffects()
        if (!isPreviewMode && activeReminderId > 0L) {
            sendBroadcast(
                Intent(applicationContext, ReminderReceiver::class.java).apply {
                    action = ReminderConstants.ACTION_DISMISS
                    putExtra(ReminderConstants.EXTRA_REMINDER_ID, activeReminderId)
                    if (activeOwnerId.isNotBlank()) putExtra(ReminderConstants.EXTRA_OWNER_ID, activeOwnerId)
                }
            )
        }
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (activeReminderId > 0L) putExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, activeReminderId)
            activeTaskId?.let { putExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km != null && km.isKeyguardLocked) {
                km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        startActivity(launchIntent)
                        finish()
                    }

                    override fun onDismissCancelled() {
                        startActivity(launchIntent)
                        finish()
                    }
                })
                return
            }
        }
        startActivity(launchIntent)
        finish()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderAlarmScreen(
    state: AlarmDisplayState,
    onMarkDone: () -> Unit,
    onSnooze: (Int) -> Unit,
    onDismiss: () -> Unit,
    onOpenInApp: () -> Unit
) {
    val isDark = isClayDarkTheme()
    val accent = when (state.priority) {
        TaskPriority.URGENT -> if (isDark) ClayCoralDark else ClayCoral
        TaskPriority.HIGH -> if (isDark) ClayPeachDark else ClayPeach
        else -> if (isDark) ClayVioletDark else ClayViolet
    }
    val mintAccent = if (isDark) ClayMintDark else ClayMint
    val violetAccent = if (isDark) ClayVioletDark else ClayViolet
    val transition = rememberInfiniteTransition(label = "alarm_pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    ClayAmbientBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Pulsing Clay Alarm Beacon
            Box(
                modifier = Modifier
                    .size(124.dp)
                    .scale(pulseScale)
                    .background(accent.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                ClayDotBadge(
                    color = accent,
                    size = 86.dp
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Alarm,
                        contentDescription = "آلارم یادآور",
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClayPill(color = accent, selected = true) {
                    Text(
                        text = if (state.isPreview) {
                            "پیش‌نمایش تمام‌صفحه"
                        } else {
                            "یادآور ${state.priority.labelFa}"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (state.scheduledTimeLabel.isNotBlank()) {
                    ClayPill(color = violetAccent, selected = false) {
                        Text(
                            text = state.scheduledTimeLabel,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                if (state.snoozeCount > 0) {
                    ClayPill(color = mintAccent, selected = false) {
                        Text(
                            text = "تعویق ${JalaliCalendar.toPersianDigits(state.snoozeCount.toString())} بار",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            // Main Tactile Clay Alarm Card
            ClayCard(
                accentColor = accent,
                elevated = true,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alarm_screen_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (!state.taskTitle.isNullOrBlank()) {
                        ClayInsetWell(
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = state.taskTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = violetAccent,
                                    fontWeight = FontWeight.SemiBold
                                )
                                state.subSteps.forEachIndexed { idx, step ->
                                    Text(
                                        text = "${JalaliCalendar.toPersianDigits((idx + 1).toString())}. $step",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Primary Mint Clay Complete CTA
            ClayPrimaryButton(
                onClick = onMarkDone,
                containerColor = mintAccent,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("alarm_complete_button")
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White)
                Spacer(Modifier.width(8.dp))
                Text(
                    "انجام شد",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = androidx.compose.ui.graphics.Color.White
                )
            }

            // Variable Snooze Choices
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "به تعویق انداختن یادآور",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(5 to "۵ دقیقه", 15 to "۱۵ دقیقه", 60 to "۱ ساعت").forEach { (mins, label) ->
                        ClayTonalButton(
                            onClick = { onSnooze(mins) },
                            modifier = Modifier.testTag("alarm_snooze_${mins}_button")
                        ) {
                            Icon(Icons.Rounded.Snooze, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(label)
                        }
                    }
                }
            }

            // Dismiss & Open In App
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ClayTonalButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("alarm_dismiss_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("بستن زنگ")
                }
                ClayTonalButton(
                    onClick = onOpenInApp,
                    modifier = Modifier.testTag("alarm_open_app_button")
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("باز کردن در برنامه")
                }
            }
        }
    }
}
