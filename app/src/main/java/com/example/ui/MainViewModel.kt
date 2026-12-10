package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.ai.AiModelFetcher
import com.example.core.ai.AiProviderRouter
import com.example.core.ai.AssistantToolExecutor
import com.example.core.ai.PendingConfirmationAction
import com.example.core.ai.toFriendlyAiErrorFa
import com.example.core.data.db.ActivityLogEntity
import com.example.core.data.db.AiUsageLogEntity
import com.example.core.data.db.AppDatabase
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.db.DailyPlanSlotEntity
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.MemoryFactEntity
import com.example.core.data.db.NoteEntity
import com.example.core.data.db.RecurrenceRule
import com.example.core.data.db.ReminderEntity
import com.example.core.data.db.SubStepEntity
import com.example.core.data.db.TaskEntity
import com.example.core.data.db.TaskListType
import com.example.core.data.db.TaskPriority
import com.example.core.data.db.TaskStatus
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.prefs.UserPreferencesRepository
import com.example.core.data.remote.FirestoreSyncRepository
import com.example.core.data.remote.toFriendlyFirestoreMessageFa
import com.example.core.data.repo.ZehnYarRepository
import com.example.core.time.JalaliCalendar
import com.example.planner.AdaptivePlannerEngine
import com.example.reminders.ReminderScheduler
import com.example.voice.OfflineModelDownloadState
import com.example.voice.PersianVoiceManager
import com.example.voice.TtsPlaybackState
import com.example.voice.VoiceUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val userId: String = "",
    val prefs: UserPreferences = UserPreferences(),
    val tasks: List<TaskEntity> = emptyList(),
    val subStepsByTask: Map<Long, List<SubStepEntity>> = emptyMap(),
    val notes: List<NoteEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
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
    val statusBannerFa: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    appContext: Context,
    private val userId: String,
    enableCloudSync: Boolean = true
) : ViewModel() {

    private val context = appContext.applicationContext
    private val db = AppDatabase.getInstance(context)
    val prefsRepo = UserPreferencesRepository(context)
    private val firestoreSync: FirestoreSyncRepository? =
        if (enableCloudSync && userId.isNotBlank()) FirestoreSyncRepository(context) else null
    val repo = ZehnYarRepository(db, prefsRepo, firestoreSync)
    private val reminderScheduler = ReminderScheduler(context)
    private val plannerEngine = AdaptivePlannerEngine()
    private val toolExecutor = AssistantToolExecutor(repo, reminderScheduler, plannerEngine)
    private val aiRouter = AiProviderRouter(context, repo)
    val voiceManager = PersianVoiceManager(context, aiRouter)

    private val isAiThinking = MutableStateFlow(false)
    private val aiError = MutableStateFlow<String?>(null)
    private val cloudSyncError = MutableStateFlow<String?>(null)
    private val pendingConfirm = MutableStateFlow<PendingConfirmationAction?>(null)
    private val statusBanner = MutableStateFlow<String?>(null)

    init {
        if (firestoreSync != null && userId.isNotBlank()) {
            viewModelScope.launch {
                firestoreSync.observeUserTasks(userId)
                    .catch { e ->
                        if (e is CancellationException) throw e
                        cloudSyncError.value = toFriendlyFirestoreMessageFa(e)
                    }
                    .collect { cloudTasks ->
                        cloudSyncError.value = null
                        repo.applyCloudTasksSnapshot(cloudTasks)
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

    private val todayPlanFlow = prefsRepo.preferencesFlow.flatMapLatest { prefs ->
        val dateKey = JalaliCalendar.fromUtcMillis(System.currentTimeMillis(), prefs.timeZoneId).toKey()
        repo.observePlanForDate(dateKey)
    }

    private data class CoreDataBundle(
        val prefs: UserPreferences,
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

    private val coreBundleFlow = combine(
        prefsRepo.preferencesFlow,
        repo.allTasks,
        repo.allSubSteps,
        repo.allNotes,
        repo.allReminders
    ) { prefs, tasks, steps, notes, rems ->
        CoreDataBundle(prefs, tasks, steps, notes, rems)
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

    val uiState: StateFlow<MainUiState> = combine(
        coreBundleFlow,
        secondaryBundleFlow,
        transientBundleFlow
    ) { core, secondary, transient ->
        MainUiState(
            userId = userId,
            prefs = core.prefs,
            tasks = core.tasks,
            subStepsByTask = core.subSteps.groupBy { it.taskId },
            notes = core.notes,
            reminders = core.reminders,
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
            statusBannerFa = transient.banner
        )
    }.stateIn(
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
            try {
                repo.addChatMessage(
                    ChatMessageEntity(
                        role = "USER",
                        text = text
                    )
                )
                val prefs = prefsRepo.getSnapshot()
                val routed = aiRouter.sendTurn(text, prefs)
                handleStructuredAiResponse(routed.result, routed.failoverNotesFa, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
            try {
                val prefs = prefsRepo.getSnapshot()
                val routed = aiRouter.sendVoiceTurn(audioBytes, mimeType, prefs)
                val transcript = routed.result.structured.transcribedUserTextFa
                    ?.takeIf { it.isNotBlank() }
                    ?: "پیام صوتی ارسال‌شده"

                repo.addChatMessage(
                    ChatMessageEntity(
                        role = "USER",
                        text = transcript
                    )
                )
                handleStructuredAiResponse(routed.result, routed.failoverNotesFa, prefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aiError.value = toFriendlyAiErrorFa(e.localizedMessage)
            } finally {
                isAiThinking.value = false
            }
        }
    }

    private suspend fun handleStructuredAiResponse(
        result: com.example.core.ai.AiProviderResult.Success,
        failoverNotesFa: String?,
        prefs: UserPreferences
    ) {
        val structured = result.structured
        val execReport = toolExecutor.executeTools(structured.toolCalls, prefs)
        pendingConfirm.value = execReport.pendingConfirmation

        val fullReply = buildString {
            append(structured.assistantReplyFa)
            if (execReport.dynamicFindingsFa.isNotEmpty()) {
                append("\n\n")
                append(execReport.dynamicFindingsFa.joinToString("\n"))
            }
            if (!structured.followUpQuestionFa.isNullOrBlank()) {
                append("\n\n")
                append(structured.followUpQuestionFa)
            }
            if (!failoverNotesFa.isNullOrBlank()) {
                append("\n\n")
                append("($failoverNotesFa)")
            }
        }

        val actionSummary = execReport.executedSummariesFa.joinToString(" • ")

        val msgId = repo.addChatMessage(
            ChatMessageEntity(
                role = "ASSISTANT",
                text = fullReply,
                actionSummary = actionSummary,
                providerName = "${result.providerId.displayNameFa} (${result.modelId})",
                isOfflineFallback = result.providerId == AiProviderId.OFFLINE_NLP
            )
        )

        if (prefs.ttsEnabled) {
            voiceManager.speakPersian(structured.assistantReplyFa, msgId)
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
            val active = repo.getActiveTasksOnce()
            val result = plannerEngine.buildAdaptivePlan(active, prefs)
            repo.replacePlanForDate(result.jalaliDateKey, result.slots)
            val msg = buildString {
                append("برنامه امروز متناسب با سطح انرژی «${prefs.currentEnergyLevel.labelFa}» به‌روزرسانی شد.")
                if (result.unscheduledOverflowCount > 0) {
                    append(" (${JalaliCalendar.toPersianDigits(result.unscheduledOverflowCount.toString())} کار برای جلوگیری از فشار زیاد به بعد موکول شد)")
                }
            }
            statusBanner.value = msg
        }
    }

    fun togglePlanSlot(slot: DailyPlanSlotEntity) {
        viewModelScope.launch {
            repo.togglePlanSlotCompleted(slot)
        }
    }

    fun addQuickTask(
        title: String,
        listType: TaskListType,
        priority: TaskPriority,
        estimatedMinutes: Int?,
        dayOffset: Int?,
        hour24: Int?,
        minute: Int?,
        isFixedEvent: Boolean,
        category: String,
        recurrenceRule: RecurrenceRule = RecurrenceRule.NONE
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val prefs = prefsRepo.getSnapshot()
            val now = System.currentTimeMillis()
            val scheduledUtc = if (dayOffset != null || hour24 != null) {
                JalaliCalendar.combineDayOffsetAndTime(
                    baseUtcMillis = now,
                    dayOffset = dayOffset ?: 0,
                    hour24 = hour24 ?: 9,
                    minute = minute ?: 0,
                    timeZoneId = prefs.timeZoneId
                )
            } else null

            val taskId = repo.createTask(
                TaskEntity(
                    title = title.trim(),
                    listType = listType.name,
                    priority = priority.name,
                    status = TaskStatus.TODO.name,
                    scheduledAtUtc = scheduledUtc,
                    estimatedMinutes = estimatedMinutes,
                    isFixedEvent = isFixedEvent && scheduledUtc != null,
                    category = category.ifBlank { "عمومی" },
                    recurrenceRule = recurrenceRule.name
                )
            )
            if (scheduledUtc != null && scheduledUtc > now + 30_000L) {
                val leadMs = prefs.reminderLeadMinutes.coerceIn(0, 120) * 60_000L
                val leadCandidate = scheduledUtc - leadMs
                val triggerUtc = if (leadCandidate > now + 60_000L) leadCandidate else scheduledUtc
                val remId = repo.createReminder(
                    ReminderEntity(
                        taskId = taskId,
                        title = "یادآوری: ${title.trim()}",
                        message = prefs.customReminderMessage,
                        triggerAtUtc = triggerUtc,
                        repeatRule = recurrenceRule.name,
                        isImportant = priority == TaskPriority.URGENT || priority == TaskPriority.HIGH
                    )
                )
                reminderScheduler.ensureNotificationChannel(prefs.reminderAlertMode)
                repo.getReminderById(remId)?.let { reminderScheduler.scheduleReminder(it, prefs.reminderAlertMode) }
            }
            statusBanner.value = "کار «${title.trim()}» ثبت شد."
        }
    }

    fun toggleTaskDone(task: TaskEntity) {
        viewModelScope.launch { repo.toggleTaskDone(task) }
    }

    fun moveTaskBetweenLists(task: TaskEntity) {
        val targetList = if (task.listType == TaskListType.PRIMARY_FOCUS.name) {
            TaskListType.BACKLOG_LIFE.name
        } else {
            TaskListType.PRIMARY_FOCUS.name
        }
        viewModelScope.launch {
            repo.updateTask(task.copy(listType = targetList))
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
                    status = TaskStatus.TODO.name
                )
            )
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
                    repo.updateTask(t.copy(scheduledAtUtc = tomorrowMorning, status = TaskStatus.TODO.name))
                }
            }
            regenerateDailyPlan()
            statusBanner.value = "کارهای معوقه منعطف به فردا منتقل شدند."
        }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch { repo.deleteTaskById(taskId) }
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
            try {
                val prefs = prefsRepo.getSnapshot()
                val routed = aiRouter.sendTurn(
                    "این یادداشت را در یک تا دو جمله کوتاه و کاربردی فارسی خلاصه کن:\n${note.content}",
                    prefs
                )
                repo.updateNote(note.copy(summary = routed.result.structured.assistantReplyFa))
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

    fun addManualReminder(title: String, minutesFromNow: Int) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val triggerUtc = System.currentTimeMillis() + minutesFromNow.coerceAtLeast(1) * 60_000L
            val id = repo.createReminder(
                ReminderEntity(
                    title = title.trim(),
                    triggerAtUtc = triggerUtc,
                    isImportant = true
                )
            )
            repo.getReminderById(id)?.let { reminderScheduler.scheduleReminder(it) }
            statusBanner.value = "یادآوری تنظیم شد."
        }
    }

    fun snoozeReminder15m(reminder: ReminderEntity) {
        viewModelScope.launch {
            val updated = reminder.copy(
                triggerAtUtc = System.currentTimeMillis() + 15 * 60_000L,
                snoozeCount = reminder.snoozeCount + 1,
                isActive = true,
                isFired = false
            )
            repo.updateReminder(updated)
            reminderScheduler.scheduleReminder(updated)
            statusBanner.value = "یادآوری ۱۵ دقیقه به تعویق افتاد."
        }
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
        viewModelScope.launch { repo.clearChatHistory() }
    }

    fun updateDualListNames(l1Title: String, l1Sub: String, l2Title: String, l2Sub: String) {
        viewModelScope.launch {
            prefsRepo.updateDualListNames(l1Title, l1Sub, l2Title, l2Sub)
            statusBanner.value = "نام فهرست‌ها به‌روزرسانی شد."
        }
    }

    fun setPreferOfflineDictation(preferOffline: Boolean) {
        viewModelScope.launch {
            prefsRepo.updatePreferOfflineDictation(preferOffline)
        }
    }

    fun setActiveProviderImmediate(providerId: AiProviderId) {
        viewModelScope.launch {
            prefsRepo.updateActiveProviderImmediate(providerId)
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
        ttsEnabled: Boolean
    ) {
        viewModelScope.launch {
            prefsRepo.updateScheduleSettings(
                timeZoneId, workStart, workEnd, maxFocusMin, breakMin, persianDigits, ttsEnabled
            )
            statusBanner.value = "تنظیمات زمان‌بندی ذخیره شد."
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
