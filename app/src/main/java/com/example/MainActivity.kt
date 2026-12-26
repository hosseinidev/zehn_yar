package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.ai.configureAppCheck
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.time.JalaliCalendar
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderConstants
import com.example.ui.MainViewModel
import com.example.ui.components.ListsAndCategoriesManagerSheet
import com.example.ui.components.QuickAddNoteSheet
import com.example.ui.components.ReminderDraft
import com.example.ui.components.ReminderEditorSheet
import com.example.ui.components.TaskEditorSheet
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.DualListsScreen
import com.example.ui.screens.NotesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.screens.TrackingScreen
import com.example.ui.screens.signOutUser
import com.example.ui.theme.ClayAmbientBackground
import com.example.ui.theme.ClayBottomDock
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayDockItem
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDarkHero
import com.example.ui.theme.ZehnYarTheme
import com.example.ui.theme.clayBorder
import com.example.ui.theme.clayElevation
import com.example.ui.theme.isClayDarkTheme
import com.example.widgets.TodayTasksWidgetProvider
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

enum class AppTab(
    val route: String,
    val labelFa: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    TODAY("today", "امروز", Icons.Rounded.Today, Icons.Outlined.Today),
    ASSISTANT("assistant", "دستیار", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome),
    LISTS("lists", "کارها", Icons.Rounded.Checklist, Icons.Outlined.Checklist),
    NOTES("notes", "یادداشت", Icons.Rounded.EditNote, Icons.Outlined.EditNote)
}

private enum class SubScreen {
    NONE,
    INSIGHTS,
    SETTINGS
}

private fun authStateFlow(context: android.content.Context): Flow<FirebaseUser?> = callbackFlow {
    if (FirebaseApp.getApps(context).isEmpty()) {
        trySend(null)
        awaitClose { }
        return@callbackFlow
    }
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    Firebase.auth.addAuthStateListener(listener)
    trySend(Firebase.auth.currentUser)
    awaitClose { Firebase.auth.removeAuthStateListener(listener) }
}

class MainActivity : ComponentActivity() {
    private var deepLinkTaskId by mutableLongStateOf(-1L)
    private var deepLinkReminderId by mutableLongStateOf(-1L)
    private var deepLinkRescheduleMode by mutableStateOf(false)
    private var deepLinkWidgetAction by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureAppCheck(this, intent)
        consumeNotificationIntent(intent)

        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val initialUser = remember(context) {
                if (FirebaseApp.getApps(context).isNotEmpty()) Firebase.auth.currentUser else null
            }
            val currentUser by remember(context) { authStateFlow(context) }
                .collectAsStateWithLifecycle(initialValue = initialUser)

            val userId = currentUser?.uid.orEmpty()
            val isSignedIn = currentUser != null

