package com.example.ui

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.ai.AiModelFetcher
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.agent.AgentCoordinator
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.ai.agent.AgentTurnOutcome
import com.example.core.ai.agent.ClarifyingPromptState
import com.example.core.ai.agent.ProposedTaskPlan
import com.example.core.ai.toFriendlyAiErrorFa
import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.CustomTaskListEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskCategoryEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.db.ReminderLinkType
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.toFriendlyFirestoreMessageFa
import com.example.core.data.repo.ReminderDraftSpec
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderAlarmActivity
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderCapabilities
import com.example.reminders.ReminderConstants
import com.example.reminders.ReminderLockRegistry
import com.example.reminders.ReminderNotificationPresenter
import com.example.reminders.ReminderReceiver
import com.example.reminders.ReminderReconciler
import com.example.reminders.ReminderScheduler
import com.example.ui.components.ReminderDraft
import com.example.voice.OfflineModelDownloadState
import com.example.voice.PersianVoiceManager
import com.example.voice.TtsPlaybackState
import com.example.voice.VoiceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class MainUiState(
    val userId: String = "",
    val prefs: UserPreferences = UserPreferences(),
    val customLists: List<CustomTaskListEntity> = emptyList(),
    val categories: List<TaskCategoryEntity> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val subStepsByTask: Map<Long, List<SubStepEntity>> = emptyMap(),
    val notes: List<NoteEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
    val remindersByTaskId: Map<Long, List<ReminderEntity>> = emptyMap(),
    val todayPlanSlots: List<DailyPlanSlotEntity> = emptyList(),
    val chatMessages: List<ChatMessageEntity> = emptyList(),
    val memoryFacts: List<MemoryFactEntity> = emptyList(),
    val activityLogs: List<ActivityLogEntity> = emptyList(),
    val aiUsageLogs: List<AiUsageLogEntity> = emptyList(),
    val isAiThinking: Boolean = false,
    val aiErrorMessage: String? = null,
    val cloudSyncError: String? = null,
    val pendingConfirmation: PendingConfirmationAction? = null,
    val voiceState: VoiceUiState = VoiceUiState.Idle,
    val ttsState: TtsPlaybackState = TtsPlaybackState.Idle,
    val offlineVoiceModelState: OfflineModelDownloadState = OfflineModelDownloadState.NotDownloaded,
    val statusBannerFa: String? = null,
    val reminderCapabilities: ReminderCapabilities = ReminderCapabilities(
        postNotificationsGranted = true,
        exactAlarmsAllowed = true,
        batteryOptimizationIgnored = true
    ),
    val agentExecutionState: AgentExecutionState = AgentExecutionState.RECEIVED,
    val activeProposedPlan: ProposedTaskPlan? = null,
    val activeClarification: ClarifyingPromptState? = null,
    val hasGuestDataToImport: Boolean = false,
    val currentTimeUtc: Long = System.currentTimeMillis(),
    val totalFocusMinutes: Int = 0
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MainViewModel(
    appContext: Context,
    private val userId: String,
    enableCloudSync: Boolean = true
) : ViewModel() {

    private val context = appContext.applicationContext
    private val db = AppDatabase.getInstance(context)
    val prefsRepo = UserPreferencesRepository(context, userId)
    private val firestoreSync: FirestoreSyncRepository? =
        if (enableCloudSync && userId.isNotBlank()) FirestoreSyncRepository.createIfAvailable(context) else null
    val repo = ZehnYarRepository(
        db = db,
        prefsRepo = prefsRepo,
        firestoreSync = firestoreSync,
        ownerId = userId,
        appContext = context
    )
    private val reminderScheduler = ReminderScheduler(context)
    private val plannerEngine = AdaptivePlannerEngine()
    private val toolExecutor = AssistantToolExecutor(repo, reminderScheduler, plannerEngine)
    private val aiRouter = AiProviderRouter(context, repo)
    private val agentCoordinator = AgentCoordinator(
        repo = repo,
        aiRouter = aiRouter,
        toolExecutor = toolExecutor,
        reminderScheduler = reminderScheduler,
        plannerEngine = plannerEngine
    )
    val voiceManager = PersianVoiceManager(context, aiRouter)

    private val isAiThinking = MutableStateFlow(false)
    private val aiError = MutableStateFlow<String?>(null)
    private val cloudSyncError = MutableStateFlow<String?>(null)
    private val pendingConfirm = MutableStateFlow<PendingConfirmationAction?>(null)
    private val statusBanner = MutableStateFlow<String?>(null)
    private val optimisticOfflineDictation = MutableStateFlow<Boolean?>(null)
    private val optimisticActiveProvider = MutableStateFlow<AiProviderId?>(null)
    private val reminderCapabilitiesFlow = MutableStateFlow(reminderScheduler.checkCapabilities())
    private val agentStateFlow = MutableStateFlow(AgentExecutionState.RECEIVED)
    private val proposedPlanFlow = MutableStateFlow<ProposedTaskPlan?>(null)
    private val clarificationFlow = MutableStateFlow<ClarifyingPromptState?>(null)
    private val hasGuestDataFlow = MutableStateFlow(false)
    private val clockTickFlow = MutableStateFlow(System.currentTimeMillis())
    private var lastSyncedZoneId: String? = null
    private var activeAiJob: Job? = null
    private val aiTurnEpoch = AtomicLong(0L)

    init {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            repo.ensureDefaultListsAndCategoriesSeeded(prefs)
            if (userId.isNotBlank()) {
                hasGuestDataFlow.value = repo.hasGuestDataToImport()
            }
            refreshDeviceTimeZoneIfNeeded()
            refreshReminderCapabilities()
            reminderScheduler.schedulePeriodicReconciliation()
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                targetOwnerId = userId,
                enableCloudSync = firestoreSync != null
            )
            if (firestoreSync != null && userId.isNotBlank()) {
                repo.flushPendingCloudSync()
            }
        }

        // Minute ticker so live relative timestamps, midnight rollovers, and "هم‌اکنون" badges stay current
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            while (true) {
                kotlinx.coroutines.delay(60_000L)
                clockTickFlow.value = System.currentTimeMillis()
            }
        }

        // Keep today's daily plan dynamically synchronized when tasks, energy preferences, or current date change
        viewModelScope.launch {
            val todayKeyFlow = combine(
                prefsRepo.preferencesFlow.map { it.timeZoneId },
                clockTickFlow
            ) { tzId, now ->
                JalaliCalendar.fromUtcMillis(now, tzId).toKey()
            }.distinctUntilChanged()

            combine(
                repo.allTasks.map { tasks ->
                    tasks.map {
                        listOf(
                            it.id,
                            it.status,
                            it.scheduledAtUtc,
                            it.estimatedMinutes,
                            it.isFixedEvent,
                            it.priority,
                            it.title,
                            it.completedAtUtc
                        )
                    }
                }.distinctUntilChanged(),
                prefsRepo.preferencesFlow.map {
                    listOf(it.currentEnergyLevel, it.workStartHour, it.workEndHour, it.maxDailyFocusMinutes, it.timeZoneId)
                }.distinctUntilChanged(),
                todayKeyFlow
            ) { _, _, _ -> Unit }
                .debounce(350L)
                .collect {
                    recalculateTodayPlanQuietly()
                }
        }

        if (firestoreSync != null && userId.isNotBlank()) {
            viewModelScope.launch {
                firestoreSync.observeUserTasksWithMetadata(userId)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        cloudSyncError.value = toFriendlyFirestoreMessageFa(e)
                    }
                    .collect { snapshot ->
                        cloudSyncError.value = null
                        val canceledReminderIds = repo.applyCloudTasksSnapshot(
                            records = snapshot.records,
                            isFromCache = snapshot.isFromCache,
                            hasPendingWrites = snapshot.hasPendingWrites
                        )
                        canceledReminderIds.forEach { reminderScheduler.cancelReminder(it) }
                    }
            }
            viewModelScope.launch {
                firestoreSync.observeUserNotesWithMetadata(userId)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        cloudSyncError.value = toFriendlyFirestoreMessageFa(e)
                    }
                    .collect { snapshot ->
                        cloudSyncError.value = null
                        repo.applyCloudNotesSnapshot(
                            records = snapshot.records,
                            isFromCache = snapshot.isFromCache,
                            hasPendingWrites = snapshot.hasPendingWrites
                        )
                    }
            }
        }
    }

    fun refreshClockTick() {
        clockTickFlow.value = System.currentTimeMillis()
    }

    fun importGuestDataIntoAccount() {
        if (userId.isBlank()) return
        viewModelScope.launch {
            val count = repo.importGuestDataToCurrentUser()
            hasGuestDataFlow.value = repo.hasGuestDataToImport()
            if (count > 0) {
                ReminderReconciler.reconcileAll(
                    context = context,
                    deliverMissedNotifications = false,
                    targetOwnerId = userId,
                    enableCloudSync = firestoreSync != null
                )
                statusBanner.value = "${JalaliCalendar.toPersianDigits(count.toString())} مورد از داده‌های محلی به حساب شما منتقل شد."
            } else {
                statusBanner.value = "داده محلی قبلی برای انتقال وجود نداشت."
            }
        }
    }

    fun refreshReminderCapabilities(): ReminderCapabilities {
        val caps = reminderScheduler.checkCapabilities()
        reminderCapabilitiesFlow.value = caps
        return caps
    }

    fun reconcileMissedRemindersCatchUp() {
        viewModelScope.launch {
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                targetOwnerId = userId,
                enableCloudSync = firestoreSync != null
            )
        }
    }

    fun openExactAlarmSettings() = reminderScheduler.openExactAlarmSettings()
    fun openBatteryOptimizationSettings() = reminderScheduler.openBatteryOptimizationSettings()
    fun openNotificationSettings() = reminderScheduler.openNotificationSettings()

    fun sendTestReminderNotification() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val sent = ReminderNotificationPresenter.showTestNotification(context, prefs)
            statusBanner.value = if (sent) {
                "اعلان آزمایشی با نمایش قفل‌صفحه و دکمه‌های تعاملی ارسال شد."
            } else {
                "برای نمایش اعلان، لطفاً مجوز ارسال اعلان را فعال کن."
            }
        }
    }

    fun launchPreviewAlarmScreen() {
        val intent = Intent(context, ReminderAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(ReminderConstants.EXTRA_IS_PREVIEW, true)
        }
        context.startActivity(intent)
    }

    fun refreshDeviceTimeZoneIfNeeded() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            if (!prefs.autoSyncDeviceTimeZone) return@launch
            val deviceTz = JalaliCalendar.deviceZoneId()
            val storedPrevTz = prefsRepo.getLastSyncedTimeZone()
            val effectivePrevTz = lastSyncedZoneId ?: storedPrevTz
            if (lastSyncedZoneId == deviceTz && storedPrevTz == deviceTz) return@launch
            lastSyncedZoneId = deviceTz
            prefsRepo.syncStoredTimeZoneIfAuto(deviceTz)
            val updated = repo.reanchorSchedulesForTimeZoneChange(deviceTz, effectivePrevTz)
            if (updated.isNotEmpty()) {
                reminderScheduler.rescheduleAllPending(updated, prefs.reminderAlertMode)
            }
        }
    }

    private val todayPlanFlow = combine(
        prefsRepo.preferencesFlow.map { it.timeZoneId }.distinctUntilChanged(),
        clockTickFlow
    ) { tzId, now ->
        JalaliCalendar.fromUtcMillis(now, tzId).toKey()
    }.distinctUntilChanged().flatMapLatest { dateKey ->
        repo.observePlanForDate(dateKey)
    }

    private data class CoreDataBundle(
        val prefs: UserPreferences,
        val customLists: List<CustomTaskListEntity>,
        val categories: List<TaskCategoryEntity>,
        val tasks: List<TaskEntity>,
        val subSteps: List<SubStepEntity>,
        val notes: List<NoteEntity>,
        val reminders: List<ReminderEntity>
    )

    private data class SecondaryDataBundle(
        val planSlots: List<DailyPlanSlotEntity>,
        val chat: List<ChatMessageEntity>,
        val memory: List<MemoryFactEntity>,
        val activity: List<ActivityLogEntity>,
        val aiUsage: List<AiUsageLogEntity>,
        val totalFocusMinutes: Int
    )

    private data class TransientUiBundle(
        val thinking: Boolean,
        val error: String?,
        val syncError: String?,
        val confirm: PendingConfirmationAction?,
        val voice: VoiceUiState,
        val tts: TtsPlaybackState,
        val offlineModel: OfflineModelDownloadState,
        val banner: String?
    )

    private val effectivePrefsFlow: Flow<UserPreferences> = combine(
        prefsRepo.preferencesFlow,
        optimisticOfflineDictation,
        optimisticActiveProvider
    ) { base, offlineOverride, providerOverride ->
        base.copy(
            preferOfflineDictation = offlineOverride ?: base.preferOfflineDictation,
            activeProvider = providerOverride ?: base.activeProvider
        )
    }

    private val listsAndCategoriesFlow = combine(
        repo.allCustomLists,
        repo.allCategories
    ) { lists, cats -> lists to cats }

    private val coreBundleFlow = combine(
        combine(effectivePrefsFlow, listsAndCategoriesFlow) { p, lc -> p to lc },
        combine(repo.allTasks, repo.allSubSteps) { t, s -> t to s },
        combine(repo.allNotes, repo.allReminders) { n, r -> n to r }
    ) { (prefs, lc), (tasks, steps), (notes, rems) ->
        CoreDataBundle(prefs, lc.first, lc.second, tasks, steps, notes, rems)
    }

    private val secondaryBundleFlow = combine(
        todayPlanFlow,
        repo.chatMessages,
        repo.recentMemoryFacts,
        combine(repo.recentActivityLogs, repo.totalFocusMinutes) { logs, focusMins -> logs to focusMins },
        repo.aiUsageLogs
    ) { plan, chat, memory, activityAndFocus, aiUsage ->
        SecondaryDataBundle(
            planSlots = plan,
            chat = chat,
            memory = memory,
            activity = activityAndFocus.first,
            aiUsage = aiUsage,
            totalFocusMinutes = activityAndFocus.second
        )
    }

    private val transientBundleFlow = combine(
        combine(isAiThinking, aiError, cloudSyncError) { t, e, s -> Triple(t, e, s) },
        combine(
            pendingConfirm,
            voiceManager.voiceState,
            voiceManager.ttsState,
            voiceManager.offlineModelState,
            statusBanner
        ) { c, v, tts, offlineModel, b ->
            listOf<Any?>(c, v, tts, offlineModel, b)
        }
    ) { (thinking, err, syncErr), rest ->
        TransientUiBundle(
            thinking = thinking,
            error = err,
            syncError = syncErr,
            confirm = rest[0] as PendingConfirmationAction?,
            voice = rest[1] as VoiceUiState,
            tts = rest[2] as TtsPlaybackState,
            offlineModel = rest[3] as OfflineModelDownloadState,
            banner = rest[4] as String?
        )
    }

    private val agentMetaFlow = combine(
        agentStateFlow,
        proposedPlanFlow,
        clarificationFlow,
        hasGuestDataFlow,
        clockTickFlow
    ) { state, plan, clarification, hasGuest, nowTick ->
        listOf<Any?>(state, plan, clarification, hasGuest, nowTick)
    }

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<MainUiState> = combine(
        coreBundleFlow,
        secondaryBundleFlow,
        transientBundleFlow,
        reminderCapabilitiesFlow,
        agentMetaFlow
    ) { core, secondary, transient, capabilities, agentMeta ->
        val subStepMap = core.subSteps.groupBy { it.taskId }
        val remByTask = core.reminders.filter { it.taskId != null }.groupBy { it.taskId!! }
        MainUiState(
            userId = userId,
            prefs = core.prefs,
            customLists = core.customLists,
            categories = core.categories,
            tasks = core.tasks,
            subStepsByTask = subStepMap,
            notes = core.notes,
            reminders = core.reminders,
            remindersByTaskId = remByTask,
            todayPlanSlots = secondary.planSlots,
            chatMessages = secondary.chat,
            memoryFacts = secondary.memory,
            activityLogs = secondary.activity,
            aiUsageLogs = secondary.aiUsage,
            isAiThinking = transient.thinking,
            aiErrorMessage = transient.error,
            cloudSyncError = transient.syncError,
            pendingConfirmation = transient.confirm,
            voiceState = transient.voice,
            ttsState = transient.tts,
            offlineVoiceModelState = transient.offlineModel,
            statusBannerFa = transient.banner,
            reminderCapabilities = capabilities,
            agentExecutionState = agentMeta[0] as AgentExecutionState,
            activeProposedPlan = agentMeta[1] as ProposedTaskPlan?,
            activeClarification = agentMeta[2] as ClarifyingPromptState?,
            hasGuestDataToImport = agentMeta[3] as Boolean,
            currentTimeUtc = agentMeta[4] as Long,
            totalFocusMinutes = secondary.totalFocusMinutes
        )
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = MainUiState(userId = userId)
        )

    fun dismissBanner() {
        statusBanner.value = null
        aiError.value = null
        cloudSyncError.value = null
        voiceManager.dismissTtsError()
    }

    private fun cancelActiveAiAndVoice(): Job? {
        aiTurnEpoch.incrementAndGet()
        val prev = activeAiJob
        prev?.cancel()
        activeAiJob = null
        agentCoordinator.memory.clearPlanningState()
        isAiThinking.value = false
        aiError.value = null
        proposedPlanFlow.value = null
        clarificationFlow.value = null
        pendingConfirm.value = null
        agentStateFlow.value = AgentExecutionState.RECEIVED
        voiceManager.cancelVoiceInput()
        voiceManager.stopSpeaking()
        return prev
    }

    fun sendUserMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isAiThinking.value) return

        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.ANALYZED
            try {
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = text))
                val prefs = prefsRepo.getSnapshot()
                val outcome = agentCoordinator.handleTextTurn(text, prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                applyAgentOutcome(outcome, prefs, turnEpoch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun sendVoiceAudio(audioBytes: ByteArray, mimeType: String = "audio/mp4") {
        if (audioBytes.isEmpty() || isAiThinking.value) return

        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.ANALYZED
            try {
                val prefs = prefsRepo.getSnapshot()
                val (transcript, outcome) = agentCoordinator.handleVoiceTurn(audioBytes, mimeType, prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = transcript))
                applyAgentOutcome(outcome, prefs, turnEpoch)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun confirmProposedPlan() {
        if (isAiThinking.value) return
        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.EXECUTING
            try {
                val prefs = prefsRepo.getSnapshot()
                val outcome = agentCoordinator.confirmCurrentProposedPlan(prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                applyAgentOutcome(outcome, prefs, turnEpoch)
                recalculateTodayPlanQuietly(prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun rejectProposedPlan() {
        val turnEpoch = aiTurnEpoch.get()
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val outcome = agentCoordinator.rejectCurrentProposedPlan()
            if (turnEpoch == aiTurnEpoch.get()) {
                applyAgentOutcome(outcome, prefs, turnEpoch)
            }
        }
    }

    private suspend fun applyAgentOutcome(
        outcome: AgentTurnOutcome,
        prefs: UserPreferences,
        expectedEpoch: Long = aiTurnEpoch.get()
    ) {
        if (expectedEpoch != aiTurnEpoch.get()) return
        agentStateFlow.value = outcome.state
        proposedPlanFlow.value = outcome.proposedPlan
        clarificationFlow.value = outcome.clarification
        pendingConfirm.value = outcome.pendingDeletion

        val msgId = repo.addChatMessage(
            ChatMessageEntity(
                role = "ASSISTANT",
                text = outcome.replyFa,
                actionSummary = outcome.actionSummary,
                providerName = outcome.providerName,
                isOfflineFallback = outcome.isOfflineFallback
            )
        )

        if (prefs.ttsEnabled && expectedEpoch == aiTurnEpoch.get()) {
            voiceManager.speakPersian(outcome.replyFa, msgId)
        }
    }

    fun confirmPendingAction() {
        val pending = pendingConfirm.value ?: return
        pendingConfirm.value = null
        viewModelScope.launch {
            val resultMsg = toolExecutor.confirmAndExecuteDeletion(pending)
            repo.addChatMessage(
                ChatMessageEntity(
                    role = "ASSISTANT",
                    text = resultMsg,
                    actionSummary = "تأیید کاربر اعمال شد"
                )
            )
        }
    }

    fun cancelPendingAction() {
        pendingConfirm.value = null
        viewModelScope.launch {
            repo.addChatMessage(
                ChatMessageEntity(
                    role = "ASSISTANT",
                    text = "باشه، عملیات حذف لغو شد و اطلاعاتت دست‌نخورده باقی ماند."
                )
            )
        }
    }

    fun updateEnergyAndRefreshPlan(level: EnergyLevel) {
        viewModelScope.launch {
            prefsRepo.updateEnergyLevel(level)
            regenerateDailyPlan()
        }
    }

    fun regenerateDailyPlan() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val result = recalculateTodayPlanQuietly(prefs)
            val msg = buildString {
                append("برنامه امروز متناسب با سطح انرژی «${prefs.currentEnergyLevel.labelFa}» به‌روزرسانی شد.")
                if (result.conflictWarningsFa.isNotEmpty()) {
                    append(" • ")
                    append(result.conflictWarningsFa.first())
                } else if (result.unscheduledOverflowCount > 0) {
                    append(" (${JalaliCalendar.toPersianDigits(result.unscheduledOverflowCount.toString())} کار برای جلوگیری از فشار زیاد به بعد موکول شد)")
                }
            }
            statusBanner.value = msg
        }
    }

    private suspend fun recalculateTodayPlanQuietly(
        overridePrefs: UserPreferences? = null
    ): com.example.planner.DailyPlanBuildResult =
        repo.rebuildTodayAdaptivePlan(
            plannerEngine = plannerEngine,
            nowUtc = System.currentTimeMillis(),
            overridePrefs = overridePrefs
        )

    fun togglePlanSlot(slot: DailyPlanSlotEntity) {
        viewModelScope.launch {
            val outcome = repo.togglePlanSlotCompleted(slot) ?: return@launch
            applyCompletionReminderChanges(outcome, prefsRepo.getSnapshot().reminderAlertMode)
        }
    }

    fun shiftPlanSlotMinutes(slot: DailyPlanSlotEntity, deltaMinutes: Int) {
        viewModelScope.launch {
            val newStart = (slot.startMinuteOfDay + deltaMinutes).coerceIn(0, 23 * 60 + 45)
            repo.updatePlanSlot(slot.copy(startMinuteOfDay = newStart, isAdaptiveRescheduled = true))
            val tId = slot.taskId
            if (tId != null) {
                val task = repo.getTaskById(tId)
                if (task != null) {
                    val prefs = prefsRepo.getSnapshot()
                    val hour = newStart / 60
                    val minute = newStart % 60
                    val newUtc = JalaliCalendar.combineDayOffsetAndTime(
                        baseUtcMillis = System.currentTimeMillis(),
                        dayOffset = 0,
                        hour24 = hour,
                        minute = minute,
                        timeZoneId = prefs.timeZoneId
                    )
                    repo.updateTask(
                        task.copy(
                            scheduledAtUtc = newUtc,
                            scheduledTimeZoneId = prefs.timeZoneId
                        )
                    )
                    rescheduleTaskRemindersForNewTime(tId, newUtc, prefs)
                }
            }
            val label = JalaliCalendar.toPersianDigits("%02d:%02d".format(newStart / 60, newStart % 60))
            statusBanner.value = "زمان «${slot.title}» به ساعت $label جابه‌جا شد."
        }
    }

    fun moveSlotTaskToTomorrow(slot: DailyPlanSlotEntity) {
        val taskId = slot.taskId ?: return
        viewModelScope.launch {
            val task = repo.getTaskById(taskId) ?: return@launch
            postponeTaskToTomorrow(task)
            recalculateTodayPlanQuietly()
        }
    }

    private fun applyCompletionReminderChanges(
        outcome: com.example.core.data.repo.TaskCompletionOutcome,
        defaultMode: ReminderAlertMode
    ) {
        outcome.canceledReminderIds.forEach { reminderScheduler.cancelReminder(it) }
        outcome.createdReminders.forEach { nextRem ->
            val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                .getOrDefault(defaultMode)
            reminderScheduler.scheduleReminder(nextRem, mode)
        }
    }

    /**
     * Unified create/edit task flow supporting Jalali date/time, custom duration, custom recurrence,
     * custom list & category assignment, and multiple independent or offset-based reminders.
     */
    fun saveTaskWithReminders(
        existingTask: TaskEntity? = null,
        title: String,
        description: String,
        listKey: String,
        category: String,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        scheduledAtUtc: Long?,
        isFixedEvent: Boolean,
        recurrenceRule: RecurrenceRule,
        recurrenceInterval: Int,
        nextStepHint: String,
        reminderDrafts: List<ReminderDraft>
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val cleanTitle = title.trim()
            val tz = prefs.timeZoneId
            val now = System.currentTimeMillis()

            val draftsToPersist = if (reminderDrafts.isNotEmpty()) {
                reminderDrafts
            } else if (existingTask == null && scheduledAtUtc != null && scheduledAtUtc > now + 30_000L) {
                val leadMin = prefs.reminderLeadMinutes.coerceIn(0, 120)
                val leadMs = leadMin * 60_000L
                val candidate = scheduledAtUtc - leadMs
                val (trigger, resolvedOffset) = if (candidate > now + 45_000L) {
                    candidate to leadMin
                } else {
                    scheduledAtUtc to 0
                }
                listOf(
                    ReminderDraft(
                        title = cleanTitle,
                        message = prefs.customReminderMessage,
                        triggerAtUtc = trigger,
                        priority = priority,
                        alertMode = prefs.reminderAlertMode,
                        repeatRule = recurrenceRule,
                        repeatInterval = recurrenceInterval.coerceAtLeast(1),
                        isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH,
                        offsetMinutesBeforeTask = resolvedOffset,
                        scheduleLinkType = ReminderLinkType.RELATIVE_TO_TASK.name
                    )
                )
            } else {
                emptyList()
            }

            val latestExisting = existingTask?.let { repo.getTaskById(it.id) ?: it }
            val taskDraft = if (latestExisting != null) {
                latestExisting.copy(
                    ownerId = userId,
                    title = cleanTitle,
                    description = description.trim(),
                    listType = listKey.ifBlank { latestExisting.listType },
                    priority = priority.name,
                    scheduledAtUtc = scheduledAtUtc,
                    estimatedMinutes = estimatedMinutes,
                    isFixedEvent = isFixedEvent && scheduledAtUtc != null,
                    category = category.ifBlank { latestExisting.category.ifBlank { "عمومی" } },
                    recurrenceRule = recurrenceRule.name,
                    recurrenceInterval = recurrenceInterval.coerceAtLeast(1),
                    scheduledTimeZoneId = if (scheduledAtUtc != null) tz else "",
                    nextStepHint = nextStepHint.trim()
                )
            } else {
                TaskEntity(
                    ownerId = userId,
                    title = cleanTitle,
                    description = description.trim(),
                    listType = listKey.ifBlank { TaskListType.PRIMARY_FOCUS.name },
                    priority = priority.name,
                    status = TaskStatus.TODO.name,
                    scheduledAtUtc = scheduledAtUtc,
                    estimatedMinutes = estimatedMinutes,
                    isFixedEvent = isFixedEvent && scheduledAtUtc != null,
                    category = category.ifBlank { "عمومی" },
                    recurrenceRule = recurrenceRule.name,
                    recurrenceInterval = recurrenceInterval.coerceAtLeast(1),
                    scheduledTimeZoneId = if (scheduledAtUtc != null) tz else "",
                    nextStepHint = nextStepHint.trim()
                )
            }

            val specs = draftsToPersist.map { d ->
                ReminderDraftSpec(
                    id = d.id,
                    title = d.title,
                    message = d.message,
                    triggerAtUtc = d.triggerAtUtc,
                    repeatRule = d.repeatRule,
                    repeatInterval = d.repeatInterval.coerceAtLeast(1),
                    priority = d.priority,
                    alertMode = d.alertMode,
                    isImportant = d.isImportant,
                    offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                    isActive = d.isActive,
                    isFired = d.isFired,
                    snoozeCount = d.snoozeCount,
                    baseTriggerAtUtc = d.baseTriggerAtUtc,
                    scheduleLinkType = d.scheduleLinkType,
                    isSnoozed = d.isSnoozed
                )
            }

            val outcome = repo.saveTaskAndRemindersInTransaction(
                existingTask = latestExisting,
                taskDraft = taskDraft,
                reminderDrafts = specs,
                prefs = prefs
            )
            outcome.canceledReminderIds.forEach { reminderScheduler.cancelReminder(it) }
            outcome.remindersToSchedule.forEach { savedRem ->
                val mode = runCatching { ReminderAlertMode.valueOf(savedRem.alertMode) }
                    .getOrDefault(prefs.reminderAlertMode)
                reminderScheduler.ensureNotificationChannel(mode)
                reminderScheduler.scheduleReminder(savedRem, mode)
            }

            statusBanner.value = if (outcome.isNewTask) {
                "کار «$cleanTitle» ثبت شد."
            } else {
                "تغییرات «$cleanTitle» ذخیره شد."
            }
        }
    }

    fun saveReminder(existing: ReminderEntity? = null, draft: ReminderDraft, linkedTaskId: Long?) {
        if (draft.title.isBlank()) return
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val tz = prefs.timeZoneId
            val now = System.currentTimeMillis()
            val cleanTitle = draft.title.trim()
            val formattedTitle = if (cleanTitle.startsWith("یادآوری:")) cleanTitle else "یادآوری: $cleanTitle"
            val resolvedLinkType = if (linkedTaskId != null && draft.offsetMinutesBeforeTask != null) {
                ReminderLinkType.RELATIVE_TO_TASK.name
            } else {
                ReminderLinkType.INDEPENDENT.name
            }

            val performSave: suspend () -> Unit = {
                val current = existing?.let { repo.getReminderById(it.id) ?: it }
                val newInterval = draft.repeatInterval.coerceAtLeast(1)
                val scheduleChanged = current == null ||
                    current.triggerAtUtc != draft.triggerAtUtc ||
                    current.repeatRule != draft.repeatRule.name ||
                    current.repeatInterval != newInterval ||
                    current.scheduledTimeZoneId != tz

                val expiredNonRecurring = draft.repeatRule == RecurrenceRule.NONE &&
                    draft.triggerAtUtc <= now - 30_000L
                val tryingToReEnableExpired = current != null && !current.isActive && draft.isActive && expiredNonRecurring
                val resolvedActive = if (tryingToReEnableExpired) false else draft.isActive
                val resolvedFired = if (scheduleChanged || (resolvedActive && current != null && !current.isActive)) {
                    false
                } else {
                    current?.isFired ?: draft.isFired
                }
                val resolvedBase = if (scheduleChanged || current == null) {
                    draft.triggerAtUtc
                } else {
                    current.effectiveBaseTriggerAtUtc()
                }
                val resolvedSnoozed = if (scheduleChanged) false else (current?.isSnoozed ?: draft.isSnoozed)
                val resolvedDisabledByDone = if (resolvedActive) {
                    false
                } else {
                    current?.disabledByTaskCompletion ?: false
                }

                val entity = if (current != null) {
                    current.copy(
                        taskId = linkedTaskId,
                        title = formattedTitle,
                        message = draft.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = draft.triggerAtUtc,
                        baseTriggerAtUtc = resolvedBase,
                        repeatRule = draft.repeatRule.name,
                        repeatInterval = newInterval,
                        priority = draft.priority.name,
                        alertMode = draft.alertMode.name,
                        offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = draft.isImportant,
                        isActive = resolvedActive,
                        isFired = resolvedFired,
                        isSnoozed = resolvedSnoozed,
                        disabledByTaskCompletion = resolvedDisabledByDone
                    )
                } else {
                    ReminderEntity(
                        taskId = linkedTaskId,
                        title = formattedTitle,
                        message = draft.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = draft.triggerAtUtc,
                        baseTriggerAtUtc = draft.triggerAtUtc,
                        repeatRule = draft.repeatRule.name,
                        repeatInterval = newInterval,
                        priority = draft.priority.name,
                        alertMode = draft.alertMode.name,
                        offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = draft.isImportant,
                        isActive = resolvedActive,
                        isFired = resolvedFired,
                        isSnoozed = false,
                        disabledByTaskCompletion = false
                    )
                }

                val savedId = if (current != null) {
                    reminderScheduler.cancelReminder(current.id)
                    repo.updateReminder(entity)
                    current.id
                } else {
                    repo.createReminder(entity)
                }
                reminderScheduler.ensureNotificationChannel(draft.alertMode)
                val savedEntity = repo.getReminderById(savedId)
                if (savedEntity != null && savedEntity.isActive && !savedEntity.isFired) {
                    reminderScheduler.scheduleReminder(savedEntity, draft.alertMode)
                }
                statusBanner.value = when {
                    tryingToReEnableExpired -> "زمان این یادآور گذشته است؛ برای فعال‌سازی تاریخ و ساعت جدید انتخاب کن."
                    current != null -> "یادآور ویرایش شد."
                    else -> "یادآور با موفقیت تنظیم شد."
                }
            }

            if (existing != null) {
                ReminderLockRegistry.mutexFor(existing.id).withLock { performSave() }
            } else {
                performSave()
            }
        }
    }

    fun toggleReminderActive(reminder: ReminderEntity) {
        viewModelScope.launch {
            ReminderLockRegistry.mutexFor(reminder.id).withLock {
                val current = repo.getReminderById(reminder.id) ?: return@withLock
                val nextActive = !current.isActive
                if (!nextActive) {
                    repo.updateReminder(
                        current.copy(
                            isActive = false,
                            disabledByTaskCompletion = false
                        )
                    )
                    reminderScheduler.cancelReminder(current.id)
                    return@withLock
                }

                val prefs = prefsRepo.getSnapshot()
                val now = System.currentTimeMillis()
                val rule = runCatching { RecurrenceRule.valueOf(current.repeatRule) }
                    .getOrDefault(RecurrenceRule.NONE)
                val tzId = current.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }

                if (rule == RecurrenceRule.NONE && current.triggerAtUtc <= now - 30_000L) {
                    statusBanner.value = "زمان این یادآور گذشته است؛ برای فعال‌سازی تاریخ و ساعت جدید انتخاب کن."
                    return@withLock
                }

                var targetTrigger = current.triggerAtUtc
                var targetBase = current.effectiveBaseTriggerAtUtc()
                if (rule != RecurrenceRule.NONE && targetTrigger <= now + 10_000L) {
                    val advanced = JalaliCalendar.advanceRecurrenceToFutureUtc(
                        baseUtcMillis = targetBase,
                        ruleName = rule.name,
                        interval = current.repeatInterval.coerceAtLeast(1),
                        afterUtcMillis = now + 10_000L,
                        timeZoneId = tzId
                    )
                    targetTrigger = advanced
                    targetBase = advanced
                }

                val updated = current.copy(
                    triggerAtUtc = targetTrigger,
                    baseTriggerAtUtc = targetBase,
                    isActive = true,
                    isFired = false,
                    isSnoozed = false,
                    disabledByTaskCompletion = false
                )
                repo.updateReminder(updated)
                val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                    .getOrDefault(prefs.reminderAlertMode)
                reminderScheduler.scheduleReminder(updated, mode)
            }
        }
    }

    fun toggleTaskDone(task: TaskEntity) {
        viewModelScope.launch {
            val defaultMode = prefsRepo.getSnapshot().reminderAlertMode
            if (task.status == TaskStatus.DONE.name) {
                val reactivated = repo.reopenTaskById(task)
                reactivated.forEach { rem ->
                    val mode = runCatching { ReminderAlertMode.valueOf(rem.alertMode) }
                        .getOrDefault(defaultMode)
                    reminderScheduler.scheduleReminder(rem, mode)
                }
            } else {
                val outcome = repo.completeTaskByIdDetailed(task.id)
                if (outcome != null) {
                    applyCompletionReminderChanges(outcome, defaultMode)
                    if (outcome.nextRecurringTask != null) {
                        statusBanner.value = "آفرین! نوبت بعدی «${task.title}» برای دوره آینده ثبت شد."
                    }
                }
            }
        }
    }

    fun moveTaskToList(task: TaskEntity, targetListKey: String) {
        viewModelScope.launch {
            repo.updateTask(task.copy(listType = targetListKey))
            statusBanner.value = "وظیفه به فهرست جدید منتقل شد."
        }
    }

    fun moveTaskToCategory(task: TaskEntity, targetCategory: String) {
        viewModelScope.launch {
            repo.updateTask(task.copy(category = targetCategory))
            statusBanner.value = "دسته‌بندی به «$targetCategory» تغییر یافت."
        }
    }

    fun moveTaskBetweenLists(task: TaskEntity) {
        viewModelScope.launch {
            val lists = repo.getAllListsOnce()
            val idx = lists.indexOfFirst { it.listKey == task.listType }
            val nextKey = if (lists.size > 1 && idx >= 0) {
                lists[(idx + 1) % lists.size].listKey
            } else if (task.listType == TaskListType.PRIMARY_FOCUS.name) {
                TaskListType.BACKLOG_LIFE.name
            } else {
                TaskListType.PRIMARY_FOCUS.name
            }
            repo.updateTask(task.copy(listType = nextKey))
        }
    }

    fun createCustomList(title: String, subtitle: String, colorHex: Long) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val createdId = repo.createCustomList(title, subtitle, colorHex)
            statusBanner.value = if (createdId > 0L) {
                "فهرست «${title.trim()}» ساخته شد."
            } else {
                "فهرستی با این نام از قبل وجود دارد یا نام معتبر نیست."
            }
        }
    }

    fun updateCustomList(list: CustomTaskListEntity) {
        viewModelScope.launch {
            val updated = repo.updateCustomList(list)
            statusBanner.value = if (updated) {
                "فهرست ویرایش شد."
            } else {
                "نام فهرست تکراری یا نامعتبر است."
            }
        }
    }

    fun moveCustomListOrder(listId: Long, delta: Int) {
        viewModelScope.launch { repo.moveCustomListOrder(listId, delta) }
    }

    fun deleteCustomList(list: CustomTaskListEntity) {
        viewModelScope.launch {
            repo.deleteCustomList(list)
            statusBanner.value = "فهرست حذف و وظایف به فهرست اصلی منتقل شدند."
        }
    }

    fun createCategory(name: String, colorHex: Long) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val created = repo.createCategoryStrict(name, colorHex)
            statusBanner.value = if (created) {
                "دسته‌بندی «${name.trim()}» اضافه شد."
            } else {
                "دسته‌بندی «${name.trim()}» از قبل وجود دارد."
            }
        }
    }

    fun updateCategory(category: TaskCategoryEntity, newName: String, newColorHex: Long) {
        viewModelScope.launch {
            val updated = repo.updateCategory(category, newName, newColorHex)
            statusBanner.value = if (updated) {
                "دسته‌بندی ویرایش شد."
            } else {
                "نام دسته‌بندی تکراری یا نامعتبر است."
            }
        }
    }

    fun moveCategoryOrder(categoryId: Long, delta: Int) {
        viewModelScope.launch { repo.moveCategoryOrder(categoryId, delta) }
    }

    fun deleteCategory(category: TaskCategoryEntity) {
        viewModelScope.launch {
            repo.deleteCategory(category)
            statusBanner.value = "دسته‌بندی حذف شد."
        }
    }

    fun postponeTaskToTomorrow(task: TaskEntity) {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val tomorrowMorning = JalaliCalendar.combineDayOffsetAndTime(
                baseUtcMillis = System.currentTimeMillis(),
                dayOffset = 1,
                hour24 = 9,
                minute = 0,
                timeZoneId = prefs.timeZoneId
            )
            repo.updateTask(
                task.copy(
                    scheduledAtUtc = tomorrowMorning,
                    scheduledTimeZoneId = prefs.timeZoneId,
                    status = TaskStatus.TODO.name
                )
            )
            rescheduleTaskRemindersForNewTime(task.id, tomorrowMorning, prefs)
            statusBanner.value = "«${task.title}» با آرامش به فردا منتقل شد."
        }
    }

    fun postponeAllOverdueToTomorrow() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val overdue = repo.getOverdueTasks()
            val tomorrowMorning = JalaliCalendar.combineDayOffsetAndTime(
                baseUtcMillis = System.currentTimeMillis(),
                dayOffset = 1,
                hour24 = 9,
                minute = 0,
                timeZoneId = prefs.timeZoneId
            )
            overdue.forEach { t ->
                if (!t.isFixedEvent) {
                    repo.updateTask(
                        t.copy(
                            scheduledAtUtc = tomorrowMorning,
                            scheduledTimeZoneId = prefs.timeZoneId,
                            status = TaskStatus.TODO.name
                        )
                    )
                    rescheduleTaskRemindersForNewTime(t.id, tomorrowMorning, prefs)
                }
            }
            regenerateDailyPlan()
            statusBanner.value = "کارهای معوقه منعطف به فردا منتقل شدند."
        }
    }

    private suspend fun rescheduleTaskRemindersForNewTime(
        taskId: Long,
        newTaskUtc: Long,
        prefs: UserPreferences
    ) {
        val attached = repo.getRemindersForTask(taskId)
        for (rem in attached) {
            if (!rem.isLinkedToTaskSchedule()) continue
            ReminderLockRegistry.mutexFor(rem.id).withLock {
                val current = repo.getReminderById(rem.id) ?: return@withLock
                val offsetMs = (current.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
                val nextTrigger = newTaskUtc - offsetMs
                val updated = current.copy(
                    triggerAtUtc = nextTrigger,
                    baseTriggerAtUtc = nextTrigger,
                    scheduledTimeZoneId = prefs.timeZoneId,
                    isActive = current.isActive,
                    isFired = if (current.isActive) false else current.isFired,
                    isSnoozed = false
                )
                repo.updateReminder(updated)
                reminderScheduler.cancelReminder(updated.id)
                if (updated.isActive) {
                    val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                        .getOrDefault(prefs.reminderAlertMode)
                    reminderScheduler.scheduleReminder(updated, mode)
                }
            }
        }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch {
            repo.getRemindersForTask(taskId).forEach { reminderScheduler.cancelReminder(it.id) }
            repo.deleteTaskById(taskId)
        }
    }

    fun addSubStep(taskId: Long, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch { repo.addSubStep(taskId, title) }
    }

    fun toggleSubStep(step: SubStepEntity) {
        viewModelScope.launch { repo.toggleSubStep(step) }
    }

    fun breakDownTaskWithAi(task: TaskEntity) {
        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            isAiThinking.value = true
            try {
                val prefs = prefsRepo.getSnapshot()
                val prompt = "کار «${task.title}» را برای فردی با ADHD به ۳ تا ۴ قدم بسیار کوچک، ساده و قابل شروع تقسیم کن. فقط عنوان زیرمرحله‌ها را با خط تیره (-) بنویس."
                val routed = aiRouter.sendTurn(prompt, prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                val lines = routed.result.structured.assistantReplyFa
                    .lines()
                    .map { it.trim().removePrefix("-").removePrefix("•").removePrefix("*").trim() }
                    .filter { it.length in 3..70 }
                    .take(4)

                val stepsToAdd = if (lines.isNotEmpty()) {
                    lines
                } else {
                    listOf(
                        "آماده کردن وسایل یا فایل‌های موردنیاز برای «${task.title}»",
                        "شروع فقط به مدت ۵ دقیقه بدون وسواس",
                        "مرور و جمع‌بندی نهایی"
                    )
                }
                stepsToAdd.forEach { repo.addSubStep(task.id, it) }
                statusBanner.value = "کار به ${JalaliCalendar.toPersianDigits(stepsToAdd.size.toString())} قدم کوچک تقسیم شد."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun addQuickNote(title: String, content: String, category: String) {
        if (content.isBlank() && title.isBlank()) return
        viewModelScope.launch {
            val safeContent = content.ifBlank { title }.trim()
            val safeTitle = title.ifBlank { safeContent.take(36) }.trim()
            val noteId = repo.createNote(
                NoteEntity(
                    title = safeTitle,
                    content = safeContent,
                    category = category.ifBlank { "ایده" }
                )
            )
            repo.saveMemoryFact(safeTitle, safeContent.take(200), "NOTE", noteId)
            statusBanner.value = "یادداشت ذخیره شد."
        }
    }

    fun updateNote(existing: NoteEntity, title: String, content: String, category: String) {
        if (content.isBlank() && title.isBlank()) return
        viewModelScope.launch {
            val safeContent = content.ifBlank { title }.trim()
            val safeTitle = title.ifBlank { safeContent.take(36) }.trim()
            repo.updateNote(
                existing.copy(
                    title = safeTitle,
                    content = safeContent,
                    category = category.ifBlank { existing.category }
                )
            )
            statusBanner.value = "یادداشت ویرایش شد."
        }
    }

    fun convertNoteToTask(note: NoteEntity) {
        viewModelScope.launch {
            val taskId = repo.createTask(
                TaskEntity(
                    title = note.title,
                    description = note.content,
                    listType = TaskListType.PRIMARY_FOCUS.name,
                    priority = TaskPriority.MEDIUM.name,
                    category = note.category
                )
            )
            repo.updateNote(note.copy(linkedTaskId = taskId))
            statusBanner.value = "یادداشت به تسک تبدیل شد."
        }
    }

    fun summarizeNoteWithAi(note: NoteEntity) {
        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            isAiThinking.value = true
            val snapshotUpdatedAt = note.updatedAtUtc
            try {
                val prefs = prefsRepo.getSnapshot()
                val routed = aiRouter.sendTurn(
                    "این یادداشت را در یک تا دو جمله کوتاه و کاربردی فارسی خلاصه کن:\n${note.content}",
                    prefs
                )
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                if (routed.result.providerId == AiProviderId.OFFLINE_NLP) {
                    statusBanner.value = "برای خلاصه‌سازی هوشمند باید یک سرویس ابری متصل باشد."
                    return@launch
                }
                val summary = routed.result.structured.assistantReplyFa.trim()
                val saved = repo.updateNoteSummaryOnly(
                    noteId = note.id,
                    expectedUpdatedAtUtc = snapshotUpdatedAt,
                    summary = summary
                )
                statusBanner.value = if (saved) {
                    "خلاصه هوشمند یادداشت ذخیره شد."
                } else {
                    "یادداشت هم‌زمان تغییر کرده بود؛ خلاصه قدیمی اعمال نشد."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun deleteNote(noteId: Long) {
        viewModelScope.launch { repo.deleteNoteById(noteId) }
    }

    fun snoozeReminder15m(reminder: ReminderEntity) {
        snoozeReminder(reminder.id, 15)
    }

    fun snoozeReminder(reminderId: Long, minutes: Int) {
        viewModelScope.launch {
            ReminderLockRegistry.mutexFor(reminderId).withLock {
                val reminder = repo.getReminderById(reminderId) ?: return@withLock
                val safeMins = minutes.coerceIn(1, 240)
                val updated = reminder.copy(
                    triggerAtUtc = System.currentTimeMillis() + safeMins * 60_000L,
                    baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                    snoozeCount = reminder.snoozeCount + 1,
                    isActive = true,
                    isFired = false,
                    isSnoozed = true,
                    disabledByTaskCompletion = false
                )
                repo.updateReminder(updated)
                val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                    .getOrDefault(prefsRepo.getSnapshot().reminderAlertMode)
                reminderScheduler.scheduleReminder(updated, mode)
                context.sendBroadcast(
                    Intent(context, ReminderReceiver::class.java).apply {
                        action = ReminderConstants.ACTION_DISMISS
                        putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
                    }
                )
                ReminderAlarmBus.emitDismissed(reminderId)
                statusBanner.value = "یادآوری ${JalaliCalendar.toPersianDigits(safeMins.toString())} دقیقه به تعویق افتاد."
            }
        }
    }

    fun completeReminderById(reminderId: Long) {
        viewModelScope.launch {
            ReminderLockRegistry.mutexFor(reminderId).withLock {
                val reminder = repo.getReminderById(reminderId) ?: return@withLock
                val prefs = prefsRepo.getSnapshot()
                val now = System.currentTimeMillis()
                val linkedTaskId = reminder.taskId

                if (linkedTaskId != null) {
                    // Complete linked task FIRST so active reminders are included in canceledReminderIds
                    // and recurring task reminders remain active for the next cycle (FIX-05).
                    val outcome = repo.completeTaskByIdDetailed(linkedTaskId)
                    val latest = repo.getReminderById(reminderId)
                    if (latest != null && (latest.isActive || latest.isSnoozed || !latest.isFired)) {
                        repo.updateReminder(
                            latest.copy(
                                isActive = false,
                                isFired = true,
                                isSnoozed = false
                            )
                        )
                    }
                    reminderScheduler.cancelReminder(reminderId)
                    if (outcome != null) {
                        applyCompletionReminderChanges(outcome, prefs.reminderAlertMode)
                    }
                    statusBanner.value = "یادآوری و کار مرتبط با آن تکمیل شد."
                } else {
                    // Standalone reminder (FIX-06): advance recurring instead of permanently disabling.
                    val repeatRule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                        .getOrDefault(RecurrenceRule.NONE)
                    reminderScheduler.cancelReminder(reminderId)
                    if (repeatRule != RecurrenceRule.NONE) {
                        val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }
                        val safeInterval = reminder.repeatInterval.coerceAtLeast(1)
                        val preservedBase = reminder.effectiveBaseTriggerAtUtc()
                        val nextUtc = if (reminder.isSnoozed && preservedBase > now + 10_000L) {
                            preservedBase
                        } else {
                            val oneStep = JalaliCalendar.addRecurrenceUtc(
                                baseUtcMillis = preservedBase,
                                ruleName = repeatRule.name,
                                interval = safeInterval,
                                timeZoneId = tzId
                            )
                            JalaliCalendar.advanceRecurrenceToFutureUtc(
                                baseUtcMillis = oneStep,
                                ruleName = repeatRule.name,
                                interval = safeInterval,
                                afterUtcMillis = now + 10_000L,
                                timeZoneId = tzId
                            )
                        }
                        val nextRem = reminder.copy(
                            triggerAtUtc = nextUtc,
                            baseTriggerAtUtc = nextUtc,
                            isActive = true,
                            isFired = false,
                            isSnoozed = false,
                            disabledByTaskCompletion = false
                        )
                        repo.updateReminder(nextRem)
                        val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                            .getOrDefault(prefs.reminderAlertMode)
                        reminderScheduler.scheduleReminder(nextRem, mode)
                        statusBanner.value = "این نوبت انجام شد و یادآور تکرارشونده برای دوره بعدی تنظیم شد."
                    } else {
                        repo.updateReminder(
                            reminder.copy(
                                isActive = false,
                                isFired = true,
                                isSnoozed = false,
                                disabledByTaskCompletion = false
                            )
                        )
                        statusBanner.value = "یادآوری تکمیل شد."
                    }
                }

                context.sendBroadcast(
                    Intent(context, ReminderReceiver::class.java).apply {
                        action = ReminderConstants.ACTION_DISMISS
                        putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
                    }
                )
                ReminderAlarmBus.emitDismissed(reminderId)
            }
        }
    }

    fun dismissActiveAlarmReminder(reminderId: Long) {
        context.sendBroadcast(
            Intent(context, ReminderReceiver::class.java).apply {
                action = ReminderConstants.ACTION_DISMISS
                putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
            }
        )
        ReminderAlarmBus.emitDismissed(reminderId)
    }

    fun deleteReminder(reminderId: Long) {
        viewModelScope.launch {
            reminderScheduler.cancelReminder(reminderId)
            repo.deleteReminderById(reminderId)
        }
    }

    fun logQuickFocusSession(title: String, minutes: Int = 15) {
        if (minutes <= 0) {
            statusBanner.value = "برای ثبت زمان تمرکز، حداقل ۱ دقیقه فعالیت واقعی لازم است."
            return
        }
        viewModelScope.launch {
            repo.logFocusMinutes(title, minutes)
            statusBanner.value = "آفرین! ${JalaliCalendar.toPersianDigits(minutes.toString())} دقیقه تمرکز ثبت شد."
        }
    }

    fun deleteMemoryFact(id: Long) {
        viewModelScope.launch { repo.deleteMemoryFact(id) }
    }

    fun clearChatHistory() {
        val prevJob = cancelActiveAiAndVoice()
        viewModelScope.launch {
            prevJob?.cancelAndJoin()
            repo.clearChatHistory()
        }
    }

    fun clearAllAssistantMemoryAndChat() {
        val prevJob = cancelActiveAiAndVoice()
        viewModelScope.launch {
            prevJob?.cancelAndJoin()
            repo.clearAssistantHistoryAndAllMemory()
            statusBanner.value = "تاریخچه گفتگو و حافظه محلی دستیار پاک‌سازی شد."
        }
    }

    fun updateDualListNames(l1Title: String, l1Sub: String, l2Title: String, l2Sub: String) {
        viewModelScope.launch {
            repo.updateDualListTitlesSynced(l1Title, l1Sub, l2Title, l2Sub)
            statusBanner.value = "نام فهرست‌ها به‌روزرسانی شد."
        }
    }

    fun setPreferOfflineDictation(preferOffline: Boolean) {
        optimisticOfflineDictation.value = preferOffline
        viewModelScope.launch {
            withContext(NonCancellable) {
                prefsRepo.updatePreferOfflineDictation(preferOffline)
            }
            prefsRepo.preferencesFlow.first { it.preferOfflineDictation == preferOffline }
            if (optimisticOfflineDictation.value == preferOffline) {
                optimisticOfflineDictation.value = null
            }
        }
    }

    fun setActiveProviderImmediate(providerId: AiProviderId) {
        optimisticActiveProvider.value = providerId
        viewModelScope.launch {
            withContext(NonCancellable) {
                prefsRepo.updateActiveProviderImmediate(providerId)
            }
            prefsRepo.preferencesFlow.first { it.activeProvider == providerId }
            if (optimisticActiveProvider.value == providerId) {
                optimisticActiveProvider.value = null
            }
        }
    }

    suspend fun fetchProviderModels(
        providerId: AiProviderId,
        baseUrl: String,
        apiKey: String
    ): Result<List<String>> = AiModelFetcher.fetchModels(providerId, baseUrl, apiKey)

    fun updatePersonalizationSettings(
        fontScale: Float,
        heroGreetingTitle: String,
        heroGreetingSubtitle: String,
        listOneTitle: String,
        listTwoTitle: String,
        defaultTaskPriority: TaskPriority,
        prioritizeUrgentFirst: Boolean,
        priorityUrgentLabel: String,
        priorityHighLabel: String,
        priorityMediumLabel: String,
        priorityLowLabel: String
    ) {
        viewModelScope.launch {
            prefsRepo.updatePersonalizationSettings(
                fontScale = fontScale,
                heroGreetingTitle = heroGreetingTitle,
                heroGreetingSubtitle = heroGreetingSubtitle,
                listOneTitle = listOneTitle,
                listTwoTitle = listTwoTitle,
                defaultTaskPriority = defaultTaskPriority,
                prioritizeUrgentFirst = prioritizeUrgentFirst,
                priorityUrgentLabel = priorityUrgentLabel,
                priorityHighLabel = priorityHighLabel,
                priorityMediumLabel = priorityMediumLabel,
                priorityLowLabel = priorityLowLabel
            )
            repo.updateDualListTitlesSynced(
                listOneTitle = listOneTitle,
                listTwoTitle = listTwoTitle
            )
            statusBanner.value = "ظاهر، اندازه متن و اولویت‌ها ذخیره شد."
        }
    }

    fun updateAlertSettings(
        reminderAlertMode: ReminderAlertMode,
        reminderLeadMinutes: Int,
        quietHoursEnabled: Boolean,
        quietHoursStart: Int,
        quietHoursEnd: Int,
        customReminderMessage: String
    ) {
        viewModelScope.launch {
            prefsRepo.updateAlertSettings(
                reminderAlertMode = reminderAlertMode,
                reminderLeadMinutes = reminderLeadMinutes,
                quietHoursEnabled = quietHoursEnabled,
                quietHoursStart = quietHoursStart,
                quietHoursEnd = quietHoursEnd,
                customReminderMessage = customReminderMessage
            )
            reminderScheduler.ensureNotificationChannel(reminderAlertMode)
            statusBanner.value = "تنظیمات هشدارها و زمان‌بندی یادآورها ذخیره شد."
        }
    }

    fun updateSchedulePreferences(
        timeZoneId: String,
        workStart: Int,
        workEnd: Int,
        maxFocusMin: Int,
        breakMin: Int,
        persianDigits: Boolean,
        ttsEnabled: Boolean,
        autoSyncDeviceTimeZone: Boolean = true
    ) {
        viewModelScope.launch {
            val previousTz = prefsRepo.getLastSyncedTimeZone()
            val resolvedTz = if (autoSyncDeviceTimeZone) JalaliCalendar.deviceZoneId() else timeZoneId
            prefsRepo.updateScheduleSettings(
                timeZoneId = resolvedTz,
                workStartHour = workStart,
                workEndHour = workEnd,
                maxDailyFocusMinutes = maxFocusMin,
                preferredBreakMinutes = breakMin,
                usePersianDigits = persianDigits,
                ttsEnabled = ttsEnabled,
                autoSyncDeviceTimeZone = autoSyncDeviceTimeZone
            )
            lastSyncedZoneId = resolvedTz
            val reanchored = repo.reanchorSchedulesForTimeZoneChange(resolvedTz, previousTz)
            if (reanchored.isNotEmpty()) {
                reminderScheduler.rescheduleAllPending(reanchored, prefsRepo.getSnapshot().reminderAlertMode)
            }
            statusBanner.value = "تنظیمات زمان‌بندی و منطقه زمانی ذخیره شد."
        }
    }

    fun updateAiProviderSettings(
        activeProvider: AiProviderId,
        autoFailover: Boolean,
        geminiDirectEnabled: Boolean,
        geminiDirectKey: String,
        geminiDirectModel: String,
        firebaseEnabled: Boolean,
        firebaseModel: String,
        openRouterEnabled: Boolean,
        openRouterKey: String,
        openRouterModel: String,
        nvidiaEnabled: Boolean,
        nvidiaKey: String,
        nvidiaModel: String,
        ollamaEnabled: Boolean,
        ollamaUrl: String,
        ollamaModel: String
    ) {
        viewModelScope.launch {
            val res = prefsRepo.updateAiProviderConfig(
                activeProvider = activeProvider,
                autoFailoverEnabled = autoFailover,
                geminiDirectEnabled = geminiDirectEnabled,
                geminiDirectApiKey = geminiDirectKey,
                geminiDirectModelId = geminiDirectModel,
                firebaseEnabled = firebaseEnabled,
                firebaseModelId = firebaseModel,
                openRouterEnabled = openRouterEnabled,
                openRouterApiKey = openRouterKey,
                openRouterModelId = openRouterModel,
                nvidiaEnabled = nvidiaEnabled,
                nvidiaApiKey = nvidiaKey,
                nvidiaModelId = nvidiaModel,
                localOllamaEnabled = ollamaEnabled,
                localOllamaUrl = ollamaUrl,
                localOllamaModelId = ollamaModel
            )
            statusBanner.value = if (res.isSuccess) {
                "تنظیمات هوش مصنوعی با امنیت ذخیره شد."
            } else {
                res.exceptionOrNull()?.message ?: "خطا در ذخیره‌سازی امن کلیدهای هوش مصنوعی."
            }
        }
    }

    suspend fun teardownSessionForSignOut() {
        val prevJob = cancelActiveAiAndVoice()
        prevJob?.cancelAndJoin()
        CloudSyncWorker.cancelForOwner(context, userId)
        repo.close()
        prefsRepo.clearInMemorySecrets()
        runCatching {
            repo.getAllRemindersOnce().forEach { rem ->
                reminderScheduler.cancelReminder(rem.id)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        cancelActiveAiAndVoice()
        CloudSyncWorker.cancelForOwner(context, userId)
        repo.close()
        prefsRepo.clearInMemorySecrets()
        voiceManager.release()
    }

    companion object {
        fun provideFactory(
            context: Context,
            userId: String,
            enableCloudSync: Boolean = true
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                MainViewModel(context, userId, enableCloudSync)
            }
        }
    }
}
