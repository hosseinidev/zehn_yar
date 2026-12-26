package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.ProviderDiagnosticReport
import com.example.core.data.db.TaskPriority
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.ReminderAlertMode
import com.example.core.data.prefs.UserPreferences
import com.example.core.data.repo.ReminderHealthReport
import com.example.core.time.JalaliCalendar
import com.example.reminders.ReminderCapabilities
import com.example.ui.theme.ClayAmbientBackground
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayTopBarColors
import com.example.ui.theme.clayBorder
import com.example.voice.OfflineModelDownloadState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    isSignedIn: Boolean,
    userEmail: String?,
    offlineModelState: OfflineModelDownloadState,
    reminderCapabilities: ReminderCapabilities = ReminderCapabilities(true, true, true),
    hasGuestDataToImport: Boolean = false,
    onImportGuestData: () -> Unit = {},
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    onSetOfflineDictationImmediate: (Boolean) -> Unit,
    onSelectActiveProviderImmediate: (AiProviderId) -> Unit,
    onDownloadOfflineVoice: () -> Unit,
    onDeleteOfflineVoice: () -> Unit,
    onFetchModels: suspend (AiProviderId, String, String) -> Result<List<String>>,
    onRequestNotificationPermission: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onOpenExactAlarmSettings: () -> Unit = {},
    onOpenBatteryOptimizationSettings: () -> Unit = {},
    onTestReminderNotification: () -> Unit = {},
    onSavePersonalizationSettings: (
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
    ) -> Unit,
    onSaveAlertSettings: (
        reminderAlertMode: ReminderAlertMode,
        reminderLeadMinutes: Int,
        quietHoursEnabled: Boolean,
        quietHoursStart: Int,
        quietHoursEnd: Int,
        customReminderMessage: String
    ) -> Unit,
    onSaveAiSettings: (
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
    ) -> Unit,
    onSaveScheduleSettings: (
        timeZoneId: String,
        workStart: Int,
        workEnd: Int,
        maxFocusMin: Int,
        breakMin: Int,
        persianDigits: Boolean,
        ttsEnabled: Boolean,
        autoSyncDeviceTimeZone: Boolean
    ) -> Unit,
    onClearAllLogs: () -> Unit,
    reminderHealthReport: ReminderHealthReport = ReminderHealthReport(),
    onOpenChannelSettings: (String) -> Unit = {},
    onScheduleRealTestReminder60s: () -> Unit = {},
    onCleanupTestReminders: () -> Unit = {},
    isTestingAiConnection: Boolean = false,
    lastAiDiagnosticReport: ProviderDiagnosticReport? = null,
    onSelectActiveProviderChecked: (suspend (AiProviderId) -> Result<Unit>)? = null,
    onSaveAiSettingsChecked: (suspend (
        AiProviderId, Boolean, Boolean, String, String, Boolean, String,
        Boolean, String, String, Boolean, String, String, Boolean, String, String
    ) -> Result<Unit>)? = null,
    onTestAiProviderConnection: (suspend (AiProviderId, UserPreferences) -> ProviderDiagnosticReport)? = null,
    onRestoreLastWorkingAiConfig: () -> Unit = {},
    onOpenFullScreenIntentSettings: () -> Unit = {},
    onOpenNotificationPolicySettings: () -> Unit = {},
    onTriggerFullScreenTestAlarm: () -> Unit = {},
    onSetAutoFailoverImmediate: ((Boolean) -> Unit)? = null,
    onSetTtsEnabledImmediate: ((Boolean) -> Unit)? = null,
    onSaveAiSettingsCheckedWithClear: (suspend (
        AiProviderId, Boolean, Boolean, String, String, Boolean, String,
        Boolean, String, String, Boolean, String, String, Boolean, String, String,
        Boolean, Boolean, Boolean
    ) -> Result<Unit>)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localSnackbar = remember { SnackbarHostState() }

    // Key each field independently so saving one section never resets unsaved edits in another!
    var fontScale by remember(prefs.fontScale) { mutableFloatStateOf(prefs.fontScale) }
    var heroTitle by remember(prefs.heroGreetingTitle) { mutableStateOf(prefs.heroGreetingTitle) }
    var heroSubtitle by remember(prefs.heroGreetingSubtitle) { mutableStateOf(prefs.heroGreetingSubtitle) }
    var listOneTitle by remember(prefs.listOneTitle) { mutableStateOf(prefs.listOneTitle) }
    var listTwoTitle by remember(prefs.listTwoTitle) { mutableStateOf(prefs.listTwoTitle) }

    var defaultPriority by remember(prefs.defaultTaskPriority) { mutableStateOf(prefs.defaultTaskPriority) }
    var prioritizeUrgentFirst by remember(prefs.prioritizeUrgentFirst) { mutableStateOf(prefs.prioritizeUrgentFirst) }
    var prioUrgentLabel by remember(prefs.priorityUrgentLabel) { mutableStateOf(prefs.priorityUrgentLabel) }
    var prioHighLabel by remember(prefs.priorityHighLabel) { mutableStateOf(prefs.priorityHighLabel) }
    var prioMediumLabel by remember(prefs.priorityMediumLabel) { mutableStateOf(prefs.priorityMediumLabel) }
    var prioLowLabel by remember(prefs.priorityLowLabel) { mutableStateOf(prefs.priorityLowLabel) }

    var alertMode by remember(prefs.reminderAlertMode) { mutableStateOf(prefs.reminderAlertMode) }
    var leadMinutes by remember(prefs.reminderLeadMinutes) { mutableIntStateOf(prefs.reminderLeadMinutes) }
    var quietEnabled by remember(prefs.quietHoursEnabled) { mutableStateOf(prefs.quietHoursEnabled) }
    var quietStart by remember(prefs.quietHoursStart) { mutableIntStateOf(prefs.quietHoursStart) }
    var quietEnd by remember(prefs.quietHoursEnd) { mutableIntStateOf(prefs.quietHoursEnd) }
    var customReminderMsg by remember(prefs.customReminderMessage) { mutableStateOf(prefs.customReminderMessage) }

    var preferOfflineDictation by remember(prefs.preferOfflineDictation) { mutableStateOf(prefs.preferOfflineDictation) }

    var activeProvider by remember(prefs.activeProvider) { mutableStateOf(prefs.activeProvider) }
    var autoFailover by remember(prefs.autoFailoverEnabled) { mutableStateOf(prefs.autoFailoverEnabled) }
    var geminiDirectEnabled by remember(prefs.geminiDirectEnabled) { mutableStateOf(prefs.geminiDirectEnabled) }
    var geminiDirectKey by remember(prefs.geminiDirectApiKey) { mutableStateOf(prefs.geminiDirectApiKey) }
    var geminiDirectModel by remember(prefs.geminiDirectModelId) { mutableStateOf(prefs.geminiDirectModelId) }
    var firebaseEnabled by remember(prefs.firebaseGeminiEnabled) { mutableStateOf(prefs.firebaseGeminiEnabled) }
    var firebaseModel by remember(prefs.firebaseModelId) { mutableStateOf(prefs.firebaseModelId) }
    var openRouterEnabled by remember(prefs.openRouterEnabled) { mutableStateOf(prefs.openRouterEnabled) }
    var openRouterKey by remember(prefs.openRouterApiKey) { mutableStateOf(prefs.openRouterApiKey) }
    var openRouterModel by remember(prefs.openRouterModelId) { mutableStateOf(prefs.openRouterModelId) }
    var nvidiaEnabled by remember(prefs.nvidiaEnabled) { mutableStateOf(prefs.nvidiaEnabled) }
    var nvidiaKey by remember(prefs.nvidiaApiKey) { mutableStateOf(prefs.nvidiaApiKey) }
    var nvidiaModel by remember(prefs.nvidiaModelId) { mutableStateOf(prefs.nvidiaModelId) }
    var ollamaEnabled by remember(prefs.localOllamaEnabled) { mutableStateOf(prefs.localOllamaEnabled) }
    var ollamaUrl by remember(prefs.localOllamaUrl) { mutableStateOf(prefs.localOllamaUrl) }
    var ollamaModel by remember(prefs.localOllamaModelId) { mutableStateOf(prefs.localOllamaModelId) }
    var clearGeminiKey by remember(prefs.geminiDirectApiKey) { mutableStateOf(false) }
    var clearOpenRouterKey by remember(prefs.openRouterApiKey) { mutableStateOf(false) }
    var clearNvidiaKey by remember(prefs.nvidiaApiKey) { mutableStateOf(false) }

    var autoSyncTz by remember(prefs.autoSyncDeviceTimeZone) { mutableStateOf(prefs.autoSyncDeviceTimeZone) }
    var timeZoneId by remember(prefs.timeZoneId) { mutableStateOf(prefs.timeZoneId) }
    var maxFocusMin by remember(prefs.maxDailyFocusMinutes) { mutableIntStateOf(prefs.maxDailyFocusMinutes) }
    var persianDigits by remember(prefs.usePersianDigits) { mutableStateOf(prefs.usePersianDigits) }
    var ttsEnabled by remember(prefs.ttsEnabled) { mutableStateOf(prefs.ttsEnabled) }

    var isSigningIn by remember { mutableStateOf(false) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }

    fun showLocalToast(msg: String) {
        scope.launch { localSnackbar.showSnackbar(msg) }
    }

    fun buildCandidateAiPrefs(targetProvider: AiProviderId = activeProvider): UserPreferences = prefs.copy(
        activeProvider = targetProvider,
        autoFailoverEnabled = autoFailover,
        geminiDirectEnabled = geminiDirectEnabled,
        geminiDirectApiKey = geminiDirectKey.trim(),
        geminiDirectModelId = geminiDirectModel.trim().ifBlank { "gemini-2.5-flash" },
        firebaseGeminiEnabled = firebaseEnabled,
        firebaseModelId = firebaseModel.trim().ifBlank { "gemini-4-hydrogen" },
        openRouterEnabled = openRouterEnabled,
        openRouterApiKey = openRouterKey.trim(),
        openRouterModelId = openRouterModel.trim(),
        nvidiaEnabled = nvidiaEnabled,
        nvidiaApiKey = nvidiaKey.trim(),
        nvidiaModelId = nvidiaModel.trim(),
        localOllamaEnabled = ollamaEnabled,
        localOllamaUrl = ollamaUrl.trim().ifBlank { "http://10.0.2.2:11434" },
        localOllamaModelId = ollamaModel.trim().ifBlank { "qwen2.5:7b" }
    )

    fun saveAllSections() {
        onSetOfflineDictationImmediate(preferOfflineDictation)
        onSavePersonalizationSettings(
            fontScale, heroTitle, heroSubtitle, listOneTitle, listTwoTitle,
            defaultPriority, prioritizeUrgentFirst,
            prioUrgentLabel, prioHighLabel, prioMediumLabel, prioLowLabel
        )
        onSaveAlertSettings(
            alertMode, leadMinutes, quietEnabled, quietStart, quietEnd, customReminderMsg
        )
        onSaveScheduleSettings(
            if (autoSyncTz) JalaliCalendar.deviceZoneId() else timeZoneId,
            prefs.workStartHour,
            prefs.workEndHour,
            maxFocusMin,
            prefs.preferredBreakMinutes,
            persianDigits,
            ttsEnabled,
            autoSyncTz
        )
        val checkedSaverWithClear = onSaveAiSettingsCheckedWithClear
        val checkedSaver = onSaveAiSettingsChecked
        if (checkedSaverWithClear != null) {
            scope.launch {
                val res = checkedSaverWithClear(
                    activeProvider, autoFailover,
                    geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                    firebaseEnabled, firebaseModel,
                    openRouterEnabled, openRouterKey, openRouterModel,
                    nvidiaEnabled, nvidiaKey, nvidiaModel,
                    ollamaEnabled, ollamaUrl, ollamaModel,
                    clearGeminiKey, clearOpenRouterKey, clearNvidiaKey
                )
                if (res.isSuccess) {
                    clearGeminiKey = false
                    clearOpenRouterKey = false
                    clearNvidiaKey = false
                }
                showLocalToast(
                    res.fold(
                        onSuccess = { "تمام تنظیمات با موفقیت ذخیره و اعمال شد." },
                        onFailure = { "بخش عمومی ذخیره شد، اما تنظیمات هوش مصنوعی خطا داشت: ${it.message.orEmpty()}" }
                    )
                )
            }
        } else if (checkedSaver != null) {
            scope.launch {
                val res = checkedSaver(
                    activeProvider, autoFailover,
                    geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                    firebaseEnabled, firebaseModel,
                    openRouterEnabled, openRouterKey, openRouterModel,
                    nvidiaEnabled, nvidiaKey, nvidiaModel,
                    ollamaEnabled, ollamaUrl, ollamaModel
                )
                showLocalToast(
                    res.fold(
                        onSuccess = { "تمام تنظیمات با موفقیت ذخیره و اعمال شد." },
                        onFailure = { "بخش عمومی ذخیره شد، اما تنظیمات هوش مصنوعی خطا داشت: ${it.message.orEmpty()}" }
                    )
                )
            }
        } else {
            onSaveAiSettings(
                activeProvider, autoFailover,
                geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                firebaseEnabled, firebaseModel,
                openRouterEnabled, openRouterKey, openRouterModel,
                nvidiaEnabled, nvidiaKey, nvidiaModel,
                ollamaEnabled, ollamaUrl, ollamaModel
            )
            showLocalToast("تمام تنظیمات ذخیره و اعمال شد.")
        }
    }

    ClayAmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            snackbarHost = { SnackbarHost(localSnackbar) },
            topBar = {
                TopAppBar(
                    colors = ClayTopBarColors(),
                    title = {
                        Text(
                            "تنظیمات و شخصی‌سازی",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "بازگشت",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = { saveAllSections() },
                            modifier = Modifier.testTag("top_save_all_settings_button")
                        ) {
                            Text(
                                "ذخیره همه",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .testTag("settings_lazy_column"),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 0. Optional Google Cloud Sync & Account Card
            item {
                ClayCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (isSignedIn) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("همگام‌سازی ابری فعال است", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = userEmail?.takeIf { it.isNotBlank() } ?: "کاربر متصل با حساب گوگل",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (hasGuestDataToImport) {
                                Button(
                                    onClick = onImportGuestData,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("import_guest_data_button")
                                ) {
                                    Text("انتقال داده‌های محلی قبلی به این حساب")
                                }
                            }
                            OutlinedButton(
                                onClick = onSignOut,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("sign_out_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("خروج از حساب کاربری (بازگشت به حالت محلی)")
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("حالت محلی (ذخیره روی دستگاه)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "داده‌ها در گوشی شما ماندگارند؛ برای پشتیبان‌گیری ابری می‌توانید به صورت اختیاری وارد گوگل شوید.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (authErrorMessage != null) {
                                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                                    Text(
                                        text = authErrorMessage.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (isSigningIn) return@Button
                                    isSigningIn = true
                                    authErrorMessage = null
                                    scope.launch {
                                        val res = signInWithGoogleInteractive(context)
                                        isSigningIn = false
                                        res.onFailure { authErrorMessage = it.message }
                                    }
                                },
                                enabled = !isSigningIn,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("optional_google_sign_in_button")
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("در حال اتصال به گوگل...")
                                } else {
                                    Text("ورود اختیاری با گوگل برای ذخیره ابری")
                                }
                            }
                        }
                    }
                }
            }

            // 1. Font Scale, Appearance & Custom Text Card
            item {
                ClayCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.FormatSize, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "اندازه متن، ظاهر و متون دلخواه",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        val pct = (fontScale * 100).roundToInt()
                        val pctText = if (persianDigits) JalaliCalendar.toPersianDigits(pct.toString()) else pct.toString()
                        Text(
                            "مقیاس اندازه متن کل برنامه: ${pctText}٪",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0.85f to "کوچک (۸۵٪)",
                                1.00f to "معمولی (۱۰۰٪)",
                                1.15f to "بزرگ (۱۱۵٪)",
                                1.30f to "خیلی بزرگ (۱۳۰٪)"
                            ).forEach { (scaleVal, label) ->
                                FilterChip(
                                    selected = kotlin.math.abs(fontScale - scaleVal) < 0.03f,
                                    onClick = { fontScale = scaleVal },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("font_preset_${(scaleVal * 100).roundToInt()}")
                                )
                            }
                        }
                        Slider(
                            value = fontScale,
                            onValueChange = { fontScale = (it * 20f).roundToInt() / 20f },
                            valueRange = 0.85f..1.40f
                        )
                        ClayInsetWell(
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "پیش‌نمایش متن فارسی: ذهن‌یار کمک می‌کند کارهای امروز را آرام و بدون شلوغی پیش ببری.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(14.dp)
                            )
                        }

                        OutlinedTextField(
                            value = heroTitle,
                            onValueChange = { heroTitle = it },
                            label = { Text("تیتر خوش‌آمد صفحه اصلی") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = heroSubtitle,
                            onValueChange = { heroSubtitle = it },
                            label = { Text("زیرتیتر انگیزشی صفحه اصلی") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = listOneTitle,
                            onValueChange = { listOneTitle = it },
                            label = { Text("نام فهرست اول") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = listTwoTitle,
                            onValueChange = { listTwoTitle = it },
                            label = { Text("نام فهرست دوم") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text("اولویت پیش‌فرض و برچسب‌های اولویت:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TaskPriority.entries.forEach { p ->
                                FilterChip(
                                    selected = defaultPriority == p,
                                    onClick = { defaultPriority = p },
                                    label = { Text(p.labelFa) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "نمایش کارهای فوری در بالای فهرست",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = prioritizeUrgentFirst, onCheckedChange = { prioritizeUrgentFirst = it })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = prioUrgentLabel,
                                onValueChange = { prioUrgentLabel = it },
                                label = { Text("برچسب فوری") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = prioHighLabel,
                                onValueChange = { prioHighLabel = it },
                                label = { Text("برچسب بالا") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = prioMediumLabel,
                                onValueChange = { prioMediumLabel = it },
                                label = { Text("برچسب متوسط") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = prioLowLabel,
                                onValueChange = { prioLowLabel = it },
                                label = { Text("برچسب عادی") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Button(
                            onClick = {
                                onSavePersonalizationSettings(
                                    fontScale, heroTitle, heroSubtitle, listOneTitle, listTwoTitle,
                                    defaultPriority, prioritizeUrgentFirst,
                                    prioUrgentLabel, prioHighLabel, prioMediumLabel, prioLowLabel
                                )
                                showLocalToast("ظاهر، اندازه متن و اولویت‌ها ذخیره شد.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("save_personalization_settings_button")
                        ) {
                            Text("ذخیره ظاهر و اندازه متن")
                        }
                    }
                }
            }

            // 2. Offline Persian Voice Recognition (Vosk) & TTS Card
            item {
                ClayCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "تشخیص گفتار آفلاین فارسی و خوانش صوتی",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "حالت پیش‌فرض دیکته آفلاین",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "با فعال‌سازی، میکروفون دستیار فوراً با مدل آفلاین ذخیره می‌شود.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = preferOfflineDictation,
                                onCheckedChange = { checked ->
                                    preferOfflineDictation = checked
                                    onSetOfflineDictationImmediate(checked)
                                    showLocalToast(
                                        if (checked) "حالت تشخیص گفتار آفلاین فعال و ذخیره شد."
                                        else "حالت صوت هوشمند ابری ذخیره شد."
                                    )
                                },
                                modifier = Modifier.testTag("settings_offline_voice_switch")
                            )
                        }

                        when (offlineModelState) {
                            OfflineModelDownloadState.NotDownloaded -> {
                                Button(
                                    onClick = onDownloadOfflineVoice,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("settings_download_offline_voice_button")
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("دانلود مدل تشخیص گفتار فارسی آفلاین (Vosk ~۴۵MB)")
                                }
                            }
                            is OfflineModelDownloadState.Downloading -> {
                                val progText = if (persianDigits) {
                                    JalaliCalendar.toPersianDigits(offlineModelState.progressPercent.toString())
                                } else {
                                    offlineModelState.progressPercent.toString()
                                }
                                Text(
                                    text = "در حال دانلود مدل فارسی: ${progText}٪",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                LinearProgressIndicator(
                                    progress = { (offlineModelState.progressPercent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OfflineModelDownloadState.Extracting -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text("در حال استخراج مدل فارسی آفلاین...", color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                            is OfflineModelDownloadState.Ready -> {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                        Text(
                                            "مدل فارسی آفلاین نصب و آماده است",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onDeleteOfflineVoice,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("حذف")
                                    }
                                }
                            }
                            is OfflineModelDownloadState.Error -> {
                                Text(offlineModelState.messageFa, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                OutlinedButton(
                                    onClick = onDownloadOfflineVoice,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                ) {
                                    Text("تلاش مجدد دانلود مدل فارسی")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "خواندن خودکار پاسخ دستیار (صدای فارسی)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = ttsEnabled,
                                onCheckedChange = { checked ->
                                    ttsEnabled = checked
                                    val immediateTts = onSetTtsEnabledImmediate
                                    if (immediateTts != null) {
                                        immediateTts(checked)
                                    } else {
                                        onSaveScheduleSettings(
                                            prefs.timeZoneId,
                                            prefs.workStartHour,
                                            prefs.workEndHour,
                                            prefs.maxDailyFocusMinutes,
                                            prefs.preferredBreakMinutes,
                                            prefs.usePersianDigits,
                                            checked,
                                            prefs.autoSyncDeviceTimeZone
                                        )
                                    }
                                    showLocalToast(
                                        if (checked) "خواندن خودکار پاسخ‌ها فعال و ذخیره شد."
                                        else "خواندن خودکار پاسخ‌ها غیرفعال و ذخیره شد."
                                    )
                                },
                                modifier = Modifier.testTag("settings_tts_switch")
                            )
                        }
                    }
                }
            }

            // 3. Alerts, Lead Time & Quiet Hours Card
            item {
                ClayCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                "نوع هشدار، ساعات سکوت و یادآورها",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Text("نوع هشدار یادآوری:", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReminderAlertMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = alertMode == mode,
                                    onClick = { alertMode = mode },
                                    label = { Text(mode.labelFa) },
                                    modifier = Modifier.testTag("alert_mode_${mode.name}")
                                )
                            }
                        }
                        Text(alertMode.descFa, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        Text("زمان هشدار پیش از موعد کار:", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                0 to "سرتایم",
                                10 to "۱۰ دقیقه قبل",
                                15 to "۱۵ دقیقه قبل",
                                30 to "۳۰ دقیقه قبل",
                                60 to "۱ ساعت قبل"
                            ).forEach { (mins, label) ->
                                FilterChip(
                                    selected = leadMinutes == mins,
                                    onClick = { leadMinutes = mins },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "حالت ساعات سکوت شبانه (بی‌صدا در خواب)",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = quietEnabled, onCheckedChange = { quietEnabled = it })
                        }

                        if (quietEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("شروع سکوت:", style = MaterialTheme.typography.labelMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(22, 23, 0).forEach { h ->
                                        val hStr = "%02d:00".format(h)
                                        FilterChip(
                                            selected = quietStart == h,
                                            onClick = { quietStart = h },
                                            label = { Text(if (persianDigits) JalaliCalendar.toPersianDigits(hStr) else hStr) }
                                        )
                                    }
                                }
                                Text("پایان سکوت:", style = MaterialTheme.typography.labelMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(6, 7, 8).forEach { h ->
                                        val hStr = "%02d:00".format(h)
                                        FilterChip(
                                            selected = quietEnd == h,
                                            onClick = { quietEnd = h },
                                            label = { Text(if (persianDigits) JalaliCalendar.toPersianDigits(hStr) else hStr) }
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = customReminderMsg,
                            onValueChange = { customReminderMsg = it },
                            label = { Text("متن پیش‌فرض پیام هشدار") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // 14-point Reminder Health Dashboard & 60s Real Test Alarm (`BUG-P4-04`)
                        ClayInsetWell(
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lockscreen_diagnostics_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "سلامت سیستم یادآوری و آزمایش زنگ",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Bold
                                )
                                CapabilityStatusRow(
                                    title = "مجوز نمایش اعلان‌ها (POST_NOTIFICATIONS)",
                                    ready = reminderHealthReport.postNotificationsGranted && reminderCapabilities.postNotificationsGranted,
                                    actionLabel = "فعال‌سازی",
                                    onFix = {
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                            !(reminderHealthReport.postNotificationsGranted && reminderCapabilities.postNotificationsGranted)
                                        ) {
                                            onRequestNotificationPermission()
                                        } else {
                                            onOpenNotificationSettings()
                                        }
                                    }
                                )
                                CapabilityStatusRow(
                                    title = "اعلان‌های برنامه در سیستم",
                                    ready = reminderHealthReport.appNotificationsEnabled,
                                    actionLabel = "تنظیمات اعلان",
                                    onFix = onOpenNotificationSettings
                                )
                                CapabilityStatusRow(
                                    title = "مجوز آلارم دقیق در حالت خواب دستگاه",
                                    ready = reminderHealthReport.exactAlarmsAllowed && reminderCapabilities.exactAlarmsAllowed,
                                    actionLabel = "باز کردن تنظیمات",
                                    onFix = onOpenExactAlarmSettings
                                )
                                CapabilityStatusRow(
                                    title = "آزادی از محدودیت بهینه‌سازی باتری",
                                    ready = reminderHealthReport.batteryOptimizationIgnored && reminderCapabilities.batteryOptimizationIgnored,
                                    actionLabel = "تنظیم باتری",
                                    onFix = onOpenBatteryOptimizationSettings
                                )
                                CapabilityStatusRow(
                                    title = "مجوز نمایش تمام‌صفحه روی صفحه قفل",
                                    ready = reminderHealthReport.fullScreenIntentAllowed && reminderCapabilities.fullScreenIntentAllowed,
                                    actionLabel = "اجازه نمایش تمام‌صفحه",
                                    onFix = onOpenFullScreenIntentSettings
                                )
                                CapabilityStatusRow(
                                    title = "اجازه عبور آلارم فوری از مزاحم‌نشوید (DND)",
                                    ready = reminderHealthReport.notificationPolicyAccessGranted && reminderCapabilities.notificationPolicyAccessGranted,
                                    actionLabel = "تنظیم DND",
                                    onFix = onOpenNotificationPolicySettings
                                )

                                Text(
                                    text = "وضعیت ساعات سکوت: " +
                                        if (reminderHealthReport.isInQuietHoursNow) {
                                            "هم‌اکنون در ساعت سکوت (${reminderHealthReport.quietHoursRangeFa})"
                                        } else {
                                            "غیرفعال در این لحظه (${reminderHealthReport.quietHoursRangeFa.ifBlank { "تنظیم نشده" }})"
                                        },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (reminderHealthReport.isInQuietHoursNow) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )

                                if (reminderHealthReport.channelStatuses.isNotEmpty()) {
                                    Text(
                                        text = "وضعیت کانال‌های اعلان:",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    reminderHealthReport.channelStatuses.forEach { ch ->
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = when {
                                                        ch.userMuted ->
                                                            "${ch.nameFa}: مسدودشده توسط کاربر — از تنظیمات کانال فعال کن"
                                                        ch.isBlocked ->
                                                            "${ch.nameFa}: مسدود/بی‌صدا"
                                                        ch.migratedFromChannelId != null ->
                                                            "${ch.nameFa}: فعال (اهمیت ${ch.importance}) • نسخه ${ch.channelId}"
                                                        else ->
                                                            "${ch.nameFa}: فعال (اهمیت ${ch.importance})"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (ch.isBlocked || ch.userMuted) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                                TextButton(
                                                    onClick = { onOpenChannelSettings(ch.channelId) },
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("channel_settings_button_${ch.channelId}")
                                                ) {
                                                    Text("تنظیم کانال")
                                                }
                                            }
                                            if (ch.migratedFromChannelId != null && ch.mismatchReasonFa.isNotBlank()) {
                                                Text(
                                                    text = "مهاجرت از ${ch.migratedFromChannelId}: ${ch.mismatchReasonFa}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }

                                val nowHealth = System.currentTimeMillis()
                                val fmtTime: (Long?) -> String = { ts ->
                                    if (ts == null || ts <= 0L) "هنوز ثبت نشده"
                                    else JalaliCalendar.formatRelativeDateTimeFa(ts, nowHealth, prefs.timeZoneId, persianDigits)
                                }
                                Text(
                                    text = "آخرین زمان‌بندی: ${fmtTime(reminderHealthReport.lastReminderScheduledAtUtc)} (" +
                                        (if (reminderHealthReport.lastReminderScheduleExact) "دقیق" else "تقریبی") + ")",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (reminderHealthReport.lastReminderScheduleExact) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                                if (reminderHealthReport.lastReminderScheduleError.isNotBlank()) {
                                    Text(
                                        text = "آخرین خطای زمان‌بندی: ${reminderHealthReport.lastReminderScheduleError}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Text(
                                    text = "آخرین اجرا (Trigger): ${fmtTime(reminderHealthReport.lastReminderTriggeredAtUtc)} | آخرین درخواست اعلان: ${fmtTime(reminderHealthReport.lastNotificationRequestedAtUtc)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val fsiTelemetryText = when {
                                    reminderHealthReport.lastNotificationRequestedAtUtc == null &&
                                        reminderHealthReport.fsiDeniedReason.isBlank() ->
                                        "آخرین آلارم: هنوز اجرا نشده"
                                    reminderHealthReport.fsiUsed ->
                                        "آخرین آلارم: تمام‌صفحه فعال"
                                    else -> {
                                        val reason = reminderHealthReport.fsiDeniedReason.ifBlank { "غیرفعال یا بدون مجوز" }
                                        "آخرین آلارم: تمام‌صفحه رد شد ($reason)"
                                    }
                                }
                                Text(
                                    text = fsiTelemetryText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        reminderHealthReport.fsiUsed -> MaterialTheme.colorScheme.primary
                                        reminderHealthReport.lastNotificationRequestedAtUtc != null ||
                                            reminderHealthReport.fsiDeniedReason.isNotBlank() ->
                                            MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("health_last_alarm_fsi_status")
                                )
                                if (reminderHealthReport.lastNotificationChannelId.isNotBlank()) {
                                    Text(
                                        text = "آخرین کانال اعلان: ${reminderHealthReport.lastNotificationChannelId}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (reminderHealthReport.lastNotificationSkipReasonFa.isNotBlank()) {
                                    Text(
                                        text = "دلیل رد/عدم نمایش اعلان: ${reminderHealthReport.lastNotificationSkipReasonFa}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                val nextRemText = if (reminderHealthReport.nextUpcomingReminderAtUtc != null) {
                                    "${reminderHealthReport.nextUpcomingReminderTitle} (${fmtTime(reminderHealthReport.nextUpcomingReminderAtUtc)})"
                                } else {
                                    "یادآور فعالی در پیش نیست"
                                }
                                val activeRemCount = if (persianDigits) {
                                    JalaliCalendar.toPersianDigits(reminderHealthReport.activeUserReminderCount.toString())
                                } else {
                                    reminderHealthReport.activeUserReminderCount.toString()
                                }
                                Text(
                                    text = "یادآورهای فعال کاربر: $activeRemCount | بعدی: $nextRemText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (reminderHealthReport.failedReminderScheduleCount > 0) {
                                    val failedCount = if (persianDigits) {
                                        JalaliCalendar.toPersianDigits(reminderHealthReport.failedReminderScheduleCount.toString())
                                    } else {
                                        reminderHealthReport.failedReminderScheduleCount.toString()
                                    }
                                    Text(
                                        text = "تعداد آلارم‌های نیازمند زمان‌بندی مجدد (FAILED): $failedCount",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                OutlinedButton(
                                    onClick = onTestReminderNotification,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("test_reminder_notification_button")
                                ) {
                                    Icon(Icons.Rounded.Alarm, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("ارسال اعلان آزمایشی یادآور")
                                }

                                OutlinedButton(
                                    onClick = onScheduleRealTestReminder60s,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("schedule_real_test_reminder_button")
                                ) {
                                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("آزمایش واقعی یادآور زمان‌بندی‌شده (۶۰ ثانیه)")
                                }

                                OutlinedButton(
                                    onClick = onTriggerFullScreenTestAlarm,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("test_fullscreen_alarm_receiver_button")
                                ) {
                                    Icon(Icons.Rounded.Alarm, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("تست آلارم تمام‌صفحه")
                                }

                                if (reminderHealthReport.activeTestReminderCount > 0) {
                                    val testRemCount = if (persianDigits) {
                                        JalaliCalendar.toPersianDigits(reminderHealthReport.activeTestReminderCount.toString())
                                    } else {
                                        reminderHealthReport.activeTestReminderCount.toString()
                                    }
                                    TextButton(
                                        onClick = onCleanupTestReminders,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("cleanup_test_reminders_button")
                                    ) {
                                        Text("پاک کردن آزمایش‌ها ($testRemCount)")
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                onSaveAlertSettings(
                                    alertMode, leadMinutes, quietEnabled, quietStart, quietEnd, customReminderMsg
                                )
                                showLocalToast("تنظیمات هشدارها ذخیره شد.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("save_alert_settings_button")
                        ) {
                            Text("ذخیره تنظیمات هشدار")
                        }
                    }
                }
            }

            // 4. AI Providers, Live Model Fetch, Connection Diagnostics & Keystore Security
            settingsAiProvidersSection(
                activeProvider = activeProvider,
                onSelectActiveProvider = { pid ->
                    val checkedSelector = onSelectActiveProviderChecked
                    if (checkedSelector != null) {
                        scope.launch {
                            val res = checkedSelector(pid)
                            res.onSuccess {
                                activeProvider = pid
                            }
                            showLocalToast(
                                res.fold(
                                    onSuccess = { "ارائه‌دهنده اصلی روی «${pid.displayNameFa}» ذخیره شد." },
                                    onFailure = { it.message ?: "پیش از فعال‌سازی، تنظیمات «${pid.displayNameFa}» را تکمیل و ذخیره کن." }
                                )
                            )
                        }
                    } else {
                        activeProvider = pid
                        onSelectActiveProviderImmediate(pid)
                        showLocalToast("ارائه‌دهنده اصلی روی «${pid.displayNameFa}» تغییر یافت.")
                    }
                },
                autoFailover = autoFailover,
                onAutoFailoverChange = { enabled ->
                    autoFailover = enabled
                    onSetAutoFailoverImmediate?.invoke(enabled)
                },
                geminiDirectEnabled = geminiDirectEnabled,
                onGeminiDirectEnabledChange = { geminiDirectEnabled = it },
                geminiDirectKey = geminiDirectKey,
                onGeminiDirectKeyChange = {
                    geminiDirectKey = it
                    if (it.isNotBlank()) clearGeminiKey = false
                },
                geminiDirectModel = geminiDirectModel,
                onGeminiDirectModelChange = { geminiDirectModel = it },
                firebaseEnabled = firebaseEnabled,
                onFirebaseEnabledChange = { firebaseEnabled = it },
                firebaseModel = firebaseModel,
                onFirebaseModelChange = { firebaseModel = it },
                openRouterEnabled = openRouterEnabled,
                onOpenRouterEnabledChange = { openRouterEnabled = it },
                openRouterKey = openRouterKey,
                onOpenRouterKeyChange = {
                    openRouterKey = it
                    if (it.isNotBlank()) clearOpenRouterKey = false
                },
                openRouterModel = openRouterModel,
                onOpenRouterModelChange = { openRouterModel = it },
                nvidiaEnabled = nvidiaEnabled,
                onNvidiaEnabledChange = { nvidiaEnabled = it },
                nvidiaKey = nvidiaKey,
                onNvidiaKeyChange = {
                    nvidiaKey = it
                    if (it.isNotBlank()) clearNvidiaKey = false
                },
                nvidiaModel = nvidiaModel,
                onNvidiaModelChange = { nvidiaModel = it },
                ollamaEnabled = ollamaEnabled,
                onOllamaEnabledChange = { ollamaEnabled = it },
                ollamaUrl = ollamaUrl,
                onOllamaUrlChange = { ollamaUrl = it },
                ollamaModel = ollamaModel,
                onOllamaModelChange = { ollamaModel = it },
                onFetchModels = onFetchModels,
                onSaveAiClick = {
                    val checkedSaverWithClear = onSaveAiSettingsCheckedWithClear
                    val checkedSaver = onSaveAiSettingsChecked
                    if (checkedSaverWithClear != null) {
                        scope.launch {
                            val res = checkedSaverWithClear(
                                activeProvider, autoFailover,
                                geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                                firebaseEnabled, firebaseModel,
                                openRouterEnabled, openRouterKey, openRouterModel,
                                nvidiaEnabled, nvidiaKey, nvidiaModel,
                                ollamaEnabled, ollamaUrl, ollamaModel,
                                clearGeminiKey, clearOpenRouterKey, clearNvidiaKey
                            )
                            if (res.isSuccess) {
                                clearGeminiKey = false
                                clearOpenRouterKey = false
                                clearNvidiaKey = false
                            }
                            showLocalToast(
                                res.fold(
                                    onSuccess = { "تنظیمات هوش مصنوعی با امنیت ذخیره شد." },
                                    onFailure = { it.message ?: "ذخیره تنظیمات هوش مصنوعی ناموفق بود." }
                                )
                            )
                        }
                    } else if (checkedSaver != null) {
                        scope.launch {
                            val res = checkedSaver(
                                activeProvider, autoFailover,
                                geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                                firebaseEnabled, firebaseModel,
                                openRouterEnabled, openRouterKey, openRouterModel,
                                nvidiaEnabled, nvidiaKey, nvidiaModel,
                                ollamaEnabled, ollamaUrl, ollamaModel
                            )
                            showLocalToast(
                                res.fold(
                                    onSuccess = { "تنظیمات هوش مصنوعی با امنیت ذخیره شد." },
                                    onFailure = { it.message ?: "ذخیره تنظیمات هوش مصنوعی ناموفق بود." }
                                )
                            )
                        }
                    } else {
                        onSaveAiSettings(
                            activeProvider, autoFailover,
                            geminiDirectEnabled, geminiDirectKey, geminiDirectModel,
                            firebaseEnabled, firebaseModel,
                            openRouterEnabled, openRouterKey, openRouterModel,
                            nvidiaEnabled, nvidiaKey, nvidiaModel,
                            ollamaEnabled, ollamaUrl, ollamaModel
                        )
                        showLocalToast("تنظیمات هوش مصنوعی ذخیره شد.")
                    }
                },
                isTestingConnection = isTestingAiConnection,
                lastDiagnosticReport = lastAiDiagnosticReport,
                lastKnownWorkingConfig = prefs.lastKnownWorkingAiConfig,
                onTestConnectionClick = {
                    val tester = onTestAiProviderConnection ?: return@settingsAiProvidersSection
                    val candidate = buildCandidateAiPrefs(activeProvider)
                    scope.launch {
                        val report = tester(activeProvider, candidate)
                        showLocalToast(report.summaryFa)
                    }
                },
                onRestoreLastWorkingClick = {
                    onRestoreLastWorkingAiConfig()
                    showLocalToast("درخواست بازیابی آخرین تنظیمات سالم ارسال شد.")
                },
                clearGeminiKeyPending = clearGeminiKey,
                onClearGeminiKey = {
                    geminiDirectKey = ""
                    clearGeminiKey = true
                    showLocalToast("کلید Gemini آماده حذف شد؛ برای اعمال نهایی «ذخیره» را بزن.")
                },
                clearOpenRouterKeyPending = clearOpenRouterKey,
                onClearOpenRouterKey = {
                    openRouterKey = ""
                    clearOpenRouterKey = true
                    showLocalToast("کلید OpenRouter آماده حذف شد؛ برای اعمال نهایی «ذخیره» را بزن.")
                },
                clearNvidiaKeyPending = clearNvidiaKey,
                onClearNvidiaKey = {
                    nvidiaKey = ""
                    clearNvidiaKey = true
                    showLocalToast("کلید NVIDIA آماده حذف شد؛ برای اعمال نهایی «ذخیره» را بزن.")
                },
                hasSavedGeminiKey = prefs.geminiDirectApiKey.isNotBlank(),
                hasSavedOpenRouterKey = prefs.openRouterApiKey.isNotBlank(),
                hasSavedNvidiaKey = prefs.nvidiaApiKey.isNotBlank()
            )

            // 5. Jalali, TimeZone (Auto DST) & ADHD Capacity
            item {
                ClayCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "تقویم شمسی، منطقه زمانی و ظرفیت روزانه",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "هماهنگی خودکار با منطقه زمانی دستگاه (DST)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium
                                )
                                val effectiveTz = if (autoSyncTz) JalaliCalendar.deviceZoneId() else timeZoneId
                                Text(
                                    text = JalaliCalendar.formatZoneSummaryFa(effectiveTz, usePersianDigits = persianDigits),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Switch(
                                checked = autoSyncTz,
                                onCheckedChange = { checked ->
                                    autoSyncTz = checked
                                    if (checked) {
                                        timeZoneId = JalaliCalendar.deviceZoneId()
                                    }
                                },
                                modifier = Modifier.testTag("settings_auto_timezone_switch")
                            )
                        }

                        if (!autoSyncTz) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    "Asia/Tehran" to "تهران",
                                    "Europe/Berlin" to "برلین / اروپا",
                                    "America/New_York" to "نیویورک",
                                    "UTC" to "UTC"
                                ).forEach { (tz, label) ->
                                    FilterChip(
                                        selected = timeZoneId == tz,
                                        onClick = { timeZoneId = tz },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }

                        Text("حداکثر تمرکز روزانه:", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(120 to "۲ ساعت", 180 to "۳ ساعت", 240 to "۴ ساعت", 360 to "۶ ساعت").forEach { (m, label) ->
                                FilterChip(
                                    selected = maxFocusMin == m,
                                    onClick = { maxFocusMin = m },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "نمایش اعداد فارسی (۰۱۲۳)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Switch(checked = persianDigits, onCheckedChange = { persianDigits = it })
                        }

                        Button(
                            onClick = {
                                onSaveScheduleSettings(
                                    if (autoSyncTz) JalaliCalendar.deviceZoneId() else timeZoneId,
                                    prefs.workStartHour,
                                    prefs.workEndHour,
                                    maxFocusMin,
                                    prefs.preferredBreakMinutes,
                                    persianDigits,
                                    ttsEnabled,
                                    autoSyncTz
                                )
                                showLocalToast("تنظیمات زمان‌بندی ذخیره شد.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("save_schedule_settings_button")
                        ) {
                            Text("ذخیره تنظیمات زمان‌بندی")
                        }
                    }
                }
            }

            // 6. Save All + Clear Logs
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 860.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { saveAllSections() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("save_all_settings_button")
                    ) {
                        Text("ذخیره تمام تنظیمات")
                    }
                    OutlinedButton(
                        onClick = onClearAllLogs,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("پاک‌سازی تاریخچه گفتگو و حافظه محلی")
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
        }
    }
}

@Composable
private fun CapabilityStatusRow(
    title: String,
    ready: Boolean,
    actionLabel: String,
    onFix: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        if (ready) {
            Text(
                text = "آماده",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold
            )
        } else {
            TextButton(
                onClick = onFix,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(actionLabel)
            }
        }
    }
}
