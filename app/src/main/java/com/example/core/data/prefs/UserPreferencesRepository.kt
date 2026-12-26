package com.example.core.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.core.ai.AiEndpointValidator
import com.example.core.ai.AiModelCapabilityRegistry
import com.example.core.data.db.EnergyLevel
import com.example.core.data.db.TaskPriority
import com.example.core.security.KeyVaultEncryptionException
import com.example.core.security.SecureKeyVault
import com.example.core.time.JalaliCalendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class AiProviderId(val displayNameFa: String, val isFreeTierBuiltIn: Boolean) {
    GEMINI_DIRECT("جمینای مستقیم (کلید شخصی کاربر)", false),
    FIREBASE_GEMINI("جمینای داخلی اپ (بدون کلید)", true),
    OPENROUTER("OpenRouter (مدل‌های دلخواه)", false),
    NVIDIA_NIM("NVIDIA NIM (سهمیه رایگان)", false),
    LOCAL_OLLAMA("هوش مصنوعی محلی (Ollama / GGUF)", true),
    OFFLINE_NLP("پردازشگر آفلاین فارسی", true)
}

enum class ReminderAlertMode(val labelFa: String, val descFa: String) {
    SOUND_AND_VIBRATE("صدا و لرزش (کامل)", "اعلان استاندارد با زنگ و ویبره"),
    VIBRATE_ONLY("فقط لرزش (ملایم)", "بدون صدا، مناسب محیط کار یا کتابخانه"),
    SILENT_BANNER("اعلان بی‌صدا (آرام)", "فقط نمایش نوتیفیکیشن بدون صدا و لرزش"),
    PERSISTENT_URGENT("هشدار فوری و پیگیر", "هشدار زنگ‌دار پرتکرار برای کارهای حیاتی")
}

data class LastKnownWorkingAiConfig(
    val providerId: AiProviderId,
    val modelId: String,
    val verifiedAtUtc: Long
)

data class ProviderReadiness(
    val providerId: AiProviderId,
    val isEnabled: Boolean,
    val isReady: Boolean,
    val supportsAudioInput: Boolean,
    val reasonFa: String
)

data class AiConfigValidationResult(
    val isReady: Boolean,
    val activeProviderReady: Boolean,
    val issuesFa: List<String>,
    val providerStatuses: Map<AiProviderId, ProviderReadiness>
)

data class PendingVoiceSessionMetadata(
    val sessionId: Long,
    val filePath: String,
    val mimeType: String,
    val durationMs: Long,
    val operationKey: String,
    val createdAtUtc: Long,
    val transcriptDraft: String = "",
    val errorMessageFa: String = "",
    val errorCategoryName: String = "NONE"
)

data class UserPreferences(
    val language: String = "fa",
    val autoSyncDeviceTimeZone: Boolean = true,
    val timeZoneId: String = JalaliCalendar.deviceZoneId(),
    val usePersianDigits: Boolean = true,
    val fontScale: Float = 1.0f,
    val listOneTitle: String = "فهرست امروز و تمرکز",
    val listOneSubtitle: String = "کارهای فوری، قرارها و اقدام بعدی",
    val listTwoTitle: String = "فهرست کارهای بعدی و زندگی",
    val listTwoSubtitle: String = "برنامه‌های آتی، خریدها و ایده‌های قابل اجرا",
    val heroGreetingTitle: String = "ذهن‌یار کنار توست",
    val heroGreetingSubtitle: String = "فقط قدم بعدی مهم است؛ بقیه افکار را به من بسپار.",
    val customReminderMessage: String = "وقت انجام این کار است — فقط قدم اول را بردار.",
    val workStartHour: Int = 8,
    val workEndHour: Int = 21,
    val maxDailyFocusMinutes: Int = 240,
    val preferredBreakMinutes: Int = 15,
    val currentEnergyLevel: EnergyLevel = EnergyLevel.MEDIUM,
    val quietHoursEnabled: Boolean = true,
    val quietHoursStart: Int = 23,
    val quietHoursEnd: Int = 7,
    val maxRemindersPerHour: Int = 3,
    val reminderAlertMode: ReminderAlertMode = ReminderAlertMode.SOUND_AND_VIBRATE,
    val reminderLeadMinutes: Int = 0,
    val defaultTaskPriority: TaskPriority = TaskPriority.MEDIUM,
    val prioritizeUrgentFirst: Boolean = true,
    val priorityUrgentLabel: String = "فوری",
    val priorityHighLabel: String = "بالا",
    val priorityMediumLabel: String = "متوسط",
    val priorityLowLabel: String = "عادی",
    val ttsEnabled: Boolean = false,
    val preferOfflineDictation: Boolean = false,
    // AI Provider Settings (API keys loaded decrypted from Android Keystore vault)
    val activeProvider: AiProviderId = AiProviderId.FIREBASE_GEMINI,
    val autoFailoverEnabled: Boolean = true,
    val geminiDirectEnabled: Boolean = false,
    val geminiDirectApiKey: String = "",
    val geminiDirectModelId: String = "gemini-2.5-flash",
    val firebaseGeminiEnabled: Boolean = true,
    val firebaseModelId: String = "gemini-4-hydrogen",
    val openRouterEnabled: Boolean = false,
    val openRouterApiKey: String = "",
    val openRouterModelId: String = "google/gemma-3-27b-it:free",
    val nvidiaEnabled: Boolean = false,
    val nvidiaApiKey: String = "",
    val nvidiaModelId: String = "qwen/qwen2.5-72b-instruct",
    val localOllamaEnabled: Boolean = false,
    val localOllamaUrl: String = "http://10.0.2.2:11434",
    val localOllamaModelId: String = "qwen2.5:7b",
    val lastKnownWorkingAiConfig: LastKnownWorkingAiConfig? = null,
    // Reminder Health Telemetry (Phase 4)
    val lastReminderScheduledAtUtc: Long? = null,
    val lastReminderScheduleError: String = "",
    val lastReminderScheduleExact: Boolean = true,
    val lastReminderTriggeredAtUtc: Long? = null,
    val lastNotificationRequestedAtUtc: Long? = null,
    val lastNotificationChannelId: String = "",
    val lastNotificationSkipReasonFa: String = "",
    val lastReminderFsiUsed: Boolean = false,
    val lastReminderFsiDeniedReason: String = ""
) {
    fun priorityLabel(priority: TaskPriority): String = when (priority) {
        TaskPriority.URGENT -> priorityUrgentLabel.ifBlank { priority.labelFa }
        TaskPriority.HIGH -> priorityHighLabel.ifBlank { priority.labelFa }
        TaskPriority.MEDIUM -> priorityMediumLabel.ifBlank { priority.labelFa }
        TaskPriority.LOW -> priorityLowLabel.ifBlank { priority.labelFa }
    }
}

