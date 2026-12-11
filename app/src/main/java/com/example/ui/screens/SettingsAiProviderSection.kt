package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.ai.AiModelCatalog
import com.example.core.ai.toFriendlyAiErrorFa
import com.example.core.data.prefs.AiProviderId
import com.example.ui.theme.LiquidGlassCard
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.settingsAiProvidersSection(
    activeProvider: AiProviderId,
    onSelectActiveProvider: (AiProviderId) -> Unit,
    autoFailover: Boolean,
    onAutoFailoverChange: (Boolean) -> Unit,
    geminiDirectEnabled: Boolean,
    onGeminiDirectEnabledChange: (Boolean) -> Unit,
    geminiDirectKey: String,
    onGeminiDirectKeyChange: (String) -> Unit,
    geminiDirectModel: String,
    onGeminiDirectModelChange: (String) -> Unit,
    firebaseEnabled: Boolean,
    onFirebaseEnabledChange: (Boolean) -> Unit,
    firebaseModel: String,
    onFirebaseModelChange: (String) -> Unit,
    openRouterEnabled: Boolean,
    onOpenRouterEnabledChange: (Boolean) -> Unit,
    openRouterKey: String,
    onOpenRouterKeyChange: (String) -> Unit,
    openRouterModel: String,
    onOpenRouterModelChange: (String) -> Unit,
    nvidiaEnabled: Boolean,
    onNvidiaEnabledChange: (Boolean) -> Unit,
    nvidiaKey: String,
    onNvidiaKeyChange: (String) -> Unit,
    nvidiaModel: String,
    onNvidiaModelChange: (String) -> Unit,
    ollamaEnabled: Boolean,
    onOllamaEnabledChange: (Boolean) -> Unit,
    ollamaUrl: String,
    onOllamaUrlChange: (String) -> Unit,
    ollamaModel: String,
    onOllamaModelChange: (String) -> Unit,
    onFetchModels: suspend (AiProviderId, String, String) -> Result<List<String>>,
    onSaveAiClick: () -> Unit
) {
    // 4a. Primary Provider Selector & Security Banner
    item(key = "ai_primary_selector") {
        LiquidGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 860.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "ارائه‌دهندگان هوش مصنوعی، کلید شخصی و امنیت",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "هیچ کلید شخصی در کد برنامه ذخیره نشده است. کلیدهای شما با رمزنگاری سخت‌افزاری Android Keystore (AES-256-GCM) ذخیره و از بکاپ ابری مستثنی می‌شوند.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Text(
                    "ارائه‌دهنده اصلی فعال (با کلیک فوراً ذخیره می‌شود):",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiProviderId.entries.forEach { pid ->
                        FilterChip(
                            selected = activeProvider == pid,
                            onClick = { onSelectActiveProvider(pid) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            label = { Text(pid.displayNameFa) },
                            modifier = Modifier.testTag("provider_chip_${pid.name}")
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "انتقال خودکار به ارائه‌دهنده بعدی در صورت خطا",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = autoFailover, onCheckedChange = onAutoFailoverChange)
                }
            }
        }
    }

    // 4b. Direct Gemini with User's Own Key
    item(key = "ai_gemini_direct") {
        val scope = rememberCoroutineScope()
        var geminiModels by remember { mutableStateOf(listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite")) }
        var geminiLoading by remember { mutableStateOf(false) }
        var geminiStatus by remember { mutableStateOf<String?>(null) }

        LiquidGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 860.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "جمینای مستقیم (کلید شخصی شما)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("مستقیم به حساب Google AI Studio خودتان بدون سهمیه اشتراکی", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = geminiDirectEnabled, onCheckedChange = onGeminiDirectEnabledChange)
                }
                OutlinedTextField(
                    value = geminiDirectKey,
                    onValueChange = onGeminiDirectKeyChange,
                    label = { Text("کلید شخصی Gemini API") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_direct_key_input")
                )
                OutlinedTextField(
                    value = geminiDirectModel,
                    onValueChange = onGeminiDirectModelChange,
                    label = { Text("نام مدل دلخواه Gemini (قابل ویرایش)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_direct_model_input")
                )
                OutlinedButton(
                    onClick = {
                        if (geminiLoading) return@OutlinedButton
                        geminiLoading = true
                        geminiStatus = null
                        scope.launch {
                            val res = onFetchModels(AiProviderId.GEMINI_DIRECT, "", geminiDirectKey)
                            geminiLoading = false
                            res.onSuccess { list ->
                                if (list.isNotEmpty()) geminiModels = list
                                geminiStatus = "${list.size} مدل زنده از Gemini دریافت شد."
                            }.onFailure { err ->
                                geminiStatus = toFriendlyAiErrorFa(err.localizedMessage)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (geminiLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("دریافت لیست مدل‌های Gemini از سرور")
                }
                geminiStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    geminiModels.take(12).forEach { m ->
                        FilterChip(
                            selected = geminiDirectModel == m,
                            onClick = { onGeminiDirectModelChange(m) },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }
    }

    // 4c. OpenRouter with Custom Model ID & Live Model Discovery
    item(key = "ai_openrouter") {
        val scope = rememberCoroutineScope()
        var openRouterModels by remember { mutableStateOf(AiModelCatalog.openRouterFreeModels.map { it.id }) }
        var openRouterSearch by remember { mutableStateOf("") }
        var openRouterOnlyFree by remember { mutableStateOf(false) }
        var openRouterLoading by remember { mutableStateOf(false) }
        var openRouterStatus by remember { mutableStateOf<String?>(null) }

        LiquidGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 860.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "OpenRouter (همه مدل‌ها + انتخاب دلخواه)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = openRouterEnabled, onCheckedChange = onOpenRouterEnabledChange)
                }
                OutlinedTextField(
                    value = openRouterKey,
                    onValueChange = onOpenRouterKeyChange,
                    label = { Text("کلید API اختصاصی OpenRouter") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = openRouterModel,
                    onValueChange = onOpenRouterModelChange,
                    label = { Text("شناسه مدل دلخواه (مثلاً anthropic/claude-3.5-sonnet یا رایگان)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("openrouter_custom_model_input")
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            if (openRouterLoading) return@OutlinedButton
                            openRouterLoading = true
                            openRouterStatus = null
                            scope.launch {
                                val res = onFetchModels(AiProviderId.OPENROUTER, "", openRouterKey)
                                openRouterLoading = false
                                res.onSuccess { list ->
                                    if (list.isNotEmpty()) openRouterModels = list
                                    openRouterStatus = "${list.size} مدل از OpenRouter بارگذاری شد."
                                }.onFailure { err ->
                                    openRouterStatus = toFriendlyAiErrorFa(err.localizedMessage)
                                }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("fetch_openrouter_models_button")
                    ) {
                        if (openRouterLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("دریافت مدل‌های زنده")
                    }
                    FilterChip(
                        selected = openRouterOnlyFree,
                        onClick = { openRouterOnlyFree = !openRouterOnlyFree },
                        label = { Text("فقط رایگان") }
                    )
                }
                OutlinedTextField(
                    value = openRouterSearch,
                    onValueChange = { openRouterSearch = it },
                    placeholder = { Text("جست‌وجو در مدل‌های OpenRouter (مثلاً qwen, gemini, deepseek)...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                openRouterStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                val visibleOrModels = remember(openRouterModels, openRouterSearch, openRouterOnlyFree) {
                    openRouterModels.filter { id ->
                        (!openRouterOnlyFree || id.endsWith(":free")) &&
                            (openRouterSearch.isBlank() || id.contains(openRouterSearch.trim(), ignoreCase = true))
                    }.take(18)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleOrModels.forEach { m ->
                        FilterChip(
                            selected = openRouterModel == m,
                            onClick = { onOpenRouterModelChange(m) },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        }
    }

    // 4d. NVIDIA NIM, Local Ollama & Optional Firebase Gemini
    item(key = "ai_nvidia_ollama_firebase") {
        val scope = rememberCoroutineScope()
        var nvidiaModels by remember { mutableStateOf(AiModelCatalog.nvidiaNimModels.map { it.id }) }
        var nvidiaLoading by remember { mutableStateOf(false) }
        var nvidiaStatus by remember { mutableStateOf<String?>(null) }

        var ollamaModels by remember { mutableStateOf(AiModelCatalog.localOllamaModels.map { it.id }) }
        var ollamaLoading by remember { mutableStateOf(false) }
        var ollamaStatus by remember { mutableStateOf<String?>(null) }

        LiquidGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 860.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // NVIDIA NIM
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "NVIDIA NIM API",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = nvidiaEnabled, onCheckedChange = onNvidiaEnabledChange)
                }
                OutlinedTextField(
                    value = nvidiaKey,
                    onValueChange = onNvidiaKeyChange,
                    label = { Text("کلید API اختصاصی NVIDIA") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = nvidiaModel,
                    onValueChange = onNvidiaModelChange,
                    label = { Text("نام مدل دلخواه NVIDIA") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        if (nvidiaLoading) return@OutlinedButton
                        nvidiaLoading = true
                        nvidiaStatus = null
                        scope.launch {
                            val res = onFetchModels(AiProviderId.NVIDIA_NIM, "", nvidiaKey)
                            nvidiaLoading = false
                            res.onSuccess { list ->
                                if (list.isNotEmpty()) nvidiaModels = list
                                nvidiaStatus = "${list.size} مدل NVIDIA دریافت شد."
                            }.onFailure { err ->
                                nvidiaStatus = toFriendlyAiErrorFa(err.localizedMessage)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (nvidiaLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("دریافت مدل‌های NVIDIA")
                }
                nvidiaStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    nvidiaModels.take(10).forEach { m ->
                        FilterChip(
                            selected = nvidiaModel == m,
                            onClick = { onNvidiaModelChange(m) },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // Local Ollama
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "سرور محلی (Ollama / llama.cpp)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = ollamaEnabled, onCheckedChange = onOllamaEnabledChange)
                }
                OutlinedTextField(
                    value = ollamaUrl,
                    onValueChange = onOllamaUrlChange,
                    label = { Text("آدرس سرور محلی یا HTTPS") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = ollamaModel,
                    onValueChange = onOllamaModelChange,
                    label = { Text("نام مدل دلخواه محلی") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        if (ollamaLoading) return@OutlinedButton
                        ollamaLoading = true
                        ollamaStatus = null
                        scope.launch {
                            val res = onFetchModels(AiProviderId.LOCAL_OLLAMA, ollamaUrl, "")
                            ollamaLoading = false
                            res.onSuccess { list ->
                                if (list.isNotEmpty()) ollamaModels = list
                                ollamaStatus = "${list.size} مدل روی سرور محلی پیدا شد."
                            }.onFailure { err ->
                                ollamaStatus = toFriendlyAiErrorFa(err.localizedMessage)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (ollamaLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("دریافت مدل‌های سرور محلی")
                }
                ollamaStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ollamaModels.take(8).forEach { m ->
                        FilterChip(
                            selected = ollamaModel == m,
                            onClick = { onOllamaModelChange(m) },
                            label = { Text(m, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // Built-in Firebase Gemini (Optional)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "جمینای داخلی اپ (پشتیبان اختیاری)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = firebaseEnabled, onCheckedChange = onFirebaseEnabledChange)
                }
                OutlinedTextField(
                    value = firebaseModel,
                    onValueChange = onFirebaseModelChange,
                    label = { Text("نام مدل جمینای داخلی") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiModelCatalog.firebaseModels.forEach { m ->
                        FilterChip(
                            selected = firebaseModel == m.id,
                            onClick = { onFirebaseModelChange(m.id) },
                            label = { Text(m.id, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Button(
                    onClick = onSaveAiClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("save_ai_settings_button")
                ) {
                    Text("ذخیره تنظیمات هوش مصنوعی")
                }
            }
        }
    }
}

