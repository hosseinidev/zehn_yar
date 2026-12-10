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
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.ai.configureAppCheck
import com.example.core.data.db.NoteEntity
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
import com.example.ui.screens.signOutUser
import com.example.ui.theme.ZehnYarTheme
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
    NOTES("notes", "یادداشت‌ها", Icons.Rounded.EditNote, Icons.Outlined.EditNote)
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check before any UI or ViewModels
        configureAppCheck(this, intent)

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
                        onSignOut = {
                            scope.launch {
                                signOutUser(context)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ZehnYarAppShell(
    viewModel: MainViewModel,
    isSignedIn: Boolean = false,
    userEmail: String? = null,
    onSignOut: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var currentTab by remember { mutableStateOf(AppTab.TODAY) }
    var activeSubScreen by remember { mutableStateOf(SubScreen.NONE) }
    var quickAddTaskDefaultList by remember { mutableStateOf<TaskListType?>(null) }
    var showQuickAddNote by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<NoteEntity?>(null) }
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

    LaunchedEffect(uiState.statusBannerFa, uiState.cloudSyncError) {
        val msg = uiState.statusBannerFa ?: uiState.cloudSyncError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.dismissBanner()
    }

    when (activeSubScreen) {
        SubScreen.SETTINGS -> {
            BackHandler { activeSubScreen = SubScreen.NONE }
            SettingsScreen(
                prefs = uiState.prefs,
                isSignedIn = isSignedIn,
                userEmail = userEmail,
                offlineModelState = uiState.offlineVoiceModelState,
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
                onSaveScheduleSettings = { tz, ws, we, maxF, brk, pd, tts ->
                    viewModel.updateSchedulePreferences(tz, ws, we, maxF, brk, pd, tts)
                },
                onClearAllLogs = {
                    viewModel.clearChatHistory()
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

    if (showQuickAddNote || editingNote != null) {
        val targetNote = editingNote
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
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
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
                                modifier = Modifier.testTag("nav_tab_${tab.route}")
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentTab == AppTab.TODAY || currentTab == AppTab.LISTS || currentTab == AppTab.NOTES) {
                    FloatingActionButton(
                        onClick = {
                            if (currentTab == AppTab.NOTES) {
                                showQuickAddNote = true
                            } else {
                                quickAddTaskDefaultList = TaskListType.PRIMARY_FOCUS
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("main_fab_quick_add")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = if (currentTab == AppTab.NOTES) "ثبت سریع یادداشت" else "ثبت سریع کار"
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
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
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

                when (currentTab) {
                    AppTab.TODAY -> TodayScreen(
                        uiState = uiState,
                        isSignedIn = isSignedIn,
                        onOpenAssistant = { currentTab = AppTab.ASSISTANT },
                        onOpenNotes = { currentTab = AppTab.NOTES },
                        onOpenLists = { currentTab = AppTab.LISTS },
                        onOpenQuickAddNote = { showQuickAddNote = true },
                        onOpenInsights = { activeSubScreen = SubScreen.INSIGHTS },
                        onOpenSettings = { activeSubScreen = SubScreen.SETTINGS },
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
                        onConfirmPending = { viewModel.confirmPendingAction() },
                        onCancelPending = { viewModel.cancelPendingAction() },
                        onClearChat = { viewModel.clearChatHistory() },
                        onOpenSettings = { activeSubScreen = SubScreen.SETTINGS }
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
                        onEditNote = { editingNote = it },
                        onConvertToTask = { viewModel.convertNoteToTask(it) },
                        onSummarizeWithAi = { viewModel.summarizeNoteWithAi(it) },
                        onDeleteNote = { viewModel.deleteNote(it) }
                    )
                }
            }
        }
    }
}