class UserPreferencesRepository(
    private val context: Context,
    val ownerId: String = "",
    private val vault: SecureKeyVault = SecureKeyVault(context, ownerId)
) {
    private val dataStore: DataStore<Preferences>
        get() = getOrCreateDataStore(context, ownerId)

    private val legacyCleanupInFlight = AtomicBoolean(false)

    fun clearInMemorySecrets() {
        vault.clearMemoryCache()
    }

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val AUTO_SYNC_TIMEZONE = booleanPreferencesKey("auto_sync_timezone")
        val TIMEZONE = stringPreferencesKey("timezone")
        val LAST_SYNCED_TIMEZONE = stringPreferencesKey("last_synced_timezone")
        val PERSIAN_DIGITS = booleanPreferencesKey("persian_digits")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val LIST_ONE_TITLE = stringPreferencesKey("list_one_title")
        val LIST_ONE_SUBTITLE = stringPreferencesKey("list_one_subtitle")
        val LIST_TWO_TITLE = stringPreferencesKey("list_two_title")
        val LIST_TWO_SUBTITLE = stringPreferencesKey("list_two_subtitle")
        val HERO_GREETING_TITLE = stringPreferencesKey("hero_greeting_title")
        val HERO_GREETING_SUBTITLE = stringPreferencesKey("hero_greeting_subtitle")
        val CUSTOM_REMINDER_MESSAGE = stringPreferencesKey("custom_reminder_message")
        val WORK_START_HOUR = intPreferencesKey("work_start_hour")
        val WORK_END_HOUR = intPreferencesKey("work_end_hour")
        val MAX_FOCUS_MIN = intPreferencesKey("max_focus_min")
        val BREAK_MIN = intPreferencesKey("break_min")
        val ENERGY_LEVEL = stringPreferencesKey("energy_level")
        val QUIET_ENABLED = booleanPreferencesKey("quiet_enabled")
        val QUIET_START = intPreferencesKey("quiet_start")
        val QUIET_END = intPreferencesKey("quiet_end")
        val MAX_REMINDERS_HR = intPreferencesKey("max_reminders_hr")
        val REMINDER_ALERT_MODE = stringPreferencesKey("reminder_alert_mode")
        val REMINDER_LEAD_MIN = intPreferencesKey("reminder_lead_min")
        val DEFAULT_PRIORITY = stringPreferencesKey("default_priority")
        val PRIORITIZE_URGENT_FIRST = booleanPreferencesKey("prioritize_urgent_first")
        val PRIO_URGENT_LABEL = stringPreferencesKey("prio_urgent_label")
        val PRIO_HIGH_LABEL = stringPreferencesKey("prio_high_label")
        val PRIO_MEDIUM_LABEL = stringPreferencesKey("prio_medium_label")
        val PRIO_LOW_LABEL = stringPreferencesKey("prio_low_label")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val PREFER_OFFLINE_DICTATION = booleanPreferencesKey("prefer_offline_dictation")

        val ACTIVE_PROVIDER = stringPreferencesKey("active_provider")
        val AUTO_FAILOVER = booleanPreferencesKey("auto_failover")
        val GEMINI_DIRECT_ENABLED = booleanPreferencesKey("gemini_direct_enabled")
        val GEMINI_DIRECT_MODEL = stringPreferencesKey("gemini_direct_model")
        val FIREBASE_ENABLED = booleanPreferencesKey("firebase_enabled")
        val FIREBASE_MODEL = stringPreferencesKey("firebase_model")
        val OPENROUTER_ENABLED = booleanPreferencesKey("openrouter_enabled")
        val OPENROUTER_KEY_LEGACY = stringPreferencesKey("openrouter_key")
        val OPENROUTER_MODEL = stringPreferencesKey("openrouter_model")
        val NVIDIA_ENABLED = booleanPreferencesKey("nvidia_enabled")
        val NVIDIA_KEY_LEGACY = stringPreferencesKey("nvidia_key")
        val NVIDIA_MODEL = stringPreferencesKey("nvidia_model")
        val OLLAMA_ENABLED = booleanPreferencesKey("ollama_enabled")
        val OLLAMA_URL = stringPreferencesKey("ollama_url")
        val OLLAMA_MODEL = stringPreferencesKey("ollama_model")

        val LAST_WORKING_PROVIDER = stringPreferencesKey("last_working_ai_provider")
        val LAST_WORKING_MODEL = stringPreferencesKey("last_working_ai_model")
        val LAST_WORKING_TIME = longPreferencesKey("last_working_ai_time")

        val REM_LAST_SCHED_AT = longPreferencesKey("rem_last_sched_at")
        val REM_LAST_SCHED_ERR = stringPreferencesKey("rem_last_sched_err")
        val REM_LAST_SCHED_EXACT = booleanPreferencesKey("rem_last_sched_exact")
        val REM_LAST_TRIG_AT = longPreferencesKey("rem_last_trig_at")
        val REM_LAST_NOTIF_AT = longPreferencesKey("rem_last_notif_at")
        val REM_LAST_NOTIF_CH = stringPreferencesKey("rem_last_notif_ch")
        val REM_LAST_SKIP_REASON = stringPreferencesKey("rem_last_skip_reason")
        val REM_LAST_FSI_USED = booleanPreferencesKey("rem_last_fsi_used")
        val REM_LAST_FSI_DENIED_REASON = stringPreferencesKey("rem_last_fsi_denied_reason")

        val PV_SESSION_ID = longPreferencesKey("pv_session_id")
        val PV_FILE_PATH = stringPreferencesKey("pv_file_path")
        val PV_MIME_TYPE = stringPreferencesKey("pv_mime_type")
        val PV_DURATION_MS = longPreferencesKey("pv_duration_ms")
        val PV_OP_KEY = stringPreferencesKey("pv_op_key")
        val PV_CREATED_AT = longPreferencesKey("pv_created_at")
        val PV_DRAFT = stringPreferencesKey("pv_draft")
        val PV_ERR_MSG = stringPreferencesKey("pv_err_msg")
        val PV_ERR_CAT = stringPreferencesKey("pv_err_cat")
    }

    val preferencesFlow: Flow<UserPreferences> = dataStore.data.map { p ->
        val legacyOpenRouter = p[Keys.OPENROUTER_KEY_LEGACY].orEmpty()
        val legacyNvidia = p[Keys.NVIDIA_KEY_LEGACY].orEmpty()
        var migratedAnyLegacy = false
        val openRouterKey = vault.getSecret(SecureKeyVault.KEY_OPENROUTER).ifBlank {
            legacyOpenRouter.also { legacy ->
                if (legacy.isNotBlank()) {
                    val saved = runCatching { vault.saveSecret(SecureKeyVault.KEY_OPENROUTER, legacy) }.isSuccess
                    if (saved) migratedAnyLegacy = true
                }
            }
        }
        val nvidiaKey = vault.getSecret(SecureKeyVault.KEY_NVIDIA).ifBlank {
            legacyNvidia.also { legacy ->
                if (legacy.isNotBlank()) {
                    val saved = runCatching { vault.saveSecret(SecureKeyVault.KEY_NVIDIA, legacy) }.isSuccess
                    if (saved) migratedAnyLegacy = true
                }
            }
        }
        val shouldPurgeLegacy = (migratedAnyLegacy ||
            (legacyOpenRouter.isNotBlank() && openRouterKey.isNotBlank()) ||
            (legacyNvidia.isNotBlank() && nvidiaKey.isNotBlank()))
        if (shouldPurgeLegacy && legacyCleanupInFlight.compareAndSet(false, true)) {
            val ds = dataStore
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    ds.edit { prefs ->
                        if (vault.getSecret(SecureKeyVault.KEY_OPENROUTER).isNotBlank()) {
                            prefs.remove(Keys.OPENROUTER_KEY_LEGACY)
                        }
                        if (vault.getSecret(SecureKeyVault.KEY_NVIDIA).isNotBlank()) {
                            prefs.remove(Keys.NVIDIA_KEY_LEGACY)
                        }
                    }
                } finally {
                    legacyCleanupInFlight.set(false)
                }
            }
        }
        val geminiDirectKey = vault.getSecret(SecureKeyVault.KEY_GEMINI_DIRECT)

        val autoSyncTz = p[Keys.AUTO_SYNC_TIMEZONE] ?: true
        val resolvedTimeZone = if (autoSyncTz) {
            JalaliCalendar.deviceZoneId()
        } else {
            p[Keys.TIMEZONE]?.takeIf { it.isNotBlank() } ?: JalaliCalendar.deviceZoneId()
        }

        val lastWorking = p[Keys.LAST_WORKING_PROVIDER]?.let { provName ->
            val pid = runCatching { AiProviderId.valueOf(provName) }.getOrNull()
            val mod = p[Keys.LAST_WORKING_MODEL].orEmpty()
            val ts = p[Keys.LAST_WORKING_TIME] ?: 0L
            if (pid != null && mod.isNotBlank() && ts > 0L) {
                LastKnownWorkingAiConfig(pid, mod, ts)
            } else null
        }

        UserPreferences(
            language = p[Keys.LANGUAGE] ?: "fa",
            autoSyncDeviceTimeZone = autoSyncTz,
            timeZoneId = resolvedTimeZone,
            usePersianDigits = p[Keys.PERSIAN_DIGITS] ?: true,
            fontScale = (p[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.45f),
            listOneTitle = p[Keys.LIST_ONE_TITLE] ?: "فهرست امروز و تمرکز",
            listOneSubtitle = p[Keys.LIST_ONE_SUBTITLE] ?: "کارهای فوری، قرارها و اقدام بعدی",
            listTwoTitle = p[Keys.LIST_TWO_TITLE] ?: "فهرست کارهای بعدی و زندگی",
            listTwoSubtitle = p[Keys.LIST_TWO_SUBTITLE] ?: "برنامه‌های آتی، خریدها و ایده‌های قابل اجرا",
            heroGreetingTitle = p[Keys.HERO_GREETING_TITLE] ?: "ذهن‌یار کنار توست",
            heroGreetingSubtitle = p[Keys.HERO_GREETING_SUBTITLE] ?: "فقط قدم بعدی مهم است؛ بقیه افکار را به من بسپار.",
            customReminderMessage = p[Keys.CUSTOM_REMINDER_MESSAGE] ?: "وقت انجام این کار است — فقط قدم اول را بردار.",
            workStartHour = p[Keys.WORK_START_HOUR] ?: 8,
            workEndHour = p[Keys.WORK_END_HOUR] ?: 21,
            maxDailyFocusMinutes = p[Keys.MAX_FOCUS_MIN] ?: 240,
            preferredBreakMinutes = p[Keys.BREAK_MIN] ?: 15,
            currentEnergyLevel = runCatching {
                EnergyLevel.valueOf(p[Keys.ENERGY_LEVEL] ?: EnergyLevel.MEDIUM.name)
            }.getOrDefault(EnergyLevel.MEDIUM),
            quietHoursEnabled = p[Keys.QUIET_ENABLED] ?: true,
            quietHoursStart = p[Keys.QUIET_START] ?: 23,
            quietHoursEnd = p[Keys.QUIET_END] ?: 7,
            maxRemindersPerHour = p[Keys.MAX_REMINDERS_HR] ?: 3,
            reminderAlertMode = runCatching {
                ReminderAlertMode.valueOf(p[Keys.REMINDER_ALERT_MODE] ?: ReminderAlertMode.SOUND_AND_VIBRATE.name)
            }.getOrDefault(ReminderAlertMode.SOUND_AND_VIBRATE),
            reminderLeadMinutes = (p[Keys.REMINDER_LEAD_MIN] ?: 0).coerceIn(0, 120),
            defaultTaskPriority = runCatching {
                TaskPriority.valueOf(p[Keys.DEFAULT_PRIORITY] ?: TaskPriority.MEDIUM.name)
            }.getOrDefault(TaskPriority.MEDIUM),
            prioritizeUrgentFirst = p[Keys.PRIORITIZE_URGENT_FIRST] ?: true,
            priorityUrgentLabel = p[Keys.PRIO_URGENT_LABEL] ?: "فوری",
            priorityHighLabel = p[Keys.PRIO_HIGH_LABEL] ?: "بالا",
            priorityMediumLabel = p[Keys.PRIO_MEDIUM_LABEL] ?: "متوسط",
            priorityLowLabel = p[Keys.PRIO_LOW_LABEL] ?: "عادی",
            ttsEnabled = p[Keys.TTS_ENABLED] ?: false,
            preferOfflineDictation = p[Keys.PREFER_OFFLINE_DICTATION] ?: false,
            activeProvider = runCatching {
                AiProviderId.valueOf(p[Keys.ACTIVE_PROVIDER] ?: AiProviderId.FIREBASE_GEMINI.name)
            }.getOrDefault(AiProviderId.FIREBASE_GEMINI),
            autoFailoverEnabled = p[Keys.AUTO_FAILOVER] ?: true,
            geminiDirectEnabled = p[Keys.GEMINI_DIRECT_ENABLED] ?: false,
            geminiDirectApiKey = geminiDirectKey,
            geminiDirectModelId = p[Keys.GEMINI_DIRECT_MODEL] ?: "gemini-2.5-flash",
            firebaseGeminiEnabled = p[Keys.FIREBASE_ENABLED] ?: true,
            firebaseModelId = p[Keys.FIREBASE_MODEL] ?: "gemini-4-hydrogen",
            openRouterEnabled = p[Keys.OPENROUTER_ENABLED] ?: false,
            openRouterApiKey = openRouterKey,
            openRouterModelId = p[Keys.OPENROUTER_MODEL] ?: "google/gemma-3-27b-it:free",
            nvidiaEnabled = p[Keys.NVIDIA_ENABLED] ?: false,
            nvidiaApiKey = nvidiaKey,
            nvidiaModelId = p[Keys.NVIDIA_MODEL] ?: "qwen/qwen2.5-72b-instruct",
            localOllamaEnabled = p[Keys.OLLAMA_ENABLED] ?: false,
            localOllamaUrl = p[Keys.OLLAMA_URL] ?: "http://10.0.2.2:11434",
            localOllamaModelId = p[Keys.OLLAMA_MODEL] ?: "qwen2.5:7b",
            lastKnownWorkingAiConfig = lastWorking,
            lastReminderScheduledAtUtc = p[Keys.REM_LAST_SCHED_AT],
            lastReminderScheduleError = p[Keys.REM_LAST_SCHED_ERR].orEmpty(),
            lastReminderScheduleExact = p[Keys.REM_LAST_SCHED_EXACT] ?: true,
            lastReminderTriggeredAtUtc = p[Keys.REM_LAST_TRIG_AT],
            lastNotificationRequestedAtUtc = p[Keys.REM_LAST_NOTIF_AT],
            lastNotificationChannelId = p[Keys.REM_LAST_NOTIF_CH].orEmpty(),
            lastNotificationSkipReasonFa = p[Keys.REM_LAST_SKIP_REASON].orEmpty(),
            lastReminderFsiUsed = p[Keys.REM_LAST_FSI_USED] ?: false,
            lastReminderFsiDeniedReason = p[Keys.REM_LAST_FSI_DENIED_REASON].orEmpty()
        )
    }.flowOn(Dispatchers.IO)

    suspend fun getSnapshot(): UserPreferences = preferencesFlow.first()

    suspend fun updateEnergyLevel(level: EnergyLevel) {
        dataStore.edit { it[Keys.ENERGY_LEVEL] = level.name }
    }

    suspend fun updatePreferOfflineDictation(preferOffline: Boolean) {
        dataStore.edit { it[Keys.PREFER_OFFLINE_DICTATION] = preferOffline }
    }

    suspend fun updateAutoFailoverEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_FAILOVER] = enabled }
    }

    suspend fun updateActiveProviderIfReady(providerId: AiProviderId): Result<Unit> {
        val current = getSnapshot()
        val readiness = validateProviderReadiness(providerId, current)
        if (!readiness.isReady) {
            return Result.failure(IllegalStateException(readiness.reasonFa))
        }
        dataStore.edit { it[Keys.ACTIVE_PROVIDER] = providerId.name }
        return Result.success(Unit)
    }

    suspend fun updateActiveProviderImmediate(providerId: AiProviderId) {
        updateActiveProviderIfReady(providerId)
    }

    suspend fun recordLastKnownWorkingAiConfig(providerId: AiProviderId, modelId: String, nowUtc: Long = System.currentTimeMillis()) {
        if (modelId.isBlank()) return
        dataStore.edit {
            it[Keys.LAST_WORKING_PROVIDER] = providerId.name
            it[Keys.LAST_WORKING_MODEL] = modelId.trim()
            it[Keys.LAST_WORKING_TIME] = nowUtc
        }
    }

    suspend fun restoreLastKnownWorkingAiConfig(): Result<LastKnownWorkingAiConfig> {
        val snapshot = getSnapshot()
        val last = snapshot.lastKnownWorkingAiConfig
            ?: return Result.failure(IllegalStateException("هنوز تنظیمات تأییدشده قبلی ثبت نشده است."))
        val readiness = validateProviderReadiness(last.providerId, snapshot)
        if (!readiness.isReady) {
            return Result.failure(
                IllegalStateException("تنظیمات قبلی (${last.providerId.displayNameFa}) در حال حاضر آماده نیست: ${readiness.reasonFa}")
            )
        }
        dataStore.edit {
            it[Keys.ACTIVE_PROVIDER] = last.providerId.name
            when (last.providerId) {
                AiProviderId.FIREBASE_GEMINI -> {
                    it[Keys.FIREBASE_ENABLED] = true
                    it[Keys.FIREBASE_MODEL] = last.modelId
                }
                AiProviderId.GEMINI_DIRECT -> {
                    it[Keys.GEMINI_DIRECT_ENABLED] = true
                    it[Keys.GEMINI_DIRECT_MODEL] = last.modelId
                }
                AiProviderId.OPENROUTER -> {
                    it[Keys.OPENROUTER_ENABLED] = true
                    it[Keys.OPENROUTER_MODEL] = last.modelId
                }
                AiProviderId.NVIDIA_NIM -> {
                    it[Keys.NVIDIA_ENABLED] = true
                    it[Keys.NVIDIA_MODEL] = last.modelId
                }
                AiProviderId.LOCAL_OLLAMA -> {
                    it[Keys.OLLAMA_ENABLED] = true
                    it[Keys.OLLAMA_MODEL] = last.modelId
                }
                AiProviderId.OFFLINE_NLP -> Unit
            }
        }
        return Result.success(last)
    }

    suspend fun recordReminderSchedulingTelemetry(
        scheduledAtUtc: Long,
        isExact: Boolean,
        errorFa: String = ""
    ) {
        dataStore.edit {
            it[Keys.REM_LAST_SCHED_AT] = scheduledAtUtc
            it[Keys.REM_LAST_SCHED_EXACT] = isExact
            it[Keys.REM_LAST_SCHED_ERR] = errorFa
        }
    }

    suspend fun recordReminderDeliveryTelemetry(
        triggeredAtUtc: Long? = null,
        notificationRequestedAtUtc: Long? = null,
        channelId: String = "",
        skipReasonFa: String = "",
        fsiUsed: Boolean = false,
        fsiDeniedReason: String = ""
    ) {
        dataStore.edit {
            if (triggeredAtUtc != null) {
                it[Keys.REM_LAST_TRIG_AT] = triggeredAtUtc
            }
            if (notificationRequestedAtUtc != null) {
                it[Keys.REM_LAST_NOTIF_AT] = notificationRequestedAtUtc
            }
            if (channelId.isNotBlank()) {
                it[Keys.REM_LAST_NOTIF_CH] = channelId
            }
            it[Keys.REM_LAST_SKIP_REASON] = skipReasonFa
            it[Keys.REM_LAST_FSI_USED] = fsiUsed
            it[Keys.REM_LAST_FSI_DENIED_REASON] = fsiDeniedReason
        }
    }

    suspend fun savePendingVoiceSession(meta: PendingVoiceSessionMetadata) {
        dataStore.edit {
            it[Keys.PV_SESSION_ID] = meta.sessionId
            it[Keys.PV_FILE_PATH] = meta.filePath
            it[Keys.PV_MIME_TYPE] = meta.mimeType
            it[Keys.PV_DURATION_MS] = meta.durationMs
            it[Keys.PV_OP_KEY] = meta.operationKey
            it[Keys.PV_CREATED_AT] = meta.createdAtUtc
            it[Keys.PV_DRAFT] = meta.transcriptDraft
            it[Keys.PV_ERR_MSG] = meta.errorMessageFa
            it[Keys.PV_ERR_CAT] = meta.errorCategoryName
        }
    }

    suspend fun updatePendingVoiceSessionFailure(
        sessionId: Long,
        transcriptDraft: String,
        errorMessageFa: String,
        errorCategoryName: String
    ) {
        dataStore.edit {
            val savedId = it[Keys.PV_SESSION_ID] ?: return@edit
            if (sessionId == 0L || savedId == sessionId) {
                it[Keys.PV_DRAFT] = transcriptDraft
                it[Keys.PV_ERR_MSG] = errorMessageFa
                it[Keys.PV_ERR_CAT] = errorCategoryName
            }
        }
    }

    suspend fun getPendingVoiceSession(nowUtc: Long = System.currentTimeMillis()): PendingVoiceSessionMetadata? {
        val p = dataStore.data.first()
        val path = p[Keys.PV_FILE_PATH]?.takeIf { it.isNotBlank() } ?: return null
        val created = p[Keys.PV_CREATED_AT] ?: 0L
        if (created <= 0L || nowUtc - created > 30 * 60_000L) {
            clearPendingVoiceSession()
            return null
        }
        return PendingVoiceSessionMetadata(
            sessionId = p[Keys.PV_SESSION_ID] ?: 0L,
            filePath = path,
            mimeType = p[Keys.PV_MIME_TYPE]?.ifBlank { "audio/mp4" } ?: "audio/mp4",
            durationMs = p[Keys.PV_DURATION_MS] ?: 0L,
            operationKey = p[Keys.PV_OP_KEY].orEmpty(),
            createdAtUtc = created,
            transcriptDraft = p[Keys.PV_DRAFT].orEmpty(),
            errorMessageFa = p[Keys.PV_ERR_MSG].orEmpty(),
            errorCategoryName = p[Keys.PV_ERR_CAT] ?: "NONE"
        )
    }

    suspend fun clearPendingVoiceSession() {
        dataStore.edit {
            it.remove(Keys.PV_SESSION_ID)
            it.remove(Keys.PV_FILE_PATH)
            it.remove(Keys.PV_MIME_TYPE)
            it.remove(Keys.PV_DURATION_MS)
            it.remove(Keys.PV_OP_KEY)
            it.remove(Keys.PV_CREATED_AT)
            it.remove(Keys.PV_DRAFT)
            it.remove(Keys.PV_ERR_MSG)
            it.remove(Keys.PV_ERR_CAT)
        }
    }

    suspend fun updateDualListNames(
        listOneTitle: String,
        listOneSubtitle: String,
        listTwoTitle: String,
        listTwoSubtitle: String
    ) {
        dataStore.edit {
            if (listOneTitle.isNotBlank()) it[Keys.LIST_ONE_TITLE] = listOneTitle.trim()
            if (listOneSubtitle.isNotBlank()) it[Keys.LIST_ONE_SUBTITLE] = listOneSubtitle.trim()
            if (listTwoTitle.isNotBlank()) it[Keys.LIST_TWO_TITLE] = listTwoTitle.trim()
            if (listTwoSubtitle.isNotBlank()) it[Keys.LIST_TWO_SUBTITLE] = listTwoSubtitle.trim()
        }
    }

    suspend fun updatePersonalizationSettings(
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
        dataStore.edit {
            it[Keys.FONT_SCALE] = fontScale.coerceIn(0.85f, 1.45f)
            it[Keys.HERO_GREETING_TITLE] = heroGreetingTitle.trim().ifBlank { "ذهن‌یار کنار توست" }
            it[Keys.HERO_GREETING_SUBTITLE] = heroGreetingSubtitle.trim().ifBlank {
                "فقط قدم بعدی مهم است؛ بقیه افکار را به من بسپار."
            }
            if (listOneTitle.isNotBlank()) it[Keys.LIST_ONE_TITLE] = listOneTitle.trim()
            if (listTwoTitle.isNotBlank()) it[Keys.LIST_TWO_TITLE] = listTwoTitle.trim()
            it[Keys.DEFAULT_PRIORITY] = defaultTaskPriority.name
            it[Keys.PRIORITIZE_URGENT_FIRST] = prioritizeUrgentFirst
            it[Keys.PRIO_URGENT_LABEL] = priorityUrgentLabel.trim().ifBlank { "فوری" }
            it[Keys.PRIO_HIGH_LABEL] = priorityHighLabel.trim().ifBlank { "بالا" }
            it[Keys.PRIO_MEDIUM_LABEL] = priorityMediumLabel.trim().ifBlank { "متوسط" }
            it[Keys.PRIO_LOW_LABEL] = priorityLowLabel.trim().ifBlank { "عادی" }
        }
    }

    suspend fun updateAlertSettings(
        reminderAlertMode: ReminderAlertMode,
        reminderLeadMinutes: Int,
        quietHoursEnabled: Boolean,
        quietHoursStart: Int,
        quietHoursEnd: Int,
        customReminderMessage: String
    ) {
        dataStore.edit {
            it[Keys.REMINDER_ALERT_MODE] = reminderAlertMode.name
            it[Keys.REMINDER_LEAD_MIN] = reminderLeadMinutes.coerceIn(0, 120)
            it[Keys.QUIET_ENABLED] = quietHoursEnabled
            it[Keys.QUIET_START] = quietHoursStart.coerceIn(0, 23)
            it[Keys.QUIET_END] = quietHoursEnd.coerceIn(0, 23)
            it[Keys.CUSTOM_REMINDER_MESSAGE] = customReminderMessage.trim().ifBlank {
                "وقت انجام این کار است — فقط قدم اول را بردار."
            }
        }
    }

    suspend fun updateScheduleSettings(
        timeZoneId: String,
        workStartHour: Int,
        workEndHour: Int,
        maxDailyFocusMinutes: Int,
        preferredBreakMinutes: Int,
        usePersianDigits: Boolean,
        ttsEnabled: Boolean,
        autoSyncDeviceTimeZone: Boolean = true
    ) {
        dataStore.edit {
            it[Keys.AUTO_SYNC_TIMEZONE] = autoSyncDeviceTimeZone
            val targetZone = if (autoSyncDeviceTimeZone) {
                JalaliCalendar.deviceZoneId()
            } else {
                timeZoneId.ifBlank { JalaliCalendar.deviceZoneId() }
            }
            it[Keys.TIMEZONE] = targetZone
            it[Keys.LAST_SYNCED_TIMEZONE] = targetZone
            it[Keys.WORK_START_HOUR] = workStartHour.coerceIn(5, 14)
            it[Keys.WORK_END_HOUR] = workEndHour.coerceIn(15, 23)
            it[Keys.MAX_FOCUS_MIN] = maxDailyFocusMinutes.coerceIn(60, 600)
            it[Keys.BREAK_MIN] = preferredBreakMinutes.coerceIn(5, 60)
            it[Keys.PERSIAN_DIGITS] = usePersianDigits
            it[Keys.TTS_ENABLED] = ttsEnabled
        }
    }

    suspend fun updateTtsEnabledOnly(enabled: Boolean) {
        dataStore.edit {
            it[Keys.TTS_ENABLED] = enabled
        }
    }

    suspend fun getLastSyncedTimeZone(): String {
        val p = dataStore.data.first()
        return p[Keys.LAST_SYNCED_TIMEZONE]?.takeIf { it.isNotBlank() }
            ?: p[Keys.TIMEZONE]?.takeIf { it.isNotBlank() }
            ?: ""
    }

    suspend fun syncStoredTimeZoneIfAuto(zoneId: String) {
        dataStore.edit {
            val auto = it[Keys.AUTO_SYNC_TIMEZONE] ?: true
            if (auto) {
                it[Keys.TIMEZONE] = zoneId
                it[Keys.LAST_SYNCED_TIMEZONE] = zoneId
            }
        }
    }

    suspend fun updateAiProviderConfig(
        activeProvider: AiProviderId,
        autoFailoverEnabled: Boolean,
        geminiDirectEnabled: Boolean,
        geminiDirectApiKey: String,
        geminiDirectModelId: String,
        firebaseEnabled: Boolean,
        firebaseModelId: String,
        openRouterEnabled: Boolean,
        openRouterApiKey: String,
        openRouterModelId: String,
        nvidiaEnabled: Boolean,
        nvidiaApiKey: String,
        nvidiaModelId: String,
        localOllamaEnabled: Boolean,
        localOllamaUrl: String,
        localOllamaModelId: String,
        clearGeminiDirectKey: Boolean = false,
        clearOpenRouterKey: Boolean = false,
        clearNvidiaKey: Boolean = false
    ): Result<Unit> {
        val prevGemini = vault.getSecret(SecureKeyVault.KEY_GEMINI_DIRECT)
        val prevOpenRouter = vault.getSecret(SecureKeyVault.KEY_OPENROUTER)
        val prevNvidia = vault.getSecret(SecureKeyVault.KEY_NVIDIA)

        val effectiveGeminiKey = when {
            clearGeminiDirectKey -> ""
            geminiDirectApiKey.isNotBlank() -> geminiDirectApiKey.trim()
            else -> prevGemini
        }
        val effectiveOpenRouterKey = when {
            clearOpenRouterKey -> ""
            openRouterApiKey.isNotBlank() -> openRouterApiKey.trim()
            else -> prevOpenRouter
        }
        val effectiveNvidiaKey = when {
            clearNvidiaKey -> ""
            nvidiaApiKey.isNotBlank() -> nvidiaApiKey.trim()
            else -> prevNvidia
        }

        val candidatePrefs = UserPreferences(
            activeProvider = activeProvider,
            autoFailoverEnabled = autoFailoverEnabled,
            geminiDirectEnabled = geminiDirectEnabled,
            geminiDirectApiKey = effectiveGeminiKey,
            geminiDirectModelId = geminiDirectModelId.trim().ifBlank { "gemini-2.5-flash" },
            firebaseGeminiEnabled = firebaseEnabled,
            firebaseModelId = firebaseModelId.trim().ifBlank { "gemini-4-hydrogen" },
            openRouterEnabled = openRouterEnabled,
            openRouterApiKey = effectiveOpenRouterKey,
            openRouterModelId = openRouterModelId.trim(),
            nvidiaEnabled = nvidiaEnabled,
            nvidiaApiKey = effectiveNvidiaKey,
            nvidiaModelId = nvidiaModelId.trim(),
            localOllamaEnabled = localOllamaEnabled,
            localOllamaUrl = localOllamaUrl.trim().ifBlank { "http://10.0.2.2:11434" },
            localOllamaModelId = localOllamaModelId.trim().ifBlank { "qwen2.5:7b" }
        )

        val validation = validateAiConfiguration(candidatePrefs)
        if (!validation.activeProviderReady) {
            return Result.failure(
                IllegalArgumentException(
                    validation.issuesFa.firstOrNull()
                        ?: "تنظیمات ارائه‌دهنده انتخاب‌شده کامل یا معتبر نیست و ذخیره نشد."
                )
            )
        }

        // Save encrypted secrets atomically first with full 3-key rollback; never overwrite valid keys on failure
        try {
            try {
                if (effectiveGeminiKey != prevGemini || clearGeminiDirectKey) {
                    vault.saveSecret(SecureKeyVault.KEY_GEMINI_DIRECT, effectiveGeminiKey)
                }
                if (effectiveOpenRouterKey != prevOpenRouter || clearOpenRouterKey) {
                    vault.saveSecret(SecureKeyVault.KEY_OPENROUTER, effectiveOpenRouterKey)
                }
                if (effectiveNvidiaKey != prevNvidia || clearNvidiaKey) {
                    vault.saveSecret(SecureKeyVault.KEY_NVIDIA, effectiveNvidiaKey)
                }
            } catch (e: Exception) {
                runCatching { vault.saveSecret(SecureKeyVault.KEY_GEMINI_DIRECT, prevGemini) }
                runCatching { vault.saveSecret(SecureKeyVault.KEY_OPENROUTER, prevOpenRouter) }
                runCatching { vault.saveSecret(SecureKeyVault.KEY_NVIDIA, prevNvidia) }
                throw e
            }
        } catch (e: KeyVaultEncryptionException) {
            return Result.failure(e)
        } catch (e: Exception) {
            return Result.failure(
                KeyVaultEncryptionException("ذخیره‌سازی امن کلیدهای API ناموفق بود؛ تنظیمات تغییر نکرد.", e)
            )
        }

        dataStore.edit {
            it[Keys.ACTIVE_PROVIDER] = activeProvider.name
            it[Keys.AUTO_FAILOVER] = autoFailoverEnabled
            it[Keys.GEMINI_DIRECT_ENABLED] = geminiDirectEnabled
            it[Keys.GEMINI_DIRECT_MODEL] = candidatePrefs.geminiDirectModelId
            it[Keys.FIREBASE_ENABLED] = firebaseEnabled
            it[Keys.FIREBASE_MODEL] = candidatePrefs.firebaseModelId
            it[Keys.OPENROUTER_ENABLED] = openRouterEnabled
            it.remove(Keys.OPENROUTER_KEY_LEGACY)
            it[Keys.OPENROUTER_MODEL] = candidatePrefs.openRouterModelId
            it[Keys.NVIDIA_ENABLED] = nvidiaEnabled
            it.remove(Keys.NVIDIA_KEY_LEGACY)
            it[Keys.NVIDIA_MODEL] = candidatePrefs.nvidiaModelId
            it[Keys.OLLAMA_ENABLED] = localOllamaEnabled
            it[Keys.OLLAMA_URL] = candidatePrefs.localOllamaUrl
            it[Keys.OLLAMA_MODEL] = candidatePrefs.localOllamaModelId
        }
        return Result.success(Unit)
    }

    companion object {
        private val dataStores = ConcurrentHashMap<String, DataStore<Preferences>>()

        fun validateProviderReadiness(providerId: AiProviderId, prefs: UserPreferences): ProviderReadiness {
            return when (providerId) {
                AiProviderId.GEMINI_DIRECT -> {
                    val caps = AiModelCapabilityRegistry.resolve(providerId, prefs.geminiDirectModelId)
                    val reason = when {
                        !prefs.geminiDirectEnabled -> "این ارائه‌دهنده غیرفعال است؛ ابتدا کلید آن را روشن کن."
                        prefs.geminiDirectApiKey.isBlank() -> "کلید شخصی Gemini API وارد نشده است."
                        !caps.availableForCurrentProvider -> "نام مدل جمینای مستقیم معتبر نیست."
                        else -> if (caps.supportsAudioInput) "آماده (متن و صوت)" else "آماده (فقط متن)"
                    }
                    ProviderReadiness(
                        providerId = providerId,
                        isEnabled = prefs.geminiDirectEnabled,
                        isReady = prefs.geminiDirectEnabled && prefs.geminiDirectApiKey.isNotBlank() && caps.availableForCurrentProvider,
                        supportsAudioInput = caps.supportsAudioInput,
                        reasonFa = reason
                    )
                }
                AiProviderId.FIREBASE_GEMINI -> {
                    val caps = AiModelCapabilityRegistry.resolve(providerId, prefs.firebaseModelId)
                    val reason = when {
                        !prefs.firebaseGeminiEnabled -> "جمینای داخلی غیرفعال است."
                        !caps.availableForCurrentProvider || !caps.supportsText -> "مدل انتخاب‌شده در جمینای داخلی معتبر نیست."
                        else -> "آماده (متن و صوت)"
                    }
                    ProviderReadiness(
                        providerId = providerId,
                        isEnabled = prefs.firebaseGeminiEnabled,
                        isReady = prefs.firebaseGeminiEnabled && caps.availableForCurrentProvider && caps.supportsText,
                        supportsAudioInput = caps.supportsAudioInput,
                        reasonFa = reason
                    )
                }
                AiProviderId.OPENROUTER -> {
                    val caps = AiModelCapabilityRegistry.resolve(providerId, prefs.openRouterModelId)
                    val reason = when {
                        !prefs.openRouterEnabled -> "OpenRouter غیرفعال است."
                        prefs.openRouterApiKey.isBlank() -> "کلید API برای OpenRouter وارد نشده است."
                        !caps.availableForCurrentProvider -> "شناسه مدل OpenRouter خالی است."
                        else -> "آماده (فقط متن)"
                    }
                    ProviderReadiness(
                        providerId = providerId,
                        isEnabled = prefs.openRouterEnabled,
                        isReady = prefs.openRouterEnabled && prefs.openRouterApiKey.isNotBlank() && caps.availableForCurrentProvider,
                        supportsAudioInput = false,
                        reasonFa = reason
                    )
                }
                AiProviderId.NVIDIA_NIM -> {
                    val caps = AiModelCapabilityRegistry.resolve(providerId, prefs.nvidiaModelId)
                    val reason = when {
                        !prefs.nvidiaEnabled -> "NVIDIA NIM غیرفعال است."
                        prefs.nvidiaApiKey.isBlank() -> "کلید API برای NVIDIA NIM وارد نشده است."
                        !caps.availableForCurrentProvider -> "نام مدل NVIDIA NIM خالی است."
                        else -> "آماده (فقط متن)"
                    }
                    ProviderReadiness(
                        providerId = providerId,
                        isEnabled = prefs.nvidiaEnabled,
                        isReady = prefs.nvidiaEnabled && prefs.nvidiaApiKey.isNotBlank() && caps.availableForCurrentProvider,
                        supportsAudioInput = false,
                        reasonFa = reason
                    )
                }
                AiProviderId.LOCAL_OLLAMA -> {
                    val caps = AiModelCapabilityRegistry.resolve(providerId, prefs.localOllamaModelId)
                    val urlOk = AiEndpointValidator.isAllowedEndpointUrl(prefs.localOllamaUrl)
                    val reason = when {
                        !prefs.localOllamaEnabled -> "سرور محلی غیرفعال است."
                        !urlOk -> "آدرس سرور باید https:// یا آدرس شبکه محلی باشد."
                        !caps.availableForCurrentProvider -> "نام مدل سرور محلی خالی است."
                        else -> "آماده (فقط متن محلی)"
                    }
                    ProviderReadiness(
                        providerId = providerId,
                        isEnabled = prefs.localOllamaEnabled,
                        isReady = prefs.localOllamaEnabled && urlOk && caps.availableForCurrentProvider,
                        supportsAudioInput = false,
                        reasonFa = reason
                    )
                }
                AiProviderId.OFFLINE_NLP -> ProviderReadiness(
                    providerId = providerId,
                    isEnabled = true,
                    isReady = true,
                    supportsAudioInput = false,
                    reasonFa = "همیشه آماده (آفلاین فارسی، بدون صوت ضبطی)"
                )
            }
        }

        fun validateAiConfiguration(prefs: UserPreferences): AiConfigValidationResult {
            val statuses = AiProviderId.entries.associateWith { validateProviderReadiness(it, prefs) }
            val activeStatus = statuses[prefs.activeProvider]
            val issues = buildList {
                if (activeStatus != null && !activeStatus.isReady) {
                    add("${prefs.activeProvider.displayNameFa}: ${activeStatus.reasonFa}")
                }
            }
            return AiConfigValidationResult(
                isReady = activeStatus?.isReady == true,
                activeProviderReady = activeStatus?.isReady == true,
                issuesFa = issues,
                providerStatuses = statuses
            )
        }

        private fun ownerHash(ownerId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(ownerId.toByteArray(Charsets.UTF_8))
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }

        private fun storeFileName(ownerId: String): String =
            if (ownerId.isBlank()) "zehnyar_prefs" else "zehnyar_prefs_u_${ownerHash(ownerId)}"

        fun getOrCreateDataStore(context: Context, ownerId: String): DataStore<Preferences> {
            val fileName = storeFileName(ownerId)
            return dataStores.computeIfAbsent(fileName) {
                PreferenceDataStoreFactory.create(
                    produceFile = { context.applicationContext.preferencesDataStoreFile(fileName) }
                )
            }
        }
    }
}
