package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.ai.AiErrorCategory
import com.example.core.ai.AiModelFetcher
import com.example.core.ai.AiProviderConnectionTester
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.ProviderDiagnosticReport
import com.example.core.ai.VoiceTurnException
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
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.CloudSyncWorker
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.toFriendlyFirestoreMessageFa
import com.example.core.data.repo.ReminderHealthReport
import com.example.core.data.repo.UnifiedReminderService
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
import kotlinx.coroutines.TimeoutCancellationException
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

data class PendingVoiceRecoveryUiState(
    val transcriptDraft: String = "",
    val errorMessageFa: String = "",
    val errorCategory: AiErrorCategory = AiErrorCategory.OTHER,
    val audioBytes: ByteArray? = null,
    val mimeType: String = "audio/mp4",
    val sessionId: Long = 0L
)

enum class MissingPermissionActionTarget {
    EXACT_ALARM,
    FULL_SCREEN_INTENT
}

data class ReminderPermissionPromptState(
    val missingExactAlarm: Boolean,
    val missingFullScreenIntent: Boolean,
    val summaryFa: String,
    val primaryTarget: MissingPermissionActionTarget
)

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
    val totalFocusMinutes: Int = 0,
    val pendingVoiceRecovery: PendingVoiceRecoveryUiState? = null,
    val isTestingAiConnection: Boolean = false,
    val lastAiDiagnosticReport: ProviderDiagnosticReport? = null,
    val lastModelRoutingInfoFa: String? = null,
    val reminderHealthReport: ReminderHealthReport = ReminderHealthReport(),
    val pendingReminderPermissionPrompt: ReminderPermissionPromptState? = null
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MainViewModel(
    appContext: Context,
    private val userId: String,
    enableCloudSync: Boolean = true,
    firebaseProviderOverride: com.example.core.ai.FirebaseAiProvider? = null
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
    private val unifiedReminderService = UnifiedReminderService(
        context = context,
        repo = repo,
        prefsRepo = prefsRepo,
        scheduler = reminderScheduler
    )
    private val plannerEngine = AdaptivePlannerEngine()
    private val toolExecutor = AssistantToolExecutor(repo, reminderScheduler, plannerEngine)
    private val aiRouter = AiProviderRouter(context, repo, firebaseProviderOverride)
    private val agentCoordinator = AgentCoordinator(
        repo = repo,
        aiRouter = aiRouter,
        toolExecutor = toolExecutor,
        reminderScheduler = reminderScheduler,
        plannerEngine = plannerEngine
    )
    val voiceManager = PersianVoiceManager(context, aiRouter, prefsRepo)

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
    private val pendingVoiceRecoveryFlow = MutableStateFlow<PendingVoiceRecoveryUiState?>(null)
    private val isTestingAiConnectionFlow = MutableStateFlow(false)
    private val lastAiDiagnosticReportFlow = MutableStateFlow<ProviderDiagnosticReport?>(null)
    private val lastModelRoutingInfoFlow = MutableStateFlow<String?>(null)
    private val reminderHealthReportFlow = MutableStateFlow(ReminderHealthReport())
    private val pendingPermissionPromptFlow = MutableStateFlow<ReminderPermissionPromptState?>(null)
    private var pendingSaveOperation: PendingSaveOperation? = null
    private var lastSyncedZoneId: String? = null
    private var activeAiJob: Job? = null
    private val aiTurnEpoch = AtomicLong(0L)
    private val sessionClosed = java.util.concurrent.atomic.AtomicBoolean(false)

    private sealed interface PendingSaveOperation {
        data class SaveTaskOp(
            val existingTask: TaskEntity?,
            val title: String,
            val description: String,
            val listKey: String,
            val category: String,
            val priority: TaskPriority,
            val estimatedMinutes: Int?,
            val scheduledAtUtc: Long?,
            val isFixedEvent: Boolean,
            val recurrenceRule: RecurrenceRule,
            val recurrenceInterval: Int,
            val nextStepHint: String,
            val reminderDrafts: List<ReminderDraft>,
            val explicitlyRemovedAllReminders: Boolean
        ) : PendingSaveOperation

        data class SaveReminderOp(
            val existing: ReminderEntity?,
            val draft: ReminderDraft,
            val linkedTaskId: Long?
        ) : PendingSaveOperation
    }

    init {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            repo.ensureDefaultListsAndCategoriesSeeded(prefs)
            if (userId.isNotBlank()) {
                hasGuestDataFlow.value = repo.hasGuestDataToImport()
            }
            voiceManager.restorePendingSessionFromStore()?.let { restoredMeta ->
                val session = voiceManager.getPendingVoiceSession()
                if (session != null) {
                    val cat = runCatching { AiErrorCategory.valueOf(restoredMeta.errorCategoryName) }
                        .getOrDefault(AiErrorCategory.OTHER)
                    pendingVoiceRecoveryFlow.value = PendingVoiceRecoveryUiState(
                        transcriptDraft = restoredMeta.transcriptDraft,
                        errorMessageFa = restoredMeta.errorMessageFa.ifBlank {
                            "جلسه صوتی ذخیره‌شده بازیابی شد؛ می‌توانی دوباره ارسال کنی یا لغو کنی."
                        },
                        errorCategory = cat,
                        audioBytes = session.audioBytes,
                        mimeType = session.mimeType,
                        sessionId = session.sessionId
                    )
                }
            }
            refreshDeviceTimeZoneIfNeeded()
            refreshReminderCapabilities()
            reminderScheduler.schedulePeriodicReconciliation()
            val nowInit = System.currentTimeMillis()
            val recentActiveIds = repo.getRecentActiveUnfiredReminders(
                sinceUtc = nowInit - 15 * 60_000L,
                untilUtc = nowInit
            ).map { it.id }
            ReminderAlarmBus.restoreFromRecentActiveIds(recentActiveIds)
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                targetOwnerId = userId,
                enableCloudSync = firestoreSync != null
            )
            refreshReminderHealthReport()
            if (firestoreSync != null && userId.isNotBlank()) {
                repo.flushPendingCloudSync()
            }
        }

        com.example.widgets.TodayTasksWidgetProvider.setActiveOwnerId(context, userId)
        com.example.widgets.TodayTasksWidgetProvider.requestRefresh(context)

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
                    listOf(
                        it.currentEnergyLevel,
                        it.workStartHour,
                        it.workEndHour,
                        it.maxDailyFocusMinutes,
                        it.timeZoneId,
                        it.usePersianDigits,
                        it.prioritizeUrgentFirst
                    )
                }.distinctUntilChanged(),
                todayKeyFlow
            ) { _, _, _ -> Unit }
                .debounce(350L)
                .collect {
                    recalculateTodayPlanQuietly()
                    com.example.widgets.TodayTasksWidgetProvider.requestRefresh(context)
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
        refreshReminderHealthReport()
        return caps
    }

    fun refreshReminderHealthReport() {
        viewModelScope.launch {
            runCatching { unifiedReminderService.inspectHealthReport() }
                .onSuccess { reminderHealthReportFlow.value = it }
        }
    }

    fun reconcileMissedRemindersCatchUp() {
        viewModelScope.launch {
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                targetOwnerId = userId,
                enableCloudSync = firestoreSync != null
            )
            refreshReminderHealthReport()
        }
    }

    fun openExactAlarmSettings() = reminderScheduler.openExactAlarmSettings()
    fun openBatteryOptimizationSettings() = reminderScheduler.openBatteryOptimizationSettings()
    fun openNotificationSettings() = reminderScheduler.openNotificationSettings()
    fun openChannelSettings(channelId: String) = reminderScheduler.openChannelSettings(channelId)
    fun openFullScreenIntentSettings() = reminderScheduler.openFullScreenIntentSettings()
    fun openNotificationPolicySettings() = reminderScheduler.openNotificationPolicySettings()

    fun sendTestReminderNotification() {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val detail = ReminderNotificationPresenter.showTestNotificationDetailed(
                context = context,
                prefs = prefs,
                allowFullScreenIntentForTest = true
            )
            prefsRepo.recordReminderDeliveryTelemetry(
                triggeredAtUtc = System.currentTimeMillis(),
                notificationRequestedAtUtc = System.currentTimeMillis(),
                channelId = detail.channelId,
                skipReasonFa = detail.skipReasonFa.orEmpty(),
                fsiUsed = detail.usedFullScreenIntent,
                fsiDeniedReason = detail.fsiDeniedReason
            )
            refreshReminderHealthReport()
            statusBanner.value = when {
                !detail.delivered ->
                    detail.skipReasonFa.ifBlank { "برای نمایش اعلان، لطفاً مجوز ارسال اعلان را فعال کن." }
                detail.usedFullScreenIntent ->
                    "اعلان آزمایشی با تمام‌صفحه (FSI فعال) و دکمه‌های تعاملی ارسال شد."
                else ->
                    "اعلان آزمایشی ارسال شد اما تمام‌صفحه رد شد: ${detail.fsiDeniedReason.ifBlank { "غیرمجاز" }}"
            }
        }
    }

    fun scheduleRealTestReminder60s() {
        viewModelScope.launch {
            val (_, outcome) = unifiedReminderService.scheduleRealTestReminder60s()
            val fsiAllowed = reminderScheduler.canUseFullScreenIntent()
            refreshReminderHealthReport()
            statusBanner.value = when {
                outcome.securityExceptionOccurred ->
                    "هشدار SecurityException: آزمایش ۶۰ ثانیه با زمان‌بندی تقریبی ثبت شد (${outcome.errorMessageFa})."
                outcome.scheduled && outcome.isExact && fsiAllowed ->
                    "آزمایش واقعی آلارم برای ۶۰ ثانیه دیگر (دقیق در Room و AlarmManager + تمام‌صفحه فعال) تنظیم شد."
                outcome.scheduled && outcome.isExact && !fsiAllowed ->
                    "آزمایش ۶۰ ثانیه به‌صورت دقیق تنظیم شد، اما مجوز تمام‌صفحه روی صفحه قفل غیرفعال است."
                outcome.scheduled ->
                    "آزمایش واقعی آلارم برای ۶۰ ثانیه دیگر (حالت تقریبی به دلیل محدودیت مجوز آلارم دقیق) تنظیم شد."
                else ->
                    outcome.errorMessageFa.ifBlank { "خطا در زمان‌بندی آزمایش واقعی یادآور." }
            }
        }
    }

    fun triggerFullScreenTestAlarm(): Job = viewModelScope.launch {
        val result = unifiedReminderService.triggerFullScreenTestAlarmThroughReceiver()
        refreshReminderHealthReport()
        val dispatch = result.dispatchOutcome
        statusBanner.value = when {
            dispatch == null ->
                "تست آلارم تمام‌صفحه از مسیر ReminderReceiver اجرا شد (پاسخ تلمتری دریافت نشد)."
            !dispatch.delivered ->
                "تست آلارم از ReminderReceiver اجرا شد اما اعلان رد شد: ${dispatch.skipReasonFa}"
            dispatch.usedFullScreenIntent ->
                "تست آلارم تمام‌صفحه از مسیر واقعی ReminderReceiver با موفقیت اجرا و FSI فعال شد."
            else ->
                "تست آلارم از ReminderReceiver اجرا شد اما FSI رد شد: ${dispatch.fsiDeniedReason}"
        }
    }

    fun cleanupTestReminders() {
        viewModelScope.launch {
            val count = unifiedReminderService.cleanupTestReminders()
            refreshReminderHealthReport()
            statusBanner.value = if (count > 0) {
                "${JalaliCalendar.toPersianDigits(count.toString())} یادآور آزمایشی پاک شد."
            } else {
                "یادآور آزمایشی فعالی برای پاک‌سازی وجود نداشت."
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
                reminderScheduler.rescheduleAllPending(updated, prefs.reminderAlertMode, allowMissedCatchUp = true)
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

    private val phase4DiagnosticsFlow = combine(
        pendingVoiceRecoveryFlow,
        isTestingAiConnectionFlow,
        lastAiDiagnosticReportFlow,
        lastModelRoutingInfoFlow,
        combine(reminderHealthReportFlow, pendingPermissionPromptFlow) { health, prompt -> health to prompt }
    ) { recovery, testing, report, routingInfo, healthAndPrompt ->
        listOf<Any?>(recovery, testing, report, routingInfo, healthAndPrompt)
    }

    @Suppress("UNCHECKED_CAST")
    val uiState: StateFlow<MainUiState> = combine(
        coreBundleFlow,
        secondaryBundleFlow,
        transientBundleFlow,
        reminderCapabilitiesFlow,
        agentMetaFlow,
        phase4DiagnosticsFlow
    ) { args ->
        val core = args[0] as CoreDataBundle
        val secondary = args[1] as SecondaryDataBundle
        val transient = args[2] as TransientUiBundle
        val capabilities = args[3] as ReminderCapabilities
        val agentMeta = args[4] as List<Any?>
        val diagMeta = args[5] as List<Any?>
        val healthPair = diagMeta[4] as Pair<ReminderHealthReport, ReminderPermissionPromptState?>

        val subStepMap = core.subSteps.groupBy { it.taskId }
        val userReminders = core.reminders.filter { !it.isTestReminder }
        val remByTask = userReminders.filter { it.taskId != null }.groupBy { it.taskId!! }
        MainUiState(
            userId = userId,
            prefs = core.prefs,
            customLists = core.customLists,
            categories = core.categories,
            tasks = core.tasks,
            subStepsByTask = subStepMap,
            notes = core.notes,
            reminders = userReminders,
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
            totalFocusMinutes = secondary.totalFocusMinutes,
            pendingVoiceRecovery = diagMeta[0] as PendingVoiceRecoveryUiState?,
            isTestingAiConnection = diagMeta[1] as Boolean,
            lastAiDiagnosticReport = diagMeta[2] as ProviderDiagnosticReport?,
            lastModelRoutingInfoFa = diagMeta[3] as String?,
            reminderHealthReport = healthPair.first,
            pendingReminderPermissionPrompt = healthPair.second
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

    fun clearAiError() {
        aiError.value = null
        voiceManager.dismissTtsError()
    }

    internal fun cancelActiveAiAndVoice(clearPendingVoice: Boolean = true): Job? {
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
        if (clearPendingVoice) {
            pendingVoiceRecoveryFlow.value = null
            voiceManager.clearPendingVoiceSession()
        }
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
            pendingVoiceRecoveryFlow.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.ANALYZED
            try {
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = text))
                val prefs = prefsRepo.getSnapshot()
                val outcome = agentCoordinator.handleTextTurn(text, prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                applyAgentOutcome(outcome, prefs, turnEpoch)
            } catch (e: TimeoutCancellationException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = "مهلت پاسخ‌گویی مدل هوشمند تمام شد؛ لطفاً دوباره تلاش کن."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (activeAiJob === coroutineContext[Job]) {
                    activeAiJob = null
                }
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun sendVoiceAudio(audioBytes: ByteArray, mimeType: String = "audio/mp4", sessionId: Long = 0L) {
        if (audioBytes.isEmpty() || isAiThinking.value) return

        val turnEpoch = aiTurnEpoch.get()
        activeAiJob = viewModelScope.launch {
            aiError.value = null
            pendingVoiceRecoveryFlow.value = null
            isAiThinking.value = true
            agentStateFlow.value = AgentExecutionState.VOICE_CAPTURED
            try {
                val prefs = prefsRepo.getSnapshot()
                val (transcript, outcome) = agentCoordinator.handleVoiceTurn(audioBytes, mimeType, prefs)
                if (turnEpoch != aiTurnEpoch.get()) return@launch
                voiceManager.acknowledgeVoiceSessionProcessed(sessionId)
                repo.addChatMessage(ChatMessageEntity(role = "USER", text = transcript))
                applyAgentOutcome(outcome, prefs, turnEpoch)
            } catch (vte: VoiceTurnException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    val draftText = vte.recoveredTranscriptFa?.trim().orEmpty()
                    val hasRecoverableTranscript = draftText.isNotBlank() && draftText != "(صدایی شنیده نشد)"
                    if (hasRecoverableTranscript) {
                        // Automatic single low-budget text retry using extracted transcript before surfacing manual recovery
                        val textRetryOutcome = runCatching {
                            val prefs = prefsRepo.getSnapshot()
                            agentCoordinator.handleTextTurn(draftText, prefs) to prefs
                        }.getOrNull()
                        if (textRetryOutcome != null && turnEpoch == aiTurnEpoch.get()) {
                            val (outcome, prefs) = textRetryOutcome
                            voiceManager.acknowledgeVoiceSessionProcessed(sessionId)
                            repo.addChatMessage(ChatMessageEntity(role = "USER", text = draftText))
                            applyAgentOutcome(
                                outcome.copy(
                                    failoverReasonFa = outcome.failoverReasonFa
                                        ?: "پردازش صوت متوقف شد و با متن استخراج‌شده تکمیل گردید."
                                ),
                                prefs,
                                turnEpoch
                            )
                            return@launch
                        }
                    }

                    agentStateFlow.value = AgentExecutionState.FAILED
                    val msg = vte.message?.takeIf { it.isNotBlank() } ?: toFriendlyAiErrorFa(null)
                    aiError.value = msg
                    if (voiceManager.getPendingVoiceSession() != null) {
                        prefsRepo.updatePendingVoiceSessionFailure(
                            sessionId = sessionId,
                            transcriptDraft = draftText,
                            errorMessageFa = msg,
                            errorCategoryName = vte.errorCategory.name
                        )
                    }
                    pendingVoiceRecoveryFlow.value = PendingVoiceRecoveryUiState(
                        transcriptDraft = draftText,
                        errorMessageFa = msg,
                        errorCategory = vte.errorCategory,
                        audioBytes = audioBytes,
                        mimeType = mimeType,
                        sessionId = sessionId
                    )
                }
            } catch (e: TimeoutCancellationException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    val msg = "مهلت پردازش صوت تمام شد؛ می‌توانی صدا را دوباره بفرستی یا متن را بنویسی."
                    aiError.value = msg
                    if (voiceManager.getPendingVoiceSession() != null) {
                        prefsRepo.updatePendingVoiceSessionFailure(
                            sessionId = sessionId,
                            transcriptDraft = "",
                            errorMessageFa = msg,
                            errorCategoryName = AiErrorCategory.REQUEST_TIMEOUT.name
                        )
                    }
                    pendingVoiceRecoveryFlow.value = PendingVoiceRecoveryUiState(
                        transcriptDraft = "",
                        errorMessageFa = msg,
                        errorCategory = AiErrorCategory.REQUEST_TIMEOUT,
                        audioBytes = audioBytes,
                        mimeType = mimeType,
                        sessionId = sessionId
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    val msg = toFriendlyAiErrorFa(e.localizedMessage)
                    aiError.value = msg
                    if (voiceManager.getPendingVoiceSession() != null) {
                        prefsRepo.updatePendingVoiceSessionFailure(
                            sessionId = sessionId,
                            transcriptDraft = "",
                            errorMessageFa = msg,
                            errorCategoryName = AiErrorCategory.OTHER.name
                        )
                    }
                    pendingVoiceRecoveryFlow.value = PendingVoiceRecoveryUiState(
                        transcriptDraft = "",
                        errorMessageFa = msg,
                        errorCategory = AiErrorCategory.OTHER,
                        audioBytes = audioBytes,
                        mimeType = mimeType,
                        sessionId = sessionId
                    )
                }
            } finally {
                if (activeAiJob === coroutineContext[Job]) {
                    activeAiJob = null
                }
                if (turnEpoch == aiTurnEpoch.get()) {
                    isAiThinking.value = false
                }
            }
        }
    }

    fun retryPendingVoiceAsText(editedTranscript: String) {
        val clean = editedTranscript.trim()
        if (clean.isBlank()) return
        val recovery = pendingVoiceRecoveryFlow.value
        if (recovery != null) {
            voiceManager.acknowledgeVoiceSessionProcessed(recovery.sessionId)
        }
        pendingVoiceRecoveryFlow.value = null
        sendUserMessage(clean)
    }

    fun retryPendingVoiceAudio() {
        val recovery = pendingVoiceRecoveryFlow.value ?: return
        val bytes = recovery.audioBytes ?: return
        pendingVoiceRecoveryFlow.value = null
        sendVoiceAudio(bytes, recovery.mimeType, recovery.sessionId)
    }

    fun dismissPendingVoiceRecovery() {
        val recovery = pendingVoiceRecoveryFlow.value
        if (recovery != null) {
            voiceManager.acknowledgeVoiceSessionProcessed(recovery.sessionId)
        }
        pendingVoiceRecoveryFlow.value = null
        aiError.value = null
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
            } catch (e: TimeoutCancellationException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = "مهلت ثبت برنامه تمام شد؛ لطفاً دوباره تلاش کن."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    agentStateFlow.value = AgentExecutionState.FAILED
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (activeAiJob === coroutineContext[Job]) {
                    activeAiJob = null
                }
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
        agentStateFlow.value = outcome.detailedStatus ?: outcome.state
        proposedPlanFlow.value = outcome.proposedPlan
        clarificationFlow.value = outcome.clarification
        pendingConfirm.value = outcome.pendingDeletion
        lastModelRoutingInfoFlow.value = when {
            !outcome.failoverReasonFa.isNullOrBlank() && outcome.actualResponderModelId.isNotBlank() ->
                "مدل پاسخ‌گو: ${outcome.actualResponderModelId} (${outcome.failoverReasonFa})"
            outcome.actualResponderModelId.isNotBlank() ->
                "مدل پاسخ‌گو: ${outcome.actualResponderModelId}"
            else -> null
        }

        val msgId = repo.addChatMessage(
            ChatMessageEntity(
                role = "ASSISTANT",
                text = outcome.replyFa,
                actionSummary = outcome.actionSummary,
                providerName = outcome.providerName,
                isOfflineFallback = outcome.isOfflineFallback
            )
        )
        refreshReminderHealthReport()

        if (prefs.ttsEnabled && expectedEpoch == aiTurnEpoch.get()) {
            voiceManager.speakPersian(outcome.replyFa, msgId)
        }
    }

    fun confirmPendingAction() {
        val pending = pendingConfirm.value ?: return
        pendingConfirm.value = null
        val capturedEpoch = aiTurnEpoch.get()
        viewModelScope.launch {
            if (sessionClosed.get() || capturedEpoch != aiTurnEpoch.get()) return@launch
            val resultMsg = toolExecutor.confirmAndExecuteDeletion(pending)
            if (sessionClosed.get()) return@launch
            recalculateTodayPlanQuietly(prefsRepo.getSnapshot())
            repo.addChatMessage(
                ChatMessageEntity(
                    role = "ASSISTANT",
                    text = resultMsg,
                    actionSummary = "تأیید کاربر اعمال شد"
                )
            )
            refreshReminderHealthReport()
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

    private val planRebuildMutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun recalculateTodayPlanQuietly(
        overridePrefs: UserPreferences? = null
    ): com.example.planner.DailyPlanBuildResult = planRebuildMutex.withLock {
        repo.rebuildTodayAdaptivePlan(
            plannerEngine = plannerEngine,
            nowUtc = System.currentTimeMillis(),
            overridePrefs = overridePrefs
        )
    }

    fun togglePlanSlot(slot: DailyPlanSlotEntity) {
        viewModelScope.launch {
            val outcome = repo.togglePlanSlotCompleted(slot) ?: return@launch
            applyCompletionReminderChanges(outcome, prefsRepo.getSnapshot().reminderAlertMode)
        }
    }

    fun shiftPlanSlotMinutes(slot: DailyPlanSlotEntity, deltaMinutes: Int) {
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val tId = slot.taskId
            val linkedTask = tId?.let { repo.getTaskById(it) }
            if (linkedTask?.isFixedEvent == true) {
                statusBanner.value = "«${slot.title}» یک رویداد ثابت است و ساعت آن بدون ویرایش مستقیم تغییر نمی‌کند."
                return@launch
            }

            val rawNewStart = slot.startMinuteOfDay + deltaMinutes
            val dayShift = when {
                rawNewStart >= 24 * 60 -> rawNewStart / (24 * 60)
                rawNewStart < 0 -> -(((-rawNewStart) + (24 * 60) - 1) / (24 * 60))
                else -> 0
            }
            val normalizedMinute = ((rawNewStart % (24 * 60)) + (24 * 60)) % (24 * 60)
            val newHour = normalizedMinute / 60
            val newMinute = normalizedMinute % 60

            val slotBaseUtc = JalaliCalendar.jalaliKeyToUtcMillis(
                jalaliDateKey = slot.jalaliDateKey,
                hour24 = 12,
                minute = 0,
                timeZoneId = prefs.timeZoneId
            ) ?: System.currentTimeMillis()
            val newUtc = JalaliCalendar.combineDayOffsetAndTime(
                baseUtcMillis = slotBaseUtc,
                dayOffset = dayShift,
                hour24 = newHour,
                minute = newMinute,
                timeZoneId = prefs.timeZoneId
            )
            val newDateKey = JalaliCalendar.fromUtcMillis(newUtc, prefs.timeZoneId).toKey()

            repo.updatePlanSlot(
                slot.copy(
                    jalaliDateKey = newDateKey,
                    startMinuteOfDay = normalizedMinute,
                    isAdaptiveRescheduled = true
                )
            )
            if (linkedTask != null && tId != null) {
                repo.updateTask(
                    linkedTask.copy(
                        scheduledAtUtc = newUtc,
                        scheduledTimeZoneId = prefs.timeZoneId
                    )
                )
                rescheduleTaskRemindersForNewTime(tId, newUtc, prefs)
            }
            val rawTime = "%02d:%02d".format(newHour, newMinute)
            val label = if (prefs.usePersianDigits) JalaliCalendar.toPersianDigits(rawTime) else rawTime
            statusBanner.value = if (dayShift == 0) {
                "زمان «${slot.title}» به ساعت $label جابه‌جا شد."
            } else {
                val targetDate = JalaliCalendar.fromUtcMillis(newUtc, prefs.timeZoneId).formatShortFa(prefs.usePersianDigits)
                "زمان «${slot.title}» به $targetDate ساعت $label منتقل شد."
            }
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

    private suspend fun applyCompletionReminderChanges(
        outcome: com.example.core.data.repo.TaskCompletionOutcome,
        defaultMode: ReminderAlertMode
    ) {
        outcome.canceledReminderIds.forEach { reminderScheduler.cancelReminder(it) }
        var anySecurityEx = false
        outcome.createdReminders.forEach { nextRem ->
            val mode = runCatching { ReminderAlertMode.valueOf(nextRem.alertMode) }
                .getOrDefault(defaultMode)
            val schedOutcome = reminderScheduler.scheduleReminder(nextRem, mode)
            repo.updateReminderSchedulingStatus(
                reminderId = nextRem.id,
                state = schedOutcome.stateCode,
                scheduledAtUtc = schedOutcome.scheduledForUtc,
                error = schedOutcome.errorMessageFa
            )
            if (!schedOutcome.isExact || schedOutcome.securityExceptionOccurred || schedOutcome.stateCode == "FAILED") {
                prefsRepo.recordReminderSchedulingTelemetry(
                    scheduledAtUtc = System.currentTimeMillis(),
                    isExact = schedOutcome.isExact,
                    errorFa = schedOutcome.errorMessageFa
                )
            }
            if (schedOutcome.securityExceptionOccurred) {
                anySecurityEx = true
            }
        }
        if (anySecurityEx) {
            statusBanner.value = "هشدار SecurityException: یادآور نوبت بعدی در حالت تقریبی تنظیم شد."
        }
    }

    private fun buildMissingPermissionPromptIfNeeded(): ReminderPermissionPromptState? {
        val caps = reminderScheduler.checkCapabilities()
        reminderCapabilitiesFlow.value = caps
        val missingExact = !caps.exactAlarmsAllowed
        val missingFsi = !caps.fullScreenIntentAllowed
        if (!missingExact && !missingFsi) return null

        val summary = when {
            missingExact && missingFsi ->
                "برای زنگ خوردن به‌موقع و نمایش تمام‌صفحه روی صفحه قفل، مجوز «آلارم دقیق» و «نمایش تمام‌صفحه» غیرفعال است. بدون آن‌ها زنگ در حالت تقریبی و بدون تمام‌صفحه اجرا می‌شود."
            missingExact ->
                "مجوز «آلارم دقیق» غیرفعال است. در این حالت یادآور با زمان‌بندی تقریبی ثبت می‌شود و ممکن است در خواب دستگاه با تأخیر زنگ بزند."
            else ->
                "مجوز «نمایش تمام‌صفحه روی صفحه قفل» غیرفعال است. هنگام قفل بودن گوشی به‌جای صفحه آلارم، فقط اعلان معمولی نمایش داده می‌شود."
        }
        val target = if (missingExact) {
            MissingPermissionActionTarget.EXACT_ALARM
        } else {
            MissingPermissionActionTarget.FULL_SCREEN_INTENT
        }
        return ReminderPermissionPromptState(
            missingExactAlarm = missingExact,
            missingFullScreenIntent = missingFsi,
            summaryFa = summary,
            primaryTarget = target
        )
    }

    fun requestSaveTaskWithReminders(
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
        reminderDrafts: List<ReminderDraft>,
        explicitlyRemovedAllReminders: Boolean = false
    ) {
        if (title.isBlank()) return
        val now = System.currentTimeMillis()
        val willScheduleActiveReminder = reminderDrafts.any { it.isActive } || (
            reminderDrafts.isEmpty() &&
                scheduledAtUtc != null &&
                scheduledAtUtc > now + 30_000L &&
                !explicitlyRemovedAllReminders &&
                (existingTask == null || existingTask.scheduledAtUtc == null)
            )
        if (willScheduleActiveReminder) {
            val prompt = buildMissingPermissionPromptIfNeeded()
            if (prompt != null) {
                pendingSaveOperation = PendingSaveOperation.SaveTaskOp(
                    existingTask = existingTask,
                    title = title,
                    description = description,
                    listKey = listKey,
                    category = category,
                    priority = priority,
                    estimatedMinutes = estimatedMinutes,
                    scheduledAtUtc = scheduledAtUtc,
                    isFixedEvent = isFixedEvent,
                    recurrenceRule = recurrenceRule,
                    recurrenceInterval = recurrenceInterval,
                    nextStepHint = nextStepHint,
                    reminderDrafts = reminderDrafts,
                    explicitlyRemovedAllReminders = explicitlyRemovedAllReminders
                )
                pendingPermissionPromptFlow.value = prompt
                return
            }
        }
        saveTaskWithReminders(
            existingTask = existingTask,
            title = title,
            description = description,
            listKey = listKey,
            category = category,
            priority = priority,
            estimatedMinutes = estimatedMinutes,
            scheduledAtUtc = scheduledAtUtc,
            isFixedEvent = isFixedEvent,
            recurrenceRule = recurrenceRule,
            recurrenceInterval = recurrenceInterval,
            nextStepHint = nextStepHint,
            reminderDrafts = reminderDrafts,
            explicitlyRemovedAllReminders = explicitlyRemovedAllReminders
        )
    }

    fun requestSaveReminder(existing: ReminderEntity? = null, draft: ReminderDraft, linkedTaskId: Long?): Boolean {
        if (draft.title.isBlank()) return false
        if (draft.isActive) {
            val prompt = buildMissingPermissionPromptIfNeeded()
            if (prompt != null) {
                pendingSaveOperation = PendingSaveOperation.SaveReminderOp(
                    existing = existing,
                    draft = draft,
                    linkedTaskId = linkedTaskId
                )
                pendingPermissionPromptFlow.value = prompt
                return false
            }
        }
        saveReminder(existing, draft, linkedTaskId)
        return true
    }

    fun onOpenSettingsFromPermissionPrompt() {
        val prompt = pendingPermissionPromptFlow.value ?: buildMissingPermissionPromptIfNeeded()
        pendingPermissionPromptFlow.value = null
        when (prompt?.primaryTarget) {
            MissingPermissionActionTarget.EXACT_ALARM -> openExactAlarmSettings()
            MissingPermissionActionTarget.FULL_SCREEN_INTENT -> openFullScreenIntentSettings()
            null -> openExactAlarmSettings()
        }
    }

    fun onContinueWithPermissionWarning(): Job = viewModelScope.launch {
        val op = pendingSaveOperation
        pendingSaveOperation = null
        pendingPermissionPromptFlow.value = null
        if (op != null) {
            executePendingSaveOpSuspend(op)
        }
    }

    fun onDismissPermissionPrompt() {
        pendingSaveOperation = null
        pendingPermissionPromptFlow.value = null
    }

    fun onAppResumedForReminderPermissions(previousCaps: ReminderCapabilities): Job = viewModelScope.launch {
        refreshClockTick()
        refreshDeviceTimeZoneIfNeeded()
        val nowCaps = reminderScheduler.checkCapabilities()
        reminderCapabilitiesFlow.value = nowCaps

        val op = pendingSaveOperation
        if (op != null) {
            pendingSaveOperation = null
            pendingPermissionPromptFlow.value = null
            executePendingSaveOpSuspend(op)
        }

        val permissionsChanged =
            (!previousCaps.postNotificationsGranted && nowCaps.postNotificationsGranted) ||
                (!previousCaps.exactAlarmsAllowed && nowCaps.exactAlarmsAllowed) ||
                (!previousCaps.fullScreenIntentAllowed && nowCaps.fullScreenIntentAllowed) ||
                (!previousCaps.batteryOptimizationIgnored && nowCaps.batteryOptimizationIgnored)
        val hasInexactToUpgrade = nowCaps.exactAlarmsAllowed &&
            repo.getPendingReminders().any { it.isActive && !it.isTestReminder && it.schedulingState == "SCHEDULED_INEXACT" }

        if (permissionsChanged || hasInexactToUpgrade) {
            ReminderReconciler.reconcileAll(
                context = context,
                deliverMissedNotifications = true,
                targetOwnerId = userId,
                enableCloudSync = firestoreSync != null
            )
        }
        refreshReminderHealthReport()
    }

    private suspend fun executePendingSaveOpSuspend(op: PendingSaveOperation) {
        when (op) {
            is PendingSaveOperation.SaveTaskOp -> {
                executeSaveTaskWithRemindersSuspend(
                    existingTask = op.existingTask,
                    title = op.title,
                    description = op.description,
                    listKey = op.listKey,
                    category = op.category,
                    priority = op.priority,
                    estimatedMinutes = op.estimatedMinutes,
                    scheduledAtUtc = op.scheduledAtUtc,
                    isFixedEvent = op.isFixedEvent,
                    recurrenceRule = op.recurrenceRule,
                    recurrenceInterval = op.recurrenceInterval,
                    nextStepHint = op.nextStepHint,
                    reminderDrafts = op.reminderDrafts,
                    explicitlyRemovedAllReminders = op.explicitlyRemovedAllReminders
                )
            }
            is PendingSaveOperation.SaveReminderOp -> {
                val msg = unifiedReminderService.saveReminder(op.existing, op.draft, op.linkedTaskId)
                refreshReminderHealthReport()
                statusBanner.value = msg
            }
        }
    }

    private suspend fun executeSaveTaskWithRemindersSuspend(
        existingTask: TaskEntity?,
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
        reminderDrafts: List<ReminderDraft>,
        explicitlyRemovedAllReminders: Boolean
    ) {
        val cleanTitle = title.trim()
        val (outcome, schedOutcomes) = unifiedReminderService.saveTaskWithRemindersDetailed(
            existingTask = existingTask,
            title = cleanTitle,
            description = description,
            listKey = listKey,
            category = category,
            priority = priority,
            estimatedMinutes = estimatedMinutes,
            scheduledAtUtc = scheduledAtUtc,
            isFixedEvent = isFixedEvent,
            recurrenceRule = recurrenceRule,
            recurrenceInterval = recurrenceInterval,
            nextStepHint = nextStepHint,
            reminderDrafts = reminderDrafts,
            explicitlyRemovedAllReminders = explicitlyRemovedAllReminders
        )
        refreshReminderHealthReport()
        val hasSecurityEx = schedOutcomes.any { it.securityExceptionOccurred }
        val hasInexact = schedOutcomes.any { !it.isExact }
        val fsiMissing = schedOutcomes.any { it.scheduled } && !reminderScheduler.canUseFullScreenIntent()
        statusBanner.value = when {
            hasSecurityEx ->
                "هشدار SecurityException: کار «$cleanTitle» ثبت شد اما زنگ در حالت تقریبی تنظیم شد."
            hasInexact ->
                "هشدار: کار «$cleanTitle» ذخیره شد اما به دلیل نبود مجوز آلارم دقیق، یادآور به‌صورت تقریبی ثبت شد."
            fsiMissing ->
                "هشدار: کار «$cleanTitle» ذخیره شد اما مجوز نمایش تمام‌صفحه روی صفحه قفل غیرفعال است."
            outcome.isNewTask -> "کار «$cleanTitle» ثبت شد."
            else -> "تغییرات «$cleanTitle» ذخیره شد."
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
        reminderDrafts: List<ReminderDraft>,
        explicitlyRemovedAllReminders: Boolean = false
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            executeSaveTaskWithRemindersSuspend(
                existingTask = existingTask,
                title = title,
                description = description,
                listKey = listKey,
                category = category,
                priority = priority,
                estimatedMinutes = estimatedMinutes,
                scheduledAtUtc = scheduledAtUtc,
                isFixedEvent = isFixedEvent,
                recurrenceRule = recurrenceRule,
                recurrenceInterval = recurrenceInterval,
                nextStepHint = nextStepHint,
                reminderDrafts = reminderDrafts,
                explicitlyRemovedAllReminders = explicitlyRemovedAllReminders
            )
        }
    }

    fun saveReminder(existing: ReminderEntity? = null, draft: ReminderDraft, linkedTaskId: Long?): Job {
        if (draft.title.isBlank()) return viewModelScope.launch {}
        return viewModelScope.launch {
            val msg = unifiedReminderService.saveReminder(existing, draft, linkedTaskId)
            refreshReminderHealthReport()
            statusBanner.value = msg
        }
    }

    fun toggleReminderActive(reminder: ReminderEntity) {
        viewModelScope.launch {
            val msg = unifiedReminderService.toggleReminderActive(reminder)
            refreshReminderHealthReport()
            if (msg != null) {
                statusBanner.value = msg
            }
        }
    }

    fun toggleTaskDone(task: TaskEntity) {
        viewModelScope.launch {
            val defaultMode = prefsRepo.getSnapshot().reminderAlertMode
            if (task.status == TaskStatus.DONE.name) {
                val reactivated = repo.reopenTaskById(task)
                var securityExOccurred = false
                reactivated.forEach { rem ->
                    val mode = runCatching { ReminderAlertMode.valueOf(rem.alertMode) }
                        .getOrDefault(defaultMode)
                    val schedOutcome = reminderScheduler.scheduleReminder(rem, mode)
                    repo.updateReminderSchedulingStatus(
                        reminderId = rem.id,
                        state = schedOutcome.stateCode,
                        scheduledAtUtc = schedOutcome.scheduledForUtc,
                        error = schedOutcome.errorMessageFa
                    )
                    if (!schedOutcome.isExact || schedOutcome.securityExceptionOccurred || schedOutcome.stateCode == "FAILED") {
                        prefsRepo.recordReminderSchedulingTelemetry(
                            scheduledAtUtc = System.currentTimeMillis(),
                            isExact = schedOutcome.isExact,
                            errorFa = schedOutcome.errorMessageFa
                        )
                    }
                    if (schedOutcome.securityExceptionOccurred) securityExOccurred = true
                }
                if (securityExOccurred) {
                    statusBanner.value = "هشدار SecurityException: یادآور کار بازگشایی‌شده در حالت تقریبی تنظیم شد."
                }
                refreshReminderHealthReport()
            } else {
                val outcome = repo.completeTaskByIdDetailed(task.id)
                if (outcome != null) {
                    applyCompletionReminderChanges(outcome, defaultMode)
                    if (outcome.nextRecurringTask != null && statusBanner.value == null) {
                        statusBanner.value = "آفرین! نوبت بعدی «${task.title}» برای دوره آینده ثبت شد."
                    }
                    refreshReminderHealthReport()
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
        unifiedReminderService.rescheduleTaskRemindersForNewTime(taskId, newTaskUtc, prefs)
        refreshReminderHealthReport()
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch {
            repo.getRemindersForTask(taskId).forEach { reminderScheduler.cancelReminder(it.id) }
            repo.deleteTaskById(taskId)
            refreshReminderHealthReport()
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
            } catch (e: TimeoutCancellationException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = "مهلت پاسخ‌گویی مدل هوشمند تمام شد؛ لطفاً دوباره تلاش کن."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (activeAiJob === coroutineContext[Job]) {
                    activeAiJob = null
                }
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
            } catch (e: TimeoutCancellationException) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = "مهلت خلاصه‌سازی تمام شد؛ لطفاً دوباره تلاش کن."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turnEpoch == aiTurnEpoch.get()) {
                    aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
                }
            } finally {
                if (activeAiJob === coroutineContext[Job]) {
                    activeAiJob = null
                }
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
            val safeMins = minutes.coerceIn(1, 240)
            val updated = unifiedReminderService.snoozeReminder(reminderId, safeMins)
            if (updated != null) {
                context.sendBroadcast(
                    Intent(context, ReminderReceiver::class.java).apply {
                        action = ReminderConstants.ACTION_DISMISS
                        putExtra(ReminderConstants.EXTRA_REMINDER_ID, reminderId)
                        if (userId.isNotBlank()) putExtra(ReminderConstants.EXTRA_OWNER_ID, userId)
                    }
                )
                ReminderAlarmBus.emitDismissed(reminderId)
                refreshReminderHealthReport()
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
                        val schedOutcome = reminderScheduler.scheduleReminder(nextRem, mode)
                        repo.updateReminderSchedulingStatus(
                            reminderId = nextRem.id,
                            state = schedOutcome.stateCode,
                            scheduledAtUtc = schedOutcome.scheduledForUtc,
                            error = schedOutcome.errorMessageFa
                        )
                        if (!schedOutcome.isExact || schedOutcome.securityExceptionOccurred || schedOutcome.stateCode == "FAILED") {
                            prefsRepo.recordReminderSchedulingTelemetry(
                                scheduledAtUtc = System.currentTimeMillis(),
                                isExact = schedOutcome.isExact,
                                errorFa = schedOutcome.errorMessageFa
                            )
                        }
                        statusBanner.value = if (schedOutcome.securityExceptionOccurred || !schedOutcome.isExact) {
                            "این نوبت انجام شد؛ اما یادآور دوره بعدی در حالت تقریبی تنظیم شد."
                        } else {
                            "این نوبت انجام شد و یادآور تکرارشونده برای دوره بعدی تنظیم شد."
                        }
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
                refreshReminderHealthReport()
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
            unifiedReminderService.deleteReminder(reminderId)
            refreshReminderHealthReport()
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

    fun setAutoFailoverEnabled(enabled: Boolean) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                prefsRepo.updateAutoFailoverEnabled(enabled)
            }
        }
    }

    suspend fun selectActiveProviderChecked(providerId: AiProviderId): Result<Unit> {
        val res = prefsRepo.updateActiveProviderIfReady(providerId)
        if (res.isSuccess) {
            optimisticActiveProvider.value = providerId
            prefsRepo.preferencesFlow.first { it.activeProvider == providerId }
            if (optimisticActiveProvider.value == providerId) {
                optimisticActiveProvider.value = null
            }
        } else {
            optimisticActiveProvider.value = null
            statusBanner.value = res.exceptionOrNull()?.message
                ?: "تنظیمات ارائه‌دهنده «${providerId.displayNameFa}» کامل نیست."
        }
        return res
    }

    fun setActiveProviderImmediate(providerId: AiProviderId) {
        viewModelScope.launch {
            selectActiveProviderChecked(providerId)
        }
    }

    suspend fun fetchProviderModels(
        providerId: AiProviderId,
        baseUrl: String,
        apiKey: String
    ): Result<List<String>> = AiModelFetcher.fetchModels(providerId, baseUrl, apiKey)

    private fun isDeviceNetworkOnline(providerId: AiProviderId, prefs: UserPreferences): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (hasInternet) return true
        if (providerId == AiProviderId.LOCAL_OLLAMA) {
            val url = prefs.localOllamaUrl.lowercase()
            val isLoopback = url.contains("127.0.0.1") || url.contains("localhost") || url.contains("10.0.2.2")
            val hasLocalTransport = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            return isLoopback || hasLocalTransport
        }
        return false
    }

    suspend fun testAiProviderConnection(
        providerId: AiProviderId,
        candidatePrefs: UserPreferences? = null
    ): ProviderDiagnosticReport {
        isTestingAiConnectionFlow.value = true
        return try {
            val basePrefs = candidatePrefs ?: prefsRepo.getSnapshot()
            val online = isDeviceNetworkOnline(providerId, basePrefs)
            val report = AiProviderConnectionTester.runDiagnosticTest(
                providerId = providerId,
                prefs = basePrefs,
                isNetworkOnline = online,
                ignoreDisabledToggle = true,
                customProviderInvoker = { req ->
                    aiRouter.invokeSingleProviderForDiagnostics(providerId, req, basePrefs)
                }
            )
            lastAiDiagnosticReportFlow.value = report
            if (report.overallStatus.isHealthy && report.actualResponderModelId != null) {
                prefsRepo.recordLastKnownWorkingAiConfig(providerId, report.actualResponderModelId)
            }
            report
        } finally {
            isTestingAiConnectionFlow.value = false
        }
    }

    fun restoreLastWorkingAiConfig() {
        viewModelScope.launch {
            val res = prefsRepo.restoreLastKnownWorkingAiConfig()
            res.onSuccess { restored ->
                statusBanner.value = "تنظیمات سالم قبلی (${restored.providerId.displayNameFa} / ${restored.modelId}) بازیابی شد."
            }.onFailure { err ->
                statusBanner.value = err.message ?: "بازیابی تنظیمات قبلی ناموفق بود."
            }
        }
    }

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
            refreshReminderHealthReport()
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
                reminderScheduler.rescheduleAllPending(
                    reminders = reanchored,
                    defaultAlertMode = prefsRepo.getSnapshot().reminderAlertMode,
                    allowMissedCatchUp = true
                )
            }
            refreshReminderHealthReport()
            statusBanner.value = "تنظیمات زمان‌بندی و منطقه زمانی ذخیره شد."
        }
    }

    fun setTtsEnabledImmediate(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateTtsEnabledOnly(enabled)
            statusBanner.value = if (enabled) {
                "خواندن خودکار پاسخ‌ها فعال و ذخیره شد."
            } else {
                "خواندن خودکار پاسخ‌ها غیرفعال و ذخیره شد."
            }
        }
    }

    suspend fun saveAiProviderSettingsChecked(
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
        ollamaModel: String,
        clearGeminiDirectKey: Boolean = false,
        clearOpenRouterKey: Boolean = false,
        clearNvidiaKey: Boolean = false
    ): Result<Unit> {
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
            localOllamaModelId = ollamaModel,
            clearGeminiDirectKey = clearGeminiDirectKey,
            clearOpenRouterKey = clearOpenRouterKey,
            clearNvidiaKey = clearNvidiaKey
        )
        statusBanner.value = if (res.isSuccess) {
            "تنظیمات هوش مصنوعی با امنیت ذخیره شد."
        } else {
            res.exceptionOrNull()?.message ?: "خطا در ذخیره‌سازی امن کلیدهای هوش مصنوعی."
        }
        return res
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
        ollamaModel: String,
        clearGeminiDirectKey: Boolean = false,
        clearOpenRouterKey: Boolean = false,
        clearNvidiaKey: Boolean = false
    ) {
        viewModelScope.launch {
            saveAiProviderSettingsChecked(
                activeProvider, autoFailover,
                geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                firebaseEnabled, firebaseModel,
                openRouterEnabled, openRouterKey, openRouterModel,
                nvidiaEnabled, nvidiaKey, nvidiaModel,
                ollamaEnabled, ollamaUrl, ollamaModel,
                clearGeminiDirectKey = clearGeminiDirectKey,
                clearOpenRouterKey = clearOpenRouterKey,
                clearNvidiaKey = clearNvidiaKey
            )
        }
    }

    suspend fun teardownSessionForSignOut() {
        sessionClosed.set(true)
        pendingConfirm.value = null
        val prevJob = cancelActiveAiAndVoice(clearPendingVoice = true)
        prevJob?.cancelAndJoin()
        voiceManager.clearPendingVoiceSession()
        CloudSyncWorker.cancelForOwner(context, userId)
        com.example.widgets.TodayTasksWidgetProvider.setActiveOwnerId(context, "")
        com.example.widgets.TodayTasksWidgetProvider.requestRefresh(context)
        runCatching {
            repo.getAllRemindersOnce().forEach { rem ->
                reminderScheduler.cancelReminder(rem.id, userId)
            }
        }
        repo.close()
        prefsRepo.clearInMemorySecrets()
    }

    override fun onCleared() {
        sessionClosed.set(true)
        super.onCleared()
        cancelActiveAiAndVoice(clearPendingVoice = false)
        CloudSyncWorker.cancelForOwner(context, userId)
        repo.close()
        prefsRepo.clearInMemorySecrets()
        voiceManager.release(preservePendingSession = true)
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
