package com.example.core.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.data.db.EnergyLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "zehnyar_prefs")

enum class AiProviderId(val displayNameFa: String, val isFreeTierBuiltIn: Boolean) {
    FIREBASE_GEMINI("جمینای داخلی (رایگان و بدون کلید)", true),
    OPENROUTER("OpenRouter (مدل‌های رایگان)", false),
    NVIDIA_NIM("NVIDIA NIM (سهمیه رایگان)", false),
    LOCAL_OLLAMA("هوش مصنوعی محلی (Ollama / GGUF)", true),
    OFFLINE_NLP("پردازشگر آفلاین فارسی", true)
}

data class UserPreferences(
    val language: String = "fa",
    val timeZoneId: String = "Asia/Tehran",
    val usePersianDigits: Boolean = true,
    val listOneTitle: String = "فهرست امروز و تمرکز",
    val listOneSubtitle: String = "کارهای فوری، قرارها و اقدام بعدی",
    val listTwoTitle: String = "فهرست کارهای بعدی و زندگی",
    val listTwoSubtitle: String = "برنامه‌های آتی، خریدها و ایده‌های قابل اجرا",
    val workStartHour: Int = 8,
    val workEndHour: Int = 21,
    val maxDailyFocusMinutes: Int = 240,
    val preferredBreakMinutes: Int = 15,
    val currentEnergyLevel: EnergyLevel = EnergyLevel.MEDIUM,
    val quietHoursStart: Int = 23,
    val quietHoursEnd: Int = 7,
    val maxRemindersPerHour: Int = 3,
    val ttsEnabled: Boolean = false,
    // AI Provider Settings
    val activeProvider: AiProviderId = AiProviderId.FIREBASE_GEMINI,
    val autoFailoverEnabled: Boolean = true,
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
    val localOllamaModelId: String = "qwen2.5:7b"
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val TIMEZONE = stringPreferencesKey("timezone")
        val PERSIAN_DIGITS = booleanPreferencesKey("persian_digits")
        val LIST_ONE_TITLE = stringPreferencesKey("list_one_title")
        val LIST_ONE_SUBTITLE = stringPreferencesKey("list_one_subtitle")
        val LIST_TWO_TITLE = stringPreferencesKey("list_two_title")
        val LIST_TWO_SUBTITLE = stringPreferencesKey("list_two_subtitle")
        val WORK_START_HOUR = intPreferencesKey("work_start_hour")
        val WORK_END_HOUR = intPreferencesKey("work_end_hour")
        val MAX_FOCUS_MIN = intPreferencesKey("max_focus_min")
        val BREAK_MIN = intPreferencesKey("break_min")
        val ENERGY_LEVEL = stringPreferencesKey("energy_level")
        val QUIET_START = intPreferencesKey("quiet_start")
        val QUIET_END = intPreferencesKey("quiet_end")
        val MAX_REMINDERS_HR = intPreferencesKey("max_reminders_hr")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")

        val ACTIVE_PROVIDER = stringPreferencesKey("active_provider")
        val AUTO_FAILOVER = booleanPreferencesKey("auto_failover")
        val FIREBASE_ENABLED = booleanPreferencesKey("firebase_enabled")
        val FIREBASE_MODEL = stringPreferencesKey("firebase_model")
        val OPENROUTER_ENABLED = booleanPreferencesKey("openrouter_enabled")
        val OPENROUTER_KEY = stringPreferencesKey("openrouter_key")
        val OPENROUTER_MODEL = stringPreferencesKey("openrouter_model")
        val NVIDIA_ENABLED = booleanPreferencesKey("nvidia_enabled")
        val NVIDIA_KEY = stringPreferencesKey("nvidia_key")
        val NVIDIA_MODEL = stringPreferencesKey("nvidia_model")
        val OLLAMA_ENABLED = booleanPreferencesKey("ollama_enabled")
        val OLLAMA_URL = stringPreferencesKey("ollama_url")
        val OLLAMA_MODEL = stringPreferencesKey("ollama_model")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { p ->
        UserPreferences(
            language = p[Keys.LANGUAGE] ?: "fa",
            timeZoneId = p[Keys.TIMEZONE] ?: "Asia/Tehran",
            usePersianDigits = p[Keys.PERSIAN_DIGITS] ?: true,
            listOneTitle = p[Keys.LIST_ONE_TITLE] ?: "فهرست امروز و تمرکز",
            listOneSubtitle = p[Keys.LIST_ONE_SUBTITLE] ?: "کارهای فوری، قرارها و اقدام بعدی",
            listTwoTitle = p[Keys.LIST_TWO_TITLE] ?: "فهرست کارهای بعدی و زندگی",
            listTwoSubtitle = p[Keys.LIST_TWO_SUBTITLE] ?: "برنامه‌های آتی، خریدها و ایده‌های قابل اجرا",
            workStartHour = p[Keys.WORK_START_HOUR] ?: 8,
            workEndHour = p[Keys.WORK_END_HOUR] ?: 21,
            maxDailyFocusMinutes = p[Keys.MAX_FOCUS_MIN] ?: 240,
            preferredBreakMinutes = p[Keys.BREAK_MIN] ?: 15,
            currentEnergyLevel = runCatching {
                EnergyLevel.valueOf(p[Keys.ENERGY_LEVEL] ?: EnergyLevel.MEDIUM.name)
            }.getOrDefault(EnergyLevel.MEDIUM),
            quietHoursStart = p[Keys.QUIET_START] ?: 23,
            quietHoursEnd = p[Keys.QUIET_END] ?: 7,
            maxRemindersPerHour = p[Keys.MAX_REMINDERS_HR] ?: 3,
            ttsEnabled = p[Keys.TTS_ENABLED] ?: false,
            activeProvider = runCatching {
                AiProviderId.valueOf(p[Keys.ACTIVE_PROVIDER] ?: AiProviderId.FIREBASE_GEMINI.name)
            }.getOrDefault(AiProviderId.FIREBASE_GEMINI),
            autoFailoverEnabled = p[Keys.AUTO_FAILOVER] ?: true,
            firebaseGeminiEnabled = p[Keys.FIREBASE_ENABLED] ?: true,
            firebaseModelId = p[Keys.FIREBASE_MODEL] ?: "gemini-4-hydrogen",
            openRouterEnabled = p[Keys.OPENROUTER_ENABLED] ?: false,
            openRouterApiKey = p[Keys.OPENROUTER_KEY] ?: "",
            openRouterModelId = p[Keys.OPENROUTER_MODEL] ?: "google/gemma-3-27b-it:free",
            nvidiaEnabled = p[Keys.NVIDIA_ENABLED] ?: false,
            nvidiaApiKey = p[Keys.NVIDIA_KEY] ?: "",
            nvidiaModelId = p[Keys.NVIDIA_MODEL] ?: "qwen/qwen2.5-72b-instruct",
            localOllamaEnabled = p[Keys.OLLAMA_ENABLED] ?: false,
            localOllamaUrl = p[Keys.OLLAMA_URL] ?: "http://10.0.2.2:11434",
            localOllamaModelId = p[Keys.OLLAMA_MODEL] ?: "qwen2.5:7b"
        )
    }

    suspend fun getSnapshot(): UserPreferences = preferencesFlow.first()

    suspend fun updateEnergyLevel(level: EnergyLevel) {
        context.dataStore.edit { it[Keys.ENERGY_LEVEL] = level.name }
    }

    suspend fun updateDualListNames(
        listOneTitle: String,
        listOneSubtitle: String,
        listTwoTitle: String,
        listTwoSubtitle: String
    ) {
        context.dataStore.edit {
            if (listOneTitle.isNotBlank()) it[Keys.LIST_ONE_TITLE] = listOneTitle.trim()
            if (listOneSubtitle.isNotBlank()) it[Keys.LIST_ONE_SUBTITLE] = listOneSubtitle.trim()
            if (listTwoTitle.isNotBlank()) it[Keys.LIST_TWO_TITLE] = listTwoTitle.trim()
            if (listTwoSubtitle.isNotBlank()) it[Keys.LIST_TWO_SUBTITLE] = listTwoSubtitle.trim()
        }
    }

    suspend fun updateScheduleSettings(
        timeZoneId: String,
        workStartHour: Int,
        workEndHour: Int,
        maxDailyFocusMinutes: Int,
        preferredBreakMinutes: Int,
        usePersianDigits: Boolean,
        ttsEnabled: Boolean
    ) {
        context.dataStore.edit {
            it[Keys.TIMEZONE] = timeZoneId.ifBlank { "Asia/Tehran" }
            it[Keys.WORK_START_HOUR] = workStartHour.coerceIn(5, 14)
            it[Keys.WORK_END_HOUR] = workEndHour.coerceIn(15, 23)
            it[Keys.MAX_FOCUS_MIN] = maxDailyFocusMinutes.coerceIn(60, 600)
            it[Keys.BREAK_MIN] = preferredBreakMinutes.coerceIn(5, 60)
            it[Keys.PERSIAN_DIGITS] = usePersianDigits
            it[Keys.TTS_ENABLED] = ttsEnabled
        }
    }

    suspend fun updateAiProviderConfig(
        activeProvider: AiProviderId,
        autoFailoverEnabled: Boolean,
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
        localOllamaModelId: String
    ) {
        context.dataStore.edit {
            it[Keys.ACTIVE_PROVIDER] = activeProvider.name
            it[Keys.AUTO_FAILOVER] = autoFailoverEnabled
            it[Keys.FIREBASE_ENABLED] = firebaseEnabled
            it[Keys.FIREBASE_MODEL] = firebaseModelId
            it[Keys.OPENROUTER_ENABLED] = openRouterEnabled
            it[Keys.OPENROUTER_KEY] = openRouterApiKey.trim()
            it[Keys.OPENROUTER_MODEL] = openRouterModelId.trim()
            it[Keys.NVIDIA_ENABLED] = nvidiaEnabled
            it[Keys.NVIDIA_KEY] = nvidiaApiKey.trim()
            it[Keys.NVIDIA_MODEL] = nvidiaModelId.trim()
            it[Keys.OLLAMA_ENABLED] = localOllamaEnabled
            it[Keys.OLLAMA_URL] = localOllamaUrl.trim().ifBlank { "http://10.0.2.2:11434" }
            it[Keys.OLLAMA_MODEL] = localOllamaModelId.trim().ifBlank { "qwen2.5:7b" }
        }
    }
}