            key(userId) {
                val vm: MainViewModel = viewModel(
                    key = userId.ifBlank { "local-guest" },
                    factory = MainViewModel.provideFactory(
                        context = context,
                        userId = userId,
                        enableCloudSync = isSignedIn
                    )
                )
                val uiState by vm.uiState.collectAsStateWithLifecycle()
                ZehnYarTheme(
                    isRtl = uiState.prefs.language == "fa",
                    fontScale = uiState.prefs.fontScale
                ) {
                    ZehnYarAppShell(
                        viewModel = vm,
                        isSignedIn = isSignedIn,
                        userEmail = currentUser?.email,
                        deepLinkTaskId = deepLinkTaskId,
                        deepLinkReminderId = deepLinkReminderId,
                        deepLinkRescheduleMode = deepLinkRescheduleMode,
                        deepLinkWidgetAction = deepLinkWidgetAction,
                        onConsumeDeepLink = {
                            deepLinkTaskId = -1L
                            deepLinkReminderId = -1L
                            deepLinkRescheduleMode = false
                            deepLinkWidgetAction = null
                        },
                        onSignOut = {
                            scope.launch {
                                vm.teardownSessionForSignOut()
                                signOutUser(context)
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationIntent(intent)
    }

    private fun consumeNotificationIntent(intent: Intent?) {
        if (intent == null) return
        val tId = intent.getLongExtra(ReminderConstants.EXTRA_OPEN_TASK_ID, -1L)
        val rId = intent.getLongExtra(ReminderConstants.EXTRA_OPEN_REMINDER_ID, -1L)
        val reschedule = intent.getBooleanExtra(ReminderConstants.EXTRA_RESCHEDULE_MODE, false)
        val widgetAction = intent.getStringExtra(TodayTasksWidgetProvider.EXTRA_WIDGET_ACTION)
        if (tId > 0L) deepLinkTaskId = tId
        if (rId > 0L) deepLinkReminderId = rId
        deepLinkRescheduleMode = reschedule
        if (!widgetAction.isNullOrBlank()) {
            deepLinkWidgetAction = widgetAction
        }
    }
}

@Composable
fun ZehnYarAppShell(
    viewModel: MainViewModel,
    isSignedIn: Boolean = false,
    userEmail: String? = null,
    deepLinkTaskId: Long = -1L,
    deepLinkReminderId: Long = -1L,
    deepLinkRescheduleMode: Boolean = false,
    deepLinkWidgetAction: String? = null,
    onConsumeDeepLink: () -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by remember { mutableStateOf(AppTab.TODAY) }
    var activeSubScreen by remember { mutableStateOf(SubScreen.NONE) }
    var openListsRemindersTab by remember { mutableStateOf(false) }
    var listsShowingReminders by remember { mutableStateOf(false) }
    var voiceAutoStartRequestId by remember { mutableIntStateOf(0) }

    var taskEditorListKey by remember { mutableStateOf<String?>(null) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var showReminderEditor by remember { mutableStateOf(false) }
    var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }
    var showListsManager by remember { mutableStateOf(false) }

    var showQuickAddNote by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<NoteEntity?>(null) }
    var activeAlarmReminder by remember { mutableStateOf<ReminderEntity?>(null) }
    var explicitlyRemovedTaskReminders by remember { mutableStateOf(false) }
    val activeAlarmQueue by ReminderAlarmBus.activeQueue.collectAsStateWithLifecycle()

    // Keep foreground state, timezone, and lockscreen alarm permissions synced
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> ReminderAlarmBus.setAppForeground(true)
                Lifecycle.Event.ON_RESUME -> {
                    ReminderAlarmBus.setAppForeground(true)
                    val prevCaps = viewModel.uiState.value.reminderCapabilities
                    viewModel.onAppResumedForReminderPermissions(prevCaps)
                }
                Lifecycle.Event.ON_STOP -> {
                    ReminderAlarmBus.setAppForeground(false)
                    viewModel.voiceManager.stopSpeaking()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            ReminderAlarmBus.setAppForeground(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(activeAlarmQueue, uiState.reminders) {
        val nextQueuedId = activeAlarmQueue.firstOrNull()
        if (nextQueuedId != null) {
            if (activeAlarmReminder?.id != nextQueuedId) {
                val matched = viewModel.uiState.value.reminders.firstOrNull { it.id == nextQueuedId }
                    ?: viewModel.repo.getReminderById(nextQueuedId)
                if (matched != null) {
                    activeAlarmReminder = matched
                } else {
                    ReminderAlarmBus.acknowledgeDismissed(nextQueuedId)
                }
            }
        } else {
            activeAlarmReminder = null
        }
    }

    LaunchedEffect(viewModel) {
        ReminderAlarmBus.triggeredReminderIds.collect { remId ->
            val matched = viewModel.uiState.value.reminders.firstOrNull { it.id == remId }
                ?: viewModel.repo.getReminderById(remId)
            if (matched != null && activeAlarmReminder == null) {
                activeAlarmReminder = matched
            }
        }
    }

    LaunchedEffect(viewModel) {
        ReminderAlarmBus.dismissedReminderIds.collect { remId ->
            if (activeAlarmReminder?.id == remId) {
                activeAlarmReminder = null
            }
        }
    }

    // Handle notification deep-link navigation ("مشاهده جزئیات" or "تغییر زمان")
    LaunchedEffect(deepLinkTaskId, deepLinkReminderId, deepLinkRescheduleMode, uiState.tasks, uiState.reminders) {
        if (deepLinkRescheduleMode && deepLinkReminderId > 0L) {
            val matched = uiState.reminders.firstOrNull { it.id == deepLinkReminderId }
            if (matched != null) {
                currentTab = AppTab.LISTS
                openListsRemindersTab = true
                editingReminder = matched
                onConsumeDeepLink()
            } else {
                kotlinx.coroutines.delay(900L)
                onConsumeDeepLink()
            }
        } else if (deepLinkTaskId > 0L) {
            val matched = uiState.tasks.firstOrNull { it.id == deepLinkTaskId }
            if (matched != null) {
                currentTab = AppTab.LISTS
                editingTask = matched
                onConsumeDeepLink()
            } else {
                kotlinx.coroutines.delay(900L)
                onConsumeDeepLink()
            }
        } else if (deepLinkReminderId > 0L) {
            val matched = uiState.reminders.firstOrNull { it.id == deepLinkReminderId }
            if (matched != null) {
                currentTab = AppTab.LISTS
                openListsRemindersTab = true
                editingReminder = matched
                onConsumeDeepLink()
            } else {
                kotlinx.coroutines.delay(900L)
                onConsumeDeepLink()
            }
        }
    }

    // Handle home screen widget quick actions
    LaunchedEffect(deepLinkWidgetAction) {
        when (deepLinkWidgetAction) {
            TodayTasksWidgetProvider.WIDGET_ACTION_OPEN_TODAY -> {
                activeSubScreen = SubScreen.NONE
                currentTab = AppTab.TODAY
                onConsumeDeepLink()
            }
            TodayTasksWidgetProvider.WIDGET_ACTION_QUICK_ADD -> {
                activeSubScreen = SubScreen.NONE
                currentTab = AppTab.TODAY
                taskEditorListKey = TaskListType.PRIMARY_FOCUS.name
                onConsumeDeepLink()
            }
            TodayTasksWidgetProvider.WIDGET_ACTION_VOICE_CAPTURE -> {
                activeSubScreen = SubScreen.NONE
                currentTab = AppTab.ASSISTANT
                voiceAutoStartRequestId += 1
                onConsumeDeepLink()
            }
            else -> Unit
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshReminderCapabilities()
        if (granted) {
            viewModel.reconcileMissedRemindersCatchUp()
        }
    }

    fun ensureNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(uiState.statusBannerFa, uiState.cloudSyncError) {
        val msg = uiState.statusBannerFa ?: uiState.cloudSyncError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissBanner()
    }

    // Render Foreground Alarm Dialog globally BEFORE subscreen early returns (`P4-ALARM-01`)
    activeAlarmReminder?.let { alarmRem ->
        ForegroundReminderAlarmDialog(
            reminder = alarmRem,
            timeZoneId = uiState.prefs.timeZoneId,
            usePersianDigits = uiState.prefs.usePersianDigits,
            onMarkDone = {
                viewModel.completeReminderById(alarmRem.id)
                activeAlarmReminder = null
            },
            onSnooze = { minutes ->
                viewModel.snoozeReminder(alarmRem.id, minutes)
                activeAlarmReminder = null
            },
            onDismiss = {
                viewModel.dismissActiveAlarmReminder(alarmRem.id)
                activeAlarmReminder = null
            },
            onOpenDetails = {
                viewModel.dismissActiveAlarmReminder(alarmRem.id)
                activeAlarmReminder = null
                activeSubScreen = SubScreen.NONE
                currentTab = AppTab.LISTS
                openListsRemindersTab = true
                editingReminder = alarmRem
            }
        )
    }

    uiState.pendingReminderPermissionPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.onDismissPermissionPrompt() },
            title = {
                Text(
                    text = "مجوز لازم برای زنگ دقیق و تمام‌صفحه",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = prompt.summaryFa,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.onOpenSettingsFromPermissionPrompt() },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("permission_dialog_open_settings_button")
                ) {
                    Text("باز کردن تنظیمات")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        viewModel.onContinueWithPermissionWarning()
                        showReminderEditor = false
                        editingReminder = null
                    },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("permission_dialog_continue_warning_button")
                ) {
                    Text("ادامه با هشدار")
                }
            },
            modifier = Modifier.testTag("reminder_permission_blocking_dialog")
        )
    }

    when (activeSubScreen) {
        SubScreen.SETTINGS -> {
            BackHandler { activeSubScreen = SubScreen.NONE }
            SettingsScreen(
                prefs = uiState.prefs,
                isSignedIn = isSignedIn,
                userEmail = userEmail,
                offlineModelState = uiState.offlineVoiceModelState,
                reminderCapabilities = uiState.reminderCapabilities,
                hasGuestDataToImport = uiState.hasGuestDataToImport,
                onImportGuestData = { viewModel.importGuestDataIntoAccount() },
                onBack = { activeSubScreen = SubScreen.NONE },
                onSignOut = {
                    activeSubScreen = SubScreen.NONE
                    onSignOut()
                },
                onSetOfflineDictationImmediate = { viewModel.setPreferOfflineDictation(it) },
                onSelectActiveProviderImmediate = { viewModel.setActiveProviderImmediate(it) },
                onDownloadOfflineVoice = { viewModel.voiceManager.downloadOfflinePersianModel() },
                onDeleteOfflineVoice = { viewModel.voiceManager.deleteOfflinePersianModel() },
                onFetchModels = { pid, baseUrl, key -> viewModel.fetchProviderModels(pid, baseUrl, key) },
                onRequestNotificationPermission = { ensureNotificationPermissionIfNeeded() },
                onOpenNotificationSettings = { viewModel.openNotificationSettings() },
                onOpenExactAlarmSettings = { viewModel.openExactAlarmSettings() },
                onOpenBatteryOptimizationSettings = { viewModel.openBatteryOptimizationSettings() },
                onTestReminderNotification = { viewModel.sendTestReminderNotification() },
                onSavePersonalizationSettings = { fs, ht, hs, l1, l2, dp, urgFirst, pu, ph, pm, pl ->
                    viewModel.updatePersonalizationSettings(fs, ht, hs, l1, l2, dp, urgFirst, pu, ph, pm, pl)
                },
                onSaveAlertSettings = { mode, lead, qEn, qS, qE, msg ->
                    ensureNotificationPermissionIfNeeded()
                    viewModel.updateAlertSettings(mode, lead, qEn, qS, qE, msg)
                },
                onSaveAiSettings = { active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM ->
                    viewModel.updateAiProviderSettings(
                        active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM
                    )
                },
                onSaveScheduleSettings = { tz, ws, we, maxF, brk, pd, tts, autoTz ->
                    viewModel.updateSchedulePreferences(tz, ws, we, maxF, brk, pd, tts, autoTz)
                },
                onClearAllLogs = { viewModel.clearAllAssistantMemoryAndChat() },
                reminderHealthReport = uiState.reminderHealthReport,
                onOpenChannelSettings = { viewModel.openChannelSettings(it) },
                onScheduleRealTestReminder60s = {
                    ensureNotificationPermissionIfNeeded()
                    viewModel.scheduleRealTestReminder60s()
                },
                onCleanupTestReminders = { viewModel.cleanupTestReminders() },
                isTestingAiConnection = uiState.isTestingAiConnection,
                lastAiDiagnosticReport = uiState.lastAiDiagnosticReport,
                onSelectActiveProviderChecked = { pid -> viewModel.selectActiveProviderChecked(pid) },
                onSaveAiSettingsChecked = { active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM ->
                    viewModel.saveAiProviderSettingsChecked(
                        active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM
                    )
                },
                onTestAiProviderConnection = { pid, draftPrefs ->
                    viewModel.testAiProviderConnection(pid, draftPrefs)
                },
                onRestoreLastWorkingAiConfig = { viewModel.restoreLastWorkingAiConfig() },
                onOpenFullScreenIntentSettings = { viewModel.openFullScreenIntentSettings() },
                onOpenNotificationPolicySettings = { viewModel.openNotificationPolicySettings() },
                onTriggerFullScreenTestAlarm = {
                    ensureNotificationPermissionIfNeeded()
                    viewModel.triggerFullScreenTestAlarm()
                },
                onSetAutoFailoverImmediate = { viewModel.setAutoFailoverEnabled(it) },
                onSetTtsEnabledImmediate = { viewModel.setTtsEnabledImmediate(it) },
                onSaveAiSettingsCheckedWithClear = { active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM, clrGd, clrOr, clrNv ->
                    viewModel.saveAiProviderSettingsChecked(
                        active, failover, gdEn, gdK, gdM, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM,
                        clearGeminiDirectKey = clrGd,
                        clearOpenRouterKey = clrOr,
                        clearNvidiaKey = clrNv
                    )
                }
            )
            return
        }

        SubScreen.INSIGHTS -> {
            BackHandler { activeSubScreen = SubScreen.NONE }
            TrackingScreen(
                uiState = uiState,
                onBack = { activeSubScreen = SubScreen.NONE },
                onDeleteMemoryFact = { viewModel.deleteMemoryFact(it) }
            )
            return
        }

        SubScreen.NONE -> Unit
    }

    if (currentTab != AppTab.TODAY) {
        BackHandler {
            openListsRemindersTab = false
            currentTab = AppTab.TODAY
        }
    }

    if (showListsManager) {
        ListsAndCategoriesManagerSheet(
            customLists = uiState.customLists,
            categories = uiState.categories,
            onCreateList = { t, s, c -> viewModel.createCustomList(t, s, c) },
            onUpdateList = { viewModel.updateCustomList(it) },
            onMoveListOrder = { id, d -> viewModel.moveCustomListOrder(id, d) },
            onDeleteList = { viewModel.deleteCustomList(it) },
            onCreateCategory = { n, c -> viewModel.createCategory(n, c) },
            onUpdateCategory = { cat, n, c -> viewModel.updateCategory(cat, n, c) },
            onMoveCategoryOrder = { id, d -> viewModel.moveCategoryOrder(id, d) },
            onDeleteCategory = { viewModel.deleteCategory(it) },
            onDismiss = { showListsManager = false },
            usePersianDigits = uiState.prefs.usePersianDigits
        )
    }

    if (taskEditorListKey != null || editingTask != null) {
        val targetTask = editingTask
        val defaultKey = taskEditorListKey ?: targetTask?.listType ?: TaskListType.PRIMARY_FOCUS.name
        androidx.compose.runtime.key(targetTask?.id ?: -1L, defaultKey) {
            TaskEditorSheet(
                prefs = uiState.prefs,
                existingTask = targetTask,
                existingReminders = targetTask?.let { uiState.remindersByTaskId[it.id].orEmpty() }.orEmpty(),
                defaultListKey = defaultKey,
                customLists = uiState.customLists,
                categories = uiState.categories,
                onOpenListsManager = { showListsManager = true },
                onDismiss = {
                    taskEditorListKey = null
                    editingTask = null
                    explicitlyRemovedTaskReminders = false
                },
                onSave = { title, desc, listKey, cat, prio, est, schedUtc, fixed, rec, interval, hint, rems ->
                    if (schedUtc != null || rems.isNotEmpty()) ensureNotificationPermissionIfNeeded()
                    viewModel.requestSaveTaskWithReminders(
                        existingTask = targetTask,
                        title = title,
                        description = desc,
                        listKey = listKey,
                        category = cat,
                        priority = prio,
                        estimatedMinutes = est,
                        scheduledAtUtc = schedUtc,
                        isFixedEvent = fixed,
                        recurrenceRule = rec,
                        recurrenceInterval = interval,
                        nextStepHint = hint,
                        reminderDrafts = rems,
                        explicitlyRemovedAllReminders = explicitlyRemovedTaskReminders
                    )
                },
                onExplicitlyRemovedRemindersChange = { explicitlyRemovedTaskReminders = it }
            )
        }
    }

    if (showReminderEditor || editingReminder != null) {
        val targetRem = editingReminder
        androidx.compose.runtime.key(targetRem?.id ?: -1L) {
            val initialDraft = if (targetRem != null) {
                ReminderDraft(
                    id = targetRem.id,
                    title = targetRem.title.removePrefix("یادآوری: ").trim(),
                    message = targetRem.message,
                    triggerAtUtc = targetRem.triggerAtUtc,
                    priority = runCatching { TaskPriority.valueOf(targetRem.priority) }.getOrDefault(TaskPriority.HIGH),
                    alertMode = runCatching { ReminderAlertMode.valueOf(targetRem.alertMode) }
                        .getOrDefault(uiState.prefs.reminderAlertMode),
                    repeatRule = runCatching { RecurrenceRule.valueOf(targetRem.repeatRule) }.getOrDefault(RecurrenceRule.NONE),
                    repeatInterval = targetRem.repeatInterval.coerceAtLeast(1),
                    isImportant = targetRem.isImportant,
                    offsetMinutesBeforeTask = targetRem.offsetMinutesBeforeTask,
                    isActive = targetRem.isActive,
                    isFired = targetRem.isFired,
                    snoozeCount = targetRem.snoozeCount,
                    baseTriggerAtUtc = targetRem.effectiveBaseTriggerAtUtc(),
                    scheduleLinkType = targetRem.scheduleLinkType,
                    isSnoozed = targetRem.isSnoozed
                )
            } else {
                ReminderDraft(
                    message = uiState.prefs.customReminderMessage,
                    priority = TaskPriority.HIGH,
                    alertMode = uiState.prefs.reminderAlertMode,
                    isImportant = true
                )
            }
            ReminderEditorSheet(
                prefs = uiState.prefs,
                initialDraft = initialDraft,
                tasks = uiState.tasks,
                selectedTaskId = targetRem?.taskId,
                autoDismissOnSave = false,
                onDismiss = {
                    showReminderEditor = false
                    editingReminder = null
                },
                onSave = { draft, linkedTaskId ->
                    ensureNotificationPermissionIfNeeded()
                    val savedImmediately = viewModel.requestSaveReminder(targetRem, draft, linkedTaskId)
                    if (savedImmediately) {
                        showReminderEditor = false
                        editingReminder = null
                    }
                }
            )
        }
    }

    if (showQuickAddNote || editingNote != null) {
        val targetNote = editingNote
        androidx.compose.runtime.key(targetNote?.id ?: -1L) {
            QuickAddNoteSheet(
                onDismiss = {
                    showQuickAddNote = false
                    editingNote = null
                },
                onSave = { title, content, cat ->
                    if (targetNote != null) {
                        viewModel.updateNote(targetNote, title, content, cat)
                    } else {
                        viewModel.addQuickNote(title, content, cat)
                    }
                },
                initialTitle = targetNote?.title.orEmpty(),
                initialContent = targetNote?.content.orEmpty(),
                initialCategory = targetNote?.category ?: "ایده",
                isEditing = targetNote != null
            )
        }
    }

    // ForegroundReminderAlarmDialog is now rendered globally before subscreen early returns above.

    ClayAmbientBackground {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp
            val isDark = isClayDarkTheme()
            val showFab = currentTab == AppTab.TODAY || currentTab == AppTab.LISTS || currentTab == AppTab.NOTES

            Scaffold(
                contentWindowInsets = if (useRail) {
                    WindowInsets.safeDrawing
                } else {
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                },
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onBackground,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        ClayBottomDock(
                            items = AppTab.entries.map { tab ->
                                val selected = currentTab == tab
                                ClayDockItem(
                                    label = tab.labelFa,
                                    icon = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    selected = selected,
                                    testTag = "nav_tab_${tab.route}",
                                    onClick = {
                                        if (tab == AppTab.LISTS) {
                                            openListsRemindersTab = listsShowingReminders
                                        }
                                        currentTab = tab
                                    }
                                )
                            },
                            showFab = showFab,
                            onFabClick = {
                                when {
                                    currentTab == AppTab.NOTES -> showQuickAddNote = true
                                    currentTab == AppTab.LISTS && listsShowingReminders -> showReminderEditor = true
                                    else -> taskEditorListKey = TaskListType.PRIMARY_FOCUS.name
                                }
                            },
                            fabContentDescription = when {
                                currentTab == AppTab.NOTES -> "ثبت سریع یادداشت"
                                currentTab == AppTab.LISTS && listsShowingReminders -> "ثبت سریع یادآور"
                                else -> "ثبت سریع کار"
                            },
                            fabTestTag = "main_fab_quick_add"
                        )
                    }
                },
                floatingActionButton = {
                    if (useRail && showFab) {
                        FloatingActionButton(
                            onClick = {
                                when {
                                    currentTab == AppTab.NOTES -> showQuickAddNote = true
                                    currentTab == AppTab.LISTS && listsShowingReminders -> showReminderEditor = true
                                    else -> taskEditorListKey = TaskListType.PRIMARY_FOCUS.name
                                }
                            },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            containerColor = if (isDark) ClayVioletDarkHero else ClayViolet,
                            contentColor = Color.White,
                            modifier = Modifier
                                .size(58.dp)
                                .clayElevation(
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    elevation = 12.dp,
                                    lightShadowColor = if (isDark) ClayVioletDarkHero else ClayViolet,
                                    spotAlpha = 0.50f,
                                    ambientAlpha = 0.34f
                                )
                                .border(clayBorder(width = 1.2.dp, isHero = true), androidx.compose.foundation.shape.CircleShape)
                                .testTag("main_fab_quick_add")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = when {
                                    currentTab == AppTab.NOTES -> "ثبت سریع یادداشت"
                                    currentTab == AppTab.LISTS && listsShowingReminders -> "ثبت سریع یادآور"
                                    else -> "ثبت سریع کار"
                                }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        val railShape = RoundedCornerShape(28.dp)
                        val railBg = if (isDark) Color(0xFF26223A) else Color(0xFFFAF8FF)
                        NavigationRail(
                            containerColor = railBg,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                                .clayElevation(
                                    shape = railShape,
                                    elevation = 14.dp,
                                    spotAlpha = if (isDark) 0.60f else 0.44f,
                                    ambientAlpha = if (isDark) 0.45f else 0.30f
                                )
                                .clip(railShape)
                                .border(clayBorder(width = 1.dp), railShape)
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        openListsRemindersTab = false
                                        listsShowingReminders = false
                                        currentTab = tab
                                    },
                                    colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                        selectedIconColor = Color.White,
                                        selectedTextColor = if (isDark) MaterialTheme.colorScheme.primary else ClayViolet,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        indicatorColor = activeViolet
                                    ),
                                    icon = {
                                        Icon(
                                            if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.labelFa
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.labelFa,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag("rail_tab_${tab.route}")
                                )
                            }
                        }
                    }

                    val isRtlLayout = uiState.prefs.language == "fa"
                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = {
                            val forward = targetState.ordinal >= initialState.ordinal
                            val sign = if (isRtlLayout) -1 else 1
                            val dir = if (forward) sign else -sign
                            (fadeIn(animationSpec = tween(210)) +
                                slideInHorizontally(animationSpec = tween(220)) { w -> (w / 14) * dir }) togetherWith
                                (fadeOut(animationSpec = tween(150)) +
                                    slideOutHorizontally(animationSpec = tween(180)) { w -> -(w / 18) * dir })
                        },
                        label = "main_tab_transition",
                        modifier = Modifier.weight(1f)
                    ) { tab ->
                        when (tab) {
                            AppTab.TODAY -> TodayScreen(
                                uiState = uiState,
                                isSignedIn = isSignedIn,
                                onOpenAssistant = { currentTab = AppTab.ASSISTANT },
                                onStartVoiceQuickCapture = {
                                    currentTab = AppTab.ASSISTANT
                                    voiceAutoStartRequestId += 1
                                },
                                onOpenNotes = { currentTab = AppTab.NOTES },
                                onOpenLists = {
                                    openListsRemindersTab = false
                                    listsShowingReminders = false
                                    currentTab = AppTab.LISTS
                                },
                                onOpenReminders = {
                                    openListsRemindersTab = true
                                    listsShowingReminders = true
                                    currentTab = AppTab.LISTS
                                },
                                onOpenQuickAddNote = { showQuickAddNote = true },
                                onOpenInsights = { activeSubScreen = SubScreen.INSIGHTS },
                                onOpenSettings = { activeSubScreen = SubScreen.SETTINGS },
                                onOpenQuickAddTask = { taskEditorListKey = TaskListType.PRIMARY_FOCUS.name },
                                onEditTask = { editingTask = it },
                                onEditReminder = { editingReminder = it },
                                onSelectEnergy = { viewModel.updateEnergyAndRefreshPlan(it) },
                                onRegeneratePlan = { viewModel.regenerateDailyPlan() },
                                onTogglePlanSlot = { viewModel.togglePlanSlot(it) },
                                onShiftPlanSlot = { slot, delta -> viewModel.shiftPlanSlotMinutes(slot, delta) },
                                onMoveSlotToTomorrow = { slot -> viewModel.moveSlotTaskToTomorrow(slot) },
                                onToggleTaskDone = { viewModel.toggleTaskDone(it) },
                                onPostponeOverdue = { viewModel.postponeAllOverdueToTomorrow() },
                                onLogFocusMinutes = { title, mins -> viewModel.logQuickFocusSession(title, mins) },
                                onRequestNotificationPermission = { ensureNotificationPermissionIfNeeded() },
                                onOpenExactAlarmSettings = { viewModel.openExactAlarmSettings() },
                                onOpenBatteryOptimizationSettings = { viewModel.openBatteryOptimizationSettings() },
                                onOpenFullScreenIntentSettings = { viewModel.openFullScreenIntentSettings() }
                            )

                            AppTab.ASSISTANT -> AssistantScreen(
                                uiState = uiState,
                                onSendMessage = {
                                    ensureNotificationPermissionIfNeeded()
                                    viewModel.sendUserMessage(it)
                                },
                                onSendVoiceAudio = { bytes, mime ->
                                    ensureNotificationPermissionIfNeeded()
                                    viewModel.sendVoiceAudio(bytes, mime)
                                },
                                onSetOfflineDictation = { viewModel.setPreferOfflineDictation(it) },
                                onDownloadOfflineModel = { viewModel.voiceManager.downloadOfflinePersianModel() },
                                onDeleteOfflineModel = { viewModel.voiceManager.deleteOfflinePersianModel() },
                                onStartVoice = { offline -> viewModel.voiceManager.startVoiceInput(offline) },
                                onStopVoice = { viewModel.voiceManager.stopVoiceInput() },
                                onCancelVoice = { viewModel.voiceManager.cancelVoiceInput() },
                                onConsumeVoiceResult = { viewModel.voiceManager.consumeResult() },
                                onSpeakText = { text, msgId -> viewModel.voiceManager.speakPersian(text, msgId) },
                                onDismissTtsError = { viewModel.voiceManager.dismissTtsError() },
                                onDismissAiError = { viewModel.clearAiError() },
                                onConfirmPending = { viewModel.confirmPendingAction() },
                                onCancelPending = { viewModel.cancelPendingAction() },
                                onConfirmProposedPlan = { viewModel.confirmProposedPlan() },
                                onRejectProposedPlan = { viewModel.rejectProposedPlan() },
                                onClearChat = { viewModel.clearChatHistory() },
                                onOpenSettings = { activeSubScreen = SubScreen.SETTINGS },
                                onSendVoiceAudioWithSession = { bytes, mime, sessionId ->
                                    ensureNotificationPermissionIfNeeded()
                                    viewModel.sendVoiceAudio(bytes, mime, sessionId)
                                },
                                onRetryPendingVoiceText = { edited ->
                                    ensureNotificationPermissionIfNeeded()
                                    viewModel.retryPendingVoiceAsText(edited)
                                },
                                onRetryPendingVoiceAudio = {
                                    ensureNotificationPermissionIfNeeded()
                                    viewModel.retryPendingVoiceAudio()
                                },
                                onDismissPendingVoiceRecovery = { viewModel.dismissPendingVoiceRecovery() },
                                onStopTts = { viewModel.voiceManager.stopSpeaking() },
                                autoStartVoiceRequestId = voiceAutoStartRequestId,
                                onAutoStartVoiceConsumed = { voiceAutoStartRequestId = 0 }
                            )

                            AppTab.LISTS -> DualListsScreen(
                                uiState = uiState,
                                initialShowReminders = openListsRemindersTab,
                                onToggleTaskDone = { viewModel.toggleTaskDone(it) },
                                onEditTask = { editingTask = it },
                                onMoveToList = { t, key -> viewModel.moveTaskToList(t, key) },
                                onMoveToCategory = { t, cat -> viewModel.moveTaskToCategory(t, cat) },
                                onPostponeTask = { viewModel.postponeTaskToTomorrow(it) },
                                onDeleteTask = { viewModel.deleteTask(it) },
                                onAddSubStep = { id, step -> viewModel.addSubStep(id, step) },
                                onToggleSubStep = { viewModel.toggleSubStep(it) },
                                onBreakDownWithAi = { viewModel.breakDownTaskWithAi(it) },
                                onOpenListsManager = { showListsManager = true },
                                onOpenAddTask = { listKey -> taskEditorListKey = listKey },
                                onOpenAddReminder = { showReminderEditor = true },
                                onEditReminder = { editingReminder = it },
                                onToggleReminderActive = { viewModel.toggleReminderActive(it) },
                                onSnoozeReminder = { viewModel.snoozeReminder15m(it) },
                                onDeleteReminder = { viewModel.deleteReminder(it) },
                                onActiveTabChanged = { listsShowingReminders = it }
                            )

                            AppTab.NOTES -> NotesScreen(
                                uiState = uiState,
                                onOpenAddNote = { showQuickAddNote = true },
                                onEditNote = { editingNote = it },
                                onConvertToTask = { viewModel.convertNoteToTask(it) },
                                onSummarizeWithAi = { viewModel.summarizeNoteWithAi(it) },
                                onDeleteNote = { viewModel.deleteNote(it) },
                                onDismissAiError = { viewModel.clearAiError() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ForegroundReminderAlarmDialog(
    reminder: ReminderEntity,
    timeZoneId: String,
    usePersianDigits: Boolean,
    onMarkDone: () -> Unit,
    onSnooze: (Int) -> Unit,
    onDismiss: () -> Unit,
    onOpenDetails: () -> Unit
) {
    val prio = runCatching { TaskPriority.valueOf(reminder.priority) }.getOrDefault(TaskPriority.HIGH)
    val accent = when (prio) {
        TaskPriority.URGENT -> MaterialTheme.colorScheme.error
        TaskPriority.HIGH -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    val timeLabel = JalaliCalendar.formatDateTimeFa(
        reminder.triggerAtUtc,
        reminder.scheduledTimeZoneId.ifBlank { timeZoneId },
        usePersianDigits
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ClayCard(
            accentColor = accent,
            elevated = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 24.dp)
                .testTag("foreground_alarm_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                ClayDotBadge(
                    color = accent,
                    size = 64.dp,
                    icon = Icons.Rounded.Alarm,
                    contentDescription = "آلارم"
                )
                ClayPill(color = accent, selected = true) {
                    Text(
                        text = "یادآور ${prio.labelFa} • $timeLabel",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Text(
                    text = reminder.title.removePrefix("یادآوری: ").trim(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                if (reminder.message.isNotBlank()) {
                    Text(
                        text = reminder.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                ClayPrimaryButton(
                    onClick = onMarkDone,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fg_alarm_complete_button")
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("انجام شد")
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(5 to "۵ دقیقه دیگر", 10 to "۱۰ دقیقه دیگر", 30 to "۳۰ دقیقه دیگر").forEach { (mins, label) ->
                        ClayTonalButton(
                            onClick = { onSnooze(mins) },
                            modifier = Modifier.testTag("fg_alarm_snooze_${mins}_button")
                        ) {
                            Icon(Icons.Rounded.Snooze, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(label)
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ClayTonalButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("fg_alarm_dismiss_button")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("بستن")
                    }
                    ClayTonalButton(
                        onClick = onOpenDetails,
                        modifier = Modifier.testTag("fg_alarm_open_button")
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("جزئیات یادآور")
                    }
                }
            }
        }
    }
}

