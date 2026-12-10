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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiModelCatalog
import com.example.core.data.prefs.AiProviderId
import com.example.core.data.prefs.UserPreferences
import com.example.ui.theme.auroraCardBorder
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    isSignedIn: Boolean,
    userEmail: String?,
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    onSaveAiSettings: (
        activeProvider: AiProviderId,
        autoFailover: Boolean,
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
        ttsEnabled: Boolean
    ) -> Unit,
    onClearAllLogs: () -> Unit
) {
    var activeProvider by remember(prefs) { mutableStateOf(prefs.activeProvider) }
    var autoFailover by remember(prefs) { mutableStateOf(prefs.autoFailoverEnabled) }
    var firebaseEnabled by remember(prefs) { mutableStateOf(prefs.firebaseGeminiEnabled) }
    var firebaseModel by remember(prefs) { mutableStateOf(prefs.firebaseModelId) }
    var openRouterEnabled by remember(prefs) { mutableStateOf(prefs.openRouterEnabled) }
    var openRouterKey by remember(prefs) { mutableStateOf(prefs.openRouterApiKey) }
    var openRouterModel by remember(prefs) { mutableStateOf(prefs.openRouterModelId) }
    var nvidiaEnabled by remember(prefs) { mutableStateOf(prefs.nvidiaEnabled) }
    var nvidiaKey by remember(prefs) { mutableStateOf(prefs.nvidiaApiKey) }
    var nvidiaModel by remember(prefs) { mutableStateOf(prefs.nvidiaModelId) }
    var ollamaEnabled by remember(prefs) { mutableStateOf(prefs.localOllamaEnabled) }
    var ollamaUrl by remember(prefs) { mutableStateOf(prefs.localOllamaUrl) }
    var ollamaModel by remember(prefs) { mutableStateOf(prefs.localOllamaModelId) }

    var timeZoneId by remember(prefs) { mutableStateOf(prefs.timeZoneId) }
    var maxFocusMin by remember(prefs) { mutableIntStateOf(prefs.maxDailyFocusMinutes) }
    var persianDigits by remember(prefs) { mutableStateOf(prefs.usePersianDigits) }
    var ttsEnabled by remember(prefs) { mutableStateOf(prefs.ttsEnabled) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSigningIn by remember { mutableStateOf(false) }
    var authErrorMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("تنظیمات و پشتیبان‌گیری ابری") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "بازگشت")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 0. Optional Google Cloud Sync & Account Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (isSignedIn) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CloudDone,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "همگام‌سازی ابری فعال است",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = userEmail?.takeIf { it.isNotBlank() } ?: "کاربر متصل با حساب گوگل",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "کارها و یادداشت‌های شما به صورت خودکار در حساب گوگل ذخیره می‌شوند.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onSignOut,
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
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
                                Icon(
                                    Icons.Rounded.CloudOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "حالت محلی (ذخیره روی دستگاه)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "استفاده از اپ نیازی به ورود ندارد؛ داده‌ها روی گوشی شما ذخیره می‌شوند.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "اگر می‌خواهید کارها و یادداشت‌ها در حساب گوگل شما ذخیره و بین دستگاه‌ها همگام شوند، به صورت اختیاری وارد شوید.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (authErrorMessage != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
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
                                        res.onFailure { err ->
                                            authErrorMessage = err.message
                                        }
                                    }
                                },
                                enabled = !isSigningIn,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("optional_google_sign_in_button")
                            ) {
                                if (isSigningIn) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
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

            // 1. Primary AI Provider Selection
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("معماری چندارائه‌دهنده هوش مصنوعی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "اولویت با مدل‌های رایگان است. در صورت خطا یا محدودیت نرخ، تغییر خودکار به ارائه‌دهنده بعدی انجام می‌شود.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text("ارائه‌دهنده اصلی:", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiProviderId.entries.forEach { pid ->
                                FilterChip(
                                    selected = activeProvider == pid,
                                    onClick = { activeProvider = pid },
                                    label = { Text(pid.displayNameFa) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("تغییر خودکار ارائه‌دهنده در صورت خطا", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = autoFailover, onCheckedChange = { autoFailover = it })
                        }
                    }
                }
            }

            // 2. Built-in Zero-Key Firebase Gemini
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("جمینای داخلی (رایگان و بدون کلید)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Switch(checked = firebaseEnabled, onCheckedChange = { firebaseEnabled = it })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiModelCatalog.firebaseModels.forEach { m ->
                                FilterChip(
                                    selected = firebaseModel == m.id,
                                    onClick = { firebaseModel = m.id },
                                    label = { Text(m.id) }
                                )
                            }
                        }
                    }
                }
            }

            // 3. OpenRouter Free Models
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("OpenRouter (مدل‌های رایگان)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Switch(checked = openRouterEnabled, onCheckedChange = { openRouterEnabled = it })
                        }
                        OutlinedTextField(
                            value = openRouterKey,
                            onValueChange = { openRouterKey = it },
                            label = { Text("کلید API اختصاصی OpenRouter") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiModelCatalog.openRouterFreeModels.forEach { m ->
                                FilterChip(
                                    selected = openRouterModel == m.id,
                                    onClick = { openRouterModel = m.id },
                                    label = { Text(m.labelFa) }
                                )
                            }
                        }
                    }
                }
            }

            // 4. NVIDIA NIM
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("NVIDIA NIM API", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Switch(checked = nvidiaEnabled, onCheckedChange = { nvidiaEnabled = it })
                        }
                        OutlinedTextField(
                            value = nvidiaKey,
                            onValueChange = { nvidiaKey = it },
                            label = { Text("کلید API اختصاصی NVIDIA") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiModelCatalog.nvidiaNimModels.forEach { m ->
                                FilterChip(
                                    selected = nvidiaModel == m.id,
                                    onClick = { nvidiaModel = m.id },
                                    label = { Text(m.labelFa) }
                                )
                            }
                        }
                    }
                }
            }

            // 5. Local Ollama / GGUF
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("مدل محلی سبک (Ollama / llama.cpp)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Switch(checked = ollamaEnabled, onCheckedChange = { ollamaEnabled = it })
                        }
                        OutlinedTextField(
                            value = ollamaUrl,
                            onValueChange = { ollamaUrl = it },
                            label = { Text("آدرس سرور محلی") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiModelCatalog.localOllamaModels.forEach { m ->
                                FilterChip(
                                    selected = ollamaModel == m.id,
                                    onClick = { ollamaModel = m.id },
                                    label = { Text(m.labelFa) }
                                )
                            }
                        }

                        Button(
                            onClick = {
                                onSaveAiSettings(
                                    activeProvider, autoFailover,
                                    firebaseEnabled, firebaseModel,
                                    openRouterEnabled, openRouterKey, openRouterModel,
                                    nvidiaEnabled, nvidiaKey, nvidiaModel,
                                    ollamaEnabled, ollamaUrl, ollamaModel
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_ai_settings_button")
                        ) {
                            Text("ذخیره تنظیمات هوش مصنوعی")
                        }
                    }
                }
            }

            // 6. Jalali, TimeZone & ADHD Capacity
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = auroraCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("تقویم شمسی، منطقه زمانی و ظرفیت روزانه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Asia/Tehran" to "تهران", "Europe/Berlin" to "اروپا", "UTC" to "UTC").forEach { (tz, label) ->
                                FilterChip(
                                    selected = timeZoneId == tz,
                                    onClick = { timeZoneId = tz },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Text("حداکثر تمرکز روزانه (برای جلوگیری از فشار بیش از حد):", style = MaterialTheme.typography.labelLarge)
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
                            Text("نمایش اعداد فارسی (۰۱۲۳)", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = persianDigits, onCheckedChange = { persianDigits = it })
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("خواندن خودکار پاسخ دستیار (صدای فارسی)", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = ttsEnabled, onCheckedChange = { ttsEnabled = it })
                        }

                        Button(
                            onClick = {
                                onSaveScheduleSettings(
                                    timeZoneId,
                                    prefs.workStartHour,
                                    prefs.workEndHour,
                                    maxFocusMin,
                                    prefs.preferredBreakMinutes,
                                    persianDigits,
                                    ttsEnabled
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("save_schedule_settings_button")
                        ) {
                            Text("ذخیره تنظیمات زمان‌بندی")
                        }
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = onClearAllLogs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("پاک‌سازی تاریخچه گفتگو و حافظه محلی")
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}
