package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.ai.configureAppCheck
import com.example.core.data.db.TaskListType
import com.example.ui.MainViewModel
import com.example.ui.components.QuickAddNoteSheet
import com.example.ui.components.QuickAddReminderSheet
import com.example.ui.components.QuickAddTaskSheet
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.DualListsScreen
import com.example.ui.screens.NotesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.screens.TrackingScreen
import com.example.ui.theme.ZehnYarTheme

enum class AppTab(
    val route: String,
    val labelFa: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    TODAY("today", "امروز", Icons.Rounded.Today, Icons.Outlined.Today),
    ASSISTANT("assistant", "دستیار", Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome),
    LISTS("lists", "فهرست‌ها", Icons.Rounded.Checklist, Icons.Outlined.Checklist),
    NOTES("notes", "یادداشت‌ها", Icons.Rounded.EditNote, Icons.Outlined.EditNote),
    TRACKING("tracking", "روند", Icons.Rounded.Insights, Icons.Outlined.Insights)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check before any UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            ZehnYarTheme(isRtl = uiState.prefs.language == "fa") {
                ZehnYarAppShell(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun ZehnYarAppShell(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by remember { mutableStateOf(AppTab.TODAY) }
    var showSettings by remember { mutableStateOf(false) }
    var quickAddTaskDefaultList by remember { mutableStateOf<TaskListType?>(null) }
    var showQuickAddNote by remember { mutableStateOf(false) }
    var showQuickAddReminder by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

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

    LaunchedEffect(uiState.statusBannerFa) {
        val msg = uiState.statusBannerFa ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissBanner()
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(
            prefs = uiState.prefs,
            onBack = { showSettings = false },
            onSaveAiSettings = { active, failover, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM ->
                viewModel.updateAiProviderSettings(
                    active, failover, fbEn, fbM, orEn, orK, orM, nvEn, nvK, nvM, olEn, olU, olM
                )
            },
            onSaveScheduleSettings = { tz, ws, we, maxF, brk, pd, tts ->
                viewModel.updateSchedulePreferences(tz, ws, we, maxF, brk, pd, tts)
            },
            onClearAllLogs = {
                viewModel.clearChatHistory()
            }
        )
        return
    }

    if (currentTab != AppTab.TODAY) {
        BackHandler { currentTab = AppTab.TODAY }
    }

    quickAddTaskDefaultList?.let { defaultList ->
        QuickAddTaskSheet(
            prefs = uiState.prefs,
            defaultListType = defaultList,
            onDismiss = { quickAddTaskDefaultList = null },
            onSave = { title, list, prio, est, dayOff, h, m, fixed, cat, rec ->
                if (dayOff != null || h != null) ensureNotificationPermissionIfNeeded()
                viewModel.addQuickTask(title, list, prio, est, dayOff, h, m, fixed, cat, rec)
            }
        )
    }

    if (showQuickAddNote) {
        QuickAddNoteSheet(
            onDismiss = { showQuickAddNote = false },
            onSave = { title, content, cat -> viewModel.addQuickNote(title, content, cat) }
        )
    }

    if (showQuickAddReminder) {
        QuickAddReminderSheet(
            onDismiss = { showQuickAddReminder = false },
            onSave = { title, mins ->
                ensureNotificationPermissionIfNeeded()
                viewModel.addManualReminder(title, mins)
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.labelFa
                                    )
                                },
                                label = { Text(tab.labelFa) },
                                modifier = Modifier.testTag("nav_tab_${tab.route}")
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentTab == AppTab.TODAY || currentTab == AppTab.LISTS) {
                    FloatingActionButton(
                        onClick = { quickAddTaskDefaultList = TaskListType.PRIMARY_FOCUS },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("main_fab_quick_add")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "ثبت سریع کار")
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
                    NavigationRail {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.labelFa
                                    )
                                },
                                label = { Text(tab.labelFa) },
                                modifier = Modifier.testTag("rail_tab_${tab.route}")
                            )
                        }
                    }
                }

                when (currentTab) {
                    AppTab.TODAY -> TodayScreen(
                        uiState = uiState,
                        onOpenAssistant = { currentTab = AppTab.ASSISTANT },
                        onOpenSettings = { showSettings = true },
                        onOpenQuickAddTask = { quickAddTaskDefaultList = TaskListType.PRIMARY_FOCUS },
                        onSelectEnergy = { viewModel.updateEnergyAndRefreshPlan(it) },
                        onRegeneratePlan = { viewModel.regenerateDailyPlan() },
                        onTogglePlanSlot = { viewModel.togglePlanSlot(it) },
                        onToggleTaskDone = { viewModel.toggleTaskDone(it) },
                        onPostponeOverdue = { viewModel.postponeAllOverdueToTomorrow() },
                        onLogFocusMinutes = { title, mins -> viewModel.logQuickFocusSession(title, mins) }
                    )

                    AppTab.ASSISTANT -> AssistantScreen(
                        uiState = uiState,
                        onSendMessage = {
                            ensureNotificationPermissionIfNeeded()
                            viewModel.sendUserMessage(it)
                        },
                        onStartVoice = { viewModel.voiceManager.startListening() },
                        onStopVoice = { viewModel.voiceManager.stopListening() },
                        onConsumeVoiceResult = { viewModel.voiceManager.consumeResult() },
                        onSpeakText = { viewModel.voiceManager.speakPersian(it) },
                        onConfirmPending = { viewModel.confirmPendingAction() },
                        onCancelPending = { viewModel.cancelPendingAction() },
                        onClearChat = { viewModel.clearChatHistory() },
                        onOpenSettings = { showSettings = true }
                    )

                    AppTab.LISTS -> DualListsScreen(
                        uiState = uiState,
                        onToggleTaskDone = { viewModel.toggleTaskDone(it) },
                        onMoveBetweenLists = { viewModel.moveTaskBetweenLists(it) },
                        onPostponeTask = { viewModel.postponeTaskToTomorrow(it) },
                        onDeleteTask = { viewModel.deleteTask(it) },
                        onAddSubStep = { id, step -> viewModel.addSubStep(id, step) },
                        onToggleSubStep = { viewModel.toggleSubStep(it) },
                        onBreakDownWithAi = { viewModel.breakDownTaskWithAi(it) },
                        onRenameLists = { t1, s1, t2, s2 -> viewModel.updateDualListNames(t1, s1, t2, s2) },
                        onOpenQuickAddTask = { quickAddTaskDefaultList = it },
                        onOpenQuickAddReminder = { showQuickAddReminder = true },
                        onSnoozeReminder = { viewModel.snoozeReminder15m(it) },
                        onDeleteReminder = { viewModel.deleteReminder(it) }
                    )

                    AppTab.NOTES -> NotesScreen(
                        uiState = uiState,
                        onOpenAddNote = { showQuickAddNote = true },
                        onConvertToTask = { viewModel.convertNoteToTask(it) },
                        onSummarizeWithAi = { viewModel.summarizeNoteWithAi(it) },
                        onDeleteNote = { viewModel.deleteNote(it) }
                    )

                    AppTab.TRACKING -> TrackingScreen(
                        uiState = uiState,
                        onDeleteMemoryFact = { viewModel.deleteMemoryFact(it) }
                    )
                }
            }
        }
    }
}
