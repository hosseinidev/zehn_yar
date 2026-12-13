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
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.toFriendlyFirestoreMessageFa
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderAlarmActivity
import com.example.reminders.ReminderAlarmBus
import com.example.reminders.ReminderCapabilities
import com.example.reminders.ReminderConstants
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
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext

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
    val currentTimeUtc: Long = System.currentTimeMillis()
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
                firestoreSync.observeUserTasks(userId)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        cloudSyncError.value = toFriendlyFirestoreMessageFa(e)
                    }
                    .collect { cloudTasks ->
                        cloudSyncError.value = null
                        val canceledReminderIds = repo.applyCloudTasksSnapshot(cloudTasks)
                        canceledReminderIds.forEach { reminderScheduler.cancelReminder(it) }
                    }
            }
            viewModelScope.launch {
                firestoreSync.observeUserNotes(userId)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        cloudSyncError.value = toFriendlyFirestoreMessageFa(e)
                    }
                    .collect { cloudNotes ->
                        cloudSyncError.value = null
                        repo.applyCloudNotesSnapshot(cloudNotes)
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

    fun refreshReminderCapabilities() {
        reminderCapabilitiesFlow.value = reminderScheduler.checkCapabilities()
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
        val aiUsage: List<AiUsageLogEntity>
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
        repo.recentActivityLogs,
        repo.aiUsageLogs
    ) { plan, chat, memory, activity, aiUsage ->
        SecondaryDataBundle(plan, chat, memory, activity, aiUsage)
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
            currentTimeUtc = agentMeta[4] as Long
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

    fun sendUserMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isAiThinking.value) return

        viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.ANALYZED
            try {
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = text))
                val prefs = prefsRepo.getSnapshot()
                val outcome = agentCoordinator.handleTextTurn(text, prefs)
                applyAgentOutcome(outcome, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                agentStateFlow.value = AgentExecutionState.FAILED
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
            }
        }
    }

    fun sendVoiceAudio(audioBytes: ByteArray, mimeType: String = "audio/mp4") {
        if (audioBytes.isEmpty() || isAiThinking.value) return

        viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.ANALYZED
            try {
                val prefs = prefsRepo.getSnapshot()
                val (transcript, outcome) = agentCoordinator.handleVoiceTurn(audioBytes, mimeType, prefs)
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = transcript))
                applyAgentOutcome(outcome, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                agentStateFlow.value = AgentExecutionState.FAILED
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
            }
        }
    }

    fun confirmProposedPlan() {
        if (isAiThinking.value) return
        viewModelScope.launch {
            aiError.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.EXECUTING
            try {
                val prefs = prefsRepo.getSnapshot()
                val outcome = agentCoordinator.confirmCurrentProposedPlan(prefs)
                applyAgentOutcome(outcome, prefs)
                recalculateTodayPlanQuietly(prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                agentStateFlow.value = AgentExecutionState.FAILED
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
            }
        }
    }

    fun rejectProposedPlan() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val outcome = agentCoordinator.rejectCurrentProposedPlan()
            applyAgentOutcome(outcome, prefs)
        }
    }

    private suspend fun applyAgentOutcome(outcome: AgentTurnOutcome, prefs: UserPreferences) {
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

        if (prefs.ttsEnabled) {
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
    ): com.example.planner.DailyPlanBuildResult {
        val prefs = overridePrefs ?: prefsRepo.getSnapshot()
        val now = System.currentTimeMillis()
        val allTasks = repo.getAllTasksOnce()
        val dateKey = JalaliCalendar.fromUtcMillis(now, prefs.timeZoneId).toKey()
        val existingSlots = repo.getPlanForDateOnce(dateKey)

        val result = plannerEngine.buildAdaptivePlan(
            tasks = allTasks,
            prefs = prefs,
            nowUtc = now,
            existingSlots = existingSlots
        )
        repo.replacePlanForDate(result.jalaliDateKey, result.slots)
        return result
    }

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
            val taskId: Long

            if (existingTask == null) {
                taskId = repo.createTask(
                    TaskEntity(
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
                )
            } else {
                taskId = existingTask.id
                repo.updateTask(
                    existingTask.copy(
                        title = cleanTitle,
                        description = description.trim(),
                        listType = listKey.ifBlank { existingTask.listType },
                        priority = priority.name,
                        scheduledAtUtc = scheduledAtUtc,
                        estimatedMinutes = estimatedMinutes,
                        isFixedEvent = isFixedEvent && scheduledAtUtc != null,
                        category = category.ifBlank { "عمومی" },
                        recurrenceRule = recurrenceRule.name,
                        recurrenceInterval = recurrenceInterval.coerceAtLeast(1),
                        scheduledTimeZoneId = if (scheduledAtUtc != null) tz else "",
                        nextStepHint = nextStepHint.trim()
                    )
                )
            }

            // Reconcile attached reminders in-place so existing IDs, notification identity, snoozeCount, and paused states are preserved
            val previousRems = repo.getRemindersForTask(taskId)
            val previousById = previousRems.associateBy { it.id }
            val retainedIds = mutableSetOf<Long>()

            val draftsToPersist = if (reminderDrafts.isNotEmpty()) {
                reminderDrafts
            } else if (existingTask == null && scheduledAtUtc != null && scheduledAtUtc > System.currentTimeMillis() + 30_000L) {
                // Convenient default reminder linked relatively to the task when creating a new scheduled task
                val leadMin = prefs.reminderLeadMinutes.coerceIn(0, 120)
                val leadMs = leadMin * 60_000L
                val candidate = scheduledAtUtc - leadMs
                val now = System.currentTimeMillis()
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

            draftsToPersist.forEach { d ->
                val resolvedLinkType = d.scheduleLinkType.ifBlank {
                    if (d.offsetMinutesBeforeTask != null) {
                        ReminderLinkType.RELATIVE_TO_TASK.name
                    } else {
                        ReminderLinkType.INDEPENDENT.name
                    }
                }
                val existingRem = d.id.takeIf { it > 0L }?.let { previousById[it] }
                if (existingRem != null) {
                    retainedIds.add(existingRem.id)
                    val newRuleName = d.repeatRule.name
                    val newInterval = d.repeatInterval.coerceAtLeast(1)
                    val scheduleChanged = existingRem.triggerAtUtc != d.triggerAtUtc ||
                        existingRem.repeatRule != newRuleName ||
                        existingRem.repeatInterval != newInterval ||
                        existingRem.scheduledTimeZoneId != tz
                    val updatedEntity = existingRem.copy(
                        title = "یادآوری: ${d.title.ifBlank { cleanTitle }}",
                        message = d.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = d.triggerAtUtc,
                        baseTriggerAtUtc = if (scheduleChanged) d.triggerAtUtc else existingRem.effectiveBaseTriggerAtUtc(),
                        repeatRule = newRuleName,
                        repeatInterval = newInterval,
                        priority = d.priority.name,
                        alertMode = d.alertMode.name,
                        offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = d.isImportant,
                        isActive = if (scheduleChanged) true else existingRem.isActive,
                        isFired = if (scheduleChanged) false else existingRem.isFired
                    )
                    reminderScheduler.cancelReminder(existingRem.id)
                    repo.updateReminder(updatedEntity)
                    reminderScheduler.ensureNotificationChannel(d.alertMode)
                    if (updatedEntity.isActive && !updatedEntity.isFired) {
                        reminderScheduler.scheduleReminder(updatedEntity, d.alertMode)
                    }
                } else {
                    val remEntity = ReminderEntity(
                        taskId = taskId,
                        title = "یادآوری: ${d.title.ifBlank { cleanTitle }}",
                        message = d.message.ifBlank { prefs.customReminderMessage },
                        triggerAtUtc = d.triggerAtUtc,
                        baseTriggerAtUtc = d.triggerAtUtc,
                        repeatRule = d.repeatRule.name,
                        repeatInterval = d.repeatInterval.coerceAtLeast(1),
                        priority = d.priority.name,
                        alertMode = d.alertMode.name,
                        offsetMinutesBeforeTask = d.offsetMinutesBeforeTask,
                        scheduleLinkType = resolvedLinkType,
                        scheduledTimeZoneId = tz,
                        isImportant = d.isImportant
                    )
                    val newRemId = repo.createReminder(remEntity)
                    retainedIds.add(newRemId)
                    reminderScheduler.ensureNotificationChannel(d.alertMode)
                    repo.getReminderById(newRemId)?.let {
                        reminderScheduler.scheduleReminder(it, d.alertMode)
                    }
                }
            }

            previousRems.filter { it.id !in retainedIds }.forEach { removed ->
                reminderScheduler.cancelReminder(removed.id)
                repo.deleteReminderById(removed.id)
            }

            statusBanner.value = if (existingTask == null) {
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
            val cleanTitle = draft.title.trim()
            val formattedTitle = if (cleanTitle.startsWith("یادآوری:")) cleanTitle else "یادآوری: $cleanTitle"
            val resolvedLinkType = if (linkedTaskId != null && draft.offsetMinutesBeforeTask != null) {
                ReminderLinkType.RELATIVE_TO_TASK.name
            } else {
                ReminderLinkType.INDEPENDENT.name
            }
            val entity = if (existing != null) {
                existing.copy(
                    taskId = linkedTaskId,
                    title = formattedTitle,
                    message = draft.message.ifBlank { prefs.customReminderMessage },
                    triggerAtUtc = draft.triggerAtUtc,
                    baseTriggerAtUtc = draft.triggerAtUtc,
                    repeatRule = draft.repeatRule.name,
                    repeatInterval = draft.repeatInterval.coerceAtLeast(1),
                    priority = draft.priority.name,
                    alertMode = draft.alertMode.name,
                    offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                    scheduleLinkType = resolvedLinkType,
                    scheduledTimeZoneId = tz,
                    isImportant = draft.isImportant,
                    isActive = true,
                    isFired = false
                )
            } else {
                ReminderEntity(
                    taskId = linkedTaskId,
                    title = formattedTitle,
                    message = draft.message.ifBlank { prefs.customReminderMessage },
                    triggerAtUtc = draft.triggerAtUtc,
                    baseTriggerAtUtc = draft.triggerAtUtc,
                    repeatRule = draft.repeatRule.name,
                    repeatInterval = draft.repeatInterval.coerceAtLeast(1),
                    priority = draft.priority.name,
                    alertMode = draft.alertMode.name,
                    offsetMinutesBeforeTask = draft.offsetMinutesBeforeTask,
                    scheduleLinkType = resolvedLinkType,
                    scheduledTimeZoneId = tz,
                    isImportant = draft.isImportant,
                    isActive = true,
                    isFired = false
                )
            }

            val savedId = if (existing != null) {
                reminderScheduler.cancelReminder(existing.id)
                repo.updateReminder(entity)
                existing.id
            } else {
                repo.createReminder(entity)
            }
            reminderScheduler.ensureNotificationChannel(draft.alertMode)
            repo.getReminderById(savedId)?.let { reminderScheduler.scheduleReminder(it, draft.alertMode) }
            statusBanner.value = if (existing != null) "یادآور ویرایش شد." else "یادآور با موفقیت تنظیم شد."
        }
    }

    fun toggleReminderActive(reminder: ReminderEntity) {
        viewModelScope.launch {
            val nextActive = !reminder.isActive
            if (!nextActive) {
                repo.updateReminder(reminder.copy(isActive = false))
                reminderScheduler.cancelReminder(reminder.id)
                return@launch
            }

            val prefs = prefsRepo.getSnapshot()
            val now = System.currentTimeMillis()
            val rule = runCatching { RecurrenceRule.valueOf(reminder.repeatRule) }
                .getOrDefault(RecurrenceRule.NONE)
            val tzId = reminder.scheduledTimeZoneId.ifBlank { prefs.timeZoneId }

            if (rule == RecurrenceRule.NONE && reminder.triggerAtUtc <= now - 30_000L) {
                statusBanner.value = "زمان این یادآور گذشته است؛ برای فعال‌سازی تاریخ و ساعت جدید انتخاب کن."
                return@launch
            }

            var targetTrigger = reminder.triggerAtUtc
            var targetBase = reminder.effectiveBaseTriggerAtUtc()
            if (rule != RecurrenceRule.NONE && targetTrigger <= now + 10_000L) {
                var nextUtc = targetBase
                var guard = 0
                while (nextUtc <= now + 10_000L && guard < 500) {
                    nextUtc = JalaliCalendar.addRecurrenceUtc(
                        baseUtcMillis = nextUtc,
                        ruleName = rule.name,
                        interval = reminder.repeatInterval.coerceAtLeast(1),
                        timeZoneId = tzId
                    )
                    guard++
                }
                targetTrigger = nextUtc
                targetBase = nextUtc
            }

            val updated = reminder.copy(
                triggerAtUtc = targetTrigger,
                baseTriggerAtUtc = targetBase,
                isActive = true,
                isFired = false
            )
            repo.updateReminder(updated)
            val mode = runCatching { ReminderAlertMode.valueOf(updated.alertMode) }
                .getOrDefault(prefs.reminderAlertMode)
            reminderScheduler.scheduleReminder(updated, mode)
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
            val offsetMs = (rem.offsetMinutesBeforeTask ?: 0).coerceAtLeast(0) * 60_000L
            val nextTrigger = newTaskUtc - offsetMs
            val updated = rem.copy(
                triggerAtUtc = nextTrigger,
                baseTriggerAtUtc = nextTrigger,
                scheduledTimeZoneId = prefs.timeZoneId,
                isActive = rem.isActive,
                isFired = if (rem.isActive) false else rem.isFired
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
        viewModelScope.launch {
            isAiThinking.value = true
            try {
                val prefs = prefsRepo.getSnapshot()
                val prompt = "کار «${task.title}» را برای فردی با ADHD به ۳ تا ۴ قدم بسیار کوچک، ساده و قابل شروع تقسیم کن. فقط عنوان زیرمرحله‌ها را با خط تیره (-) بنویس."
                val routed = aiRouter.sendTurn(prompt, prefs)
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
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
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
        viewModelScope.launch {
            isAiThinking.value = true
            val snapshotUpdatedAt = note.updatedAtUtc
            try {
                val prefs = prefsRepo.getSnapshot()
                val routed = aiRouter.sendTurn(
                    "این یادداشت را در یک تا دو جمله کوتاه و کاربردی فارسی خلاصه کن:\n${note.content}",
                    prefs
                )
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
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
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
            val reminder = repo.getReminderById(reminderId) ?: return@launch
            val safeMins = minutes.coerceIn(1, 240)
            val updated = reminder.copy(
                triggerAtUtc = System.currentTimeMillis() + safeMins * 60_000L,
                baseTriggerAtUtc = reminder.effectiveBaseTriggerAtUtc(),
                snoozeCount = reminder.snoozeCount + 1,
                isActive = true,
                isFired = false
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

    fun completeReminderById(reminderId: Long) {
        viewModelScope.launch {
            val reminder = repo.getReminderById(reminderId) ?: return@launch
            repo.updateReminder(reminder.copy(isActive = false, isFired = true))
            reminderScheduler.cancelReminder(reminderId)
            reminder.taskId?.let { tId ->
                val outcome = repo.completeTaskByIdDetailed(tId)
                if (outcome != null) {
                    applyCompletionReminderChanges(outcome, prefsRepo.getSnapshot().reminderAlertMode)
                }
            }
            context.sendBroadcast(
                Intent(context, ReminderReceiver::class.java).apply {
                    action = ReminderConstants.ACTION_DISMISS
                    putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
                }
            )
            ReminderAlarmBus.emitDismissed(reminderId)
            statusBanner.value = "یادآوری و کار مرتبط با آن تکمیل شد."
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
        viewModelScope.launch {
            repo.logFocusMinutes(title, minutes)
            statusBanner.value = "آفرین! ${JalaliCalendar.toPersianDigits(minutes.toString())} دقیقه تمرکز ثبت شد."
        }
    }

    fun deleteMemoryFact(id: Long) {
        viewModelScope.launch { repo.deleteMemoryFact(id) }
    }

    fun clearChatHistory() {
        agentCoordinator.memory.clearPlanningState()
        proposedPlanFlow.value = null
        clarificationFlow.value = null
        agentStateFlow.value = AgentExecutionState.RECEIVED
        viewModelScope.launch { repo.clearChatHistory() }
    }

    fun updateDualListNames(l1Title: String, l1Sub: String, l2Title: String, l2Sub: String) {
        viewModelScope.launch {
            prefsRepo.updateDualListNames(l1Title, l1Sub, l2Title, l2Sub)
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
            prefsRepo.updateAiProviderConfig(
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
            statusBanner.value = "تنظیمات هوش مصنوعی با امنیت ذخیره شد."
        }
    }

    override fun onCleared() {
        super.onCleared()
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
