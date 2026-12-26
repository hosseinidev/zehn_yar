package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.ai.AiModelCapabilityRegistry
import com.example.core.ai.agent.AgentExecutionState
import com.example.core.ai.agent.ClarifyingPromptState
import com.example.core.ai.agent.ProposedTaskPlan
import com.example.core.data.db.ChatMessageEntity
import com.example.core.data.prefs.AiProviderId
import com.example.core.time.JalaliCalendar
import com.example.ui.MainUiState
import com.example.ui.PendingVoiceRecoveryUiState
import com.example.ui.theme.ClayCard
import com.example.ui.theme.ClayCoral
import com.example.ui.theme.ClayCoralDark
import com.example.ui.theme.ClayDotBadge
import com.example.ui.theme.ClayInsetWell
import com.example.ui.theme.ClayMint
import com.example.ui.theme.ClayMintDark
import com.example.ui.theme.ClayPeach
import com.example.ui.theme.ClayPeachDark
import com.example.ui.theme.ClayPill
import com.example.ui.theme.ClayPrimaryButton
import com.example.ui.theme.ClayTonalButton
import com.example.ui.theme.ClayViolet
import com.example.ui.theme.ClayVioletDark
import com.example.ui.theme.ClayVioletDarkHero
import com.example.ui.theme.clayElevation
import com.example.ui.theme.isClayDarkTheme
import com.example.voice.OfflineModelDownloadState
import com.example.voice.TtsPlaybackState
import com.example.voice.VoiceUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantScreen(
    uiState: MainUiState,
    onSendMessage: (String) -> Unit,
    onSendVoiceAudio: (ByteArray, String) -> Unit,
    onSetOfflineDictation: (Boolean) -> Unit,
    onDownloadOfflineModel: () -> Unit,
    onDeleteOfflineModel: () -> Unit,
    onStartVoice: (preferOfflineDictation: Boolean) -> Unit,
    onStopVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onConsumeVoiceResult: () -> Unit,
    onSpeakText: (text: String, messageId: Long) -> Unit,
    onDismissTtsError: () -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    onConfirmProposedPlan: () -> Unit = {},
    onRejectProposedPlan: () -> Unit = {},
    onClearChat: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onSendVoiceAudioWithSession: (ByteArray, String, Long) -> Unit = { bytes, mime, _ ->
        onSendVoiceAudio(bytes, mime)
    },
    onRetryPendingVoiceText: (String) -> Unit = onSendMessage,
    onRetryPendingVoiceAudio: () -> Unit = {},
    onDismissPendingVoiceRecovery: () -> Unit = {},
    onDismissAiError: () -> Unit = {},
    onStopTts: () -> Unit = {},
    autoStartVoiceRequestId: Int = 0,
    onAutoStartVoiceConsumed: () -> Unit = {}
) {
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onStopTts() }
    }
    val context = LocalContext.current
    var inputText by remember { mutableStateOf("") }
    val preferOfflineDictation = uiState.prefs.preferOfflineDictation
    val activeVoiceModelId = when (uiState.prefs.activeProvider) {
        AiProviderId.FIREBASE_GEMINI -> uiState.prefs.firebaseModelId
        AiProviderId.GEMINI_DIRECT -> uiState.prefs.geminiDirectModelId
        AiProviderId.OPENROUTER -> uiState.prefs.openRouterModelId
        AiProviderId.NVIDIA_NIM -> uiState.prefs.nvidiaModelId
        AiProviderId.LOCAL_OLLAMA -> uiState.prefs.localOllamaModelId
        AiProviderId.OFFLINE_NLP -> "persian-offline-parser-v2"
    }
    val smartAudioSupported = uiState.prefs.activeProvider != AiProviderId.OFFLINE_NLP &&
        AiModelCapabilityRegistry.resolve(uiState.prefs.activeProvider, activeVoiceModelId).supportsAudioInput
    val effectiveOfflineDictation = preferOfflineDictation || !smartAudioSupported
    var micPermissionError by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micPermissionError = null
            onStartVoice(effectiveOfflineDictation)
        } else {
            micPermissionError = "برای صحبت کردن با دستیار، مجوز میکروفون لازم است."
        }
    }

    LaunchedEffect(autoStartVoiceRequestId) {
        if (autoStartVoiceRequestId > 0) {
            onAutoStartVoiceConsumed()
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                micPermissionError = null
                onStartVoice(effectiveOfflineDictation)
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LaunchedEffect(uiState.voiceState) {
        when (val vs = uiState.voiceState) {
            is VoiceUiState.AudioCaptured -> {
                onConsumeVoiceResult()
                onSendVoiceAudioWithSession(vs.audioBytes, vs.mimeType, vs.sessionId)
            }
            is VoiceUiState.DictationResult -> {
                onConsumeVoiceResult()
                onSendMessage(vs.text)
                inputText = ""
            }
            is VoiceUiState.ListeningDictation -> {
                if (!vs.isLoading && vs.partialText.isNotBlank()) {
                    inputText = vs.partialText
                }
            }
            is VoiceUiState.Error -> {
                micPermissionError = vs.messageFa
                onConsumeVoiceResult()
            }
            is VoiceUiState.RecordingAudio,
            VoiceUiState.Idle -> Unit
        }
    }

    LaunchedEffect(
        uiState.chatMessages.size,
        uiState.isAiThinking,
        uiState.activeProposedPlan,
        uiState.activeClarification,
        uiState.pendingConfirmation
    ) {
        val total = (if (uiState.chatMessages.isEmpty()) 1 else uiState.chatMessages.size) +
            (if (uiState.isAiThinking) 1 else 0) +
            (if (uiState.activeClarification != null) 1 else 0) +
            (if (uiState.activeProposedPlan != null) 1 else 0) +
            (if (uiState.pendingConfirmation != null) 1 else 0)
        if (total > 0 && uiState.chatMessages.isNotEmpty()) {
            listState.animateScrollToItem((total - 1).coerceAtLeast(0))
        }
    }

    val starterPrompts = remember {
        listOf(
            "فردا صبح باید برم دکتر، بعدش به علی زنگ بزنم، قبض اینترنت هم یادم بنداز",
            "فردا ساعت ۱۰ جلسه دارم، قبلش گزارش رو بنویسم",
            "برنامه امروز را متناسب با انرژیم بچین",
            "کارهای عقب‌افتاده‌ام چیا هستن؟"
        )
    }

    val ttsErrorMessage = (uiState.ttsState as? TtsPlaybackState.Error)?.messageFa
    val activeErrorBanner = micPermissionError ?: uiState.aiErrorMessage ?: ttsErrorMessage

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .imePadding()
    ) {
        // Tactile Clay Top Header
        val isDark = isClayDarkTheme()
        val accentViolet = if (isDark) ClayVioletDark else ClayViolet
        val accentMint = if (isDark) ClayMintDark else ClayMint
        val accentPeach = if (isDark) ClayPeachDark else ClayPeach
        val accentCoral = if (isDark) ClayCoralDark else ClayCoral

        ClayCard(
            shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        ClayDotBadge(
                            color = accentViolet,
                            size = 42.dp
                        ) {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "دستیار هوشمند ذهن‌یار",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "موتور فعال: ${uiState.prefs.activeProvider.displayNameFa}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            uiState.lastModelRoutingInfoFa?.takeIf { it.isNotBlank() }?.let { routingInfo ->
                                Text(
                                    text = routingInfo,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("assistant_model_routing_info")
                                )
                            }
                        }
                    }
                    Row {
                        if (uiState.chatMessages.isNotEmpty()) {
                            IconButton(onClick = onClearChat, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "پاک کردن گفتگو",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = onOpenSettings, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "تنظیمات هوش مصنوعی",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Voice Mode Toggle Clay Pills & Agent Lifecycle Pill
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ClayPill(
                        selected = smartAudioSupported && !preferOfflineDictation,
                        enabled = smartAudioSupported,
                        color = accentViolet,
                        onClick = { onSetOfflineDictation(false) },
                        modifier = Modifier.testTag("voice_mode_smart_chip")
                    ) {
                        Icon(
                            Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text("صوت هوشمند (دقیق)", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ClayPill(
                        selected = effectiveOfflineDictation,
                        color = accentMint,
                        onClick = { onSetOfflineDictation(true) },
                        modifier = Modifier.testTag("voice_mode_offline_chip")
                    ) {
                        Icon(
                            Icons.Rounded.OfflineBolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text("دیکته آفلاین", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    if (uiState.isAiThinking || uiState.chatMessages.isNotEmpty() || uiState.activeProposedPlan != null || uiState.activeClarification != null) {
                        val badgeColor = when (uiState.agentExecutionState) {
                            AgentExecutionState.FAILED -> accentCoral
                            AgentExecutionState.AWAITING_CONFIRMATION -> accentPeach
                            AgentExecutionState.SUCCEEDED -> accentMint
                            else -> accentViolet
                        }
                        ClayPill(
                            color = badgeColor,
                            selected = true,
                            modifier = Modifier.testTag("agent_status_pill")
                        ) {
                            Text(
                                text = uiState.agentExecutionState.labelFa,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (!smartAudioSupported) {
                    Text(
                        text = if (uiState.prefs.activeProvider == AiProviderId.OFFLINE_NLP) {
                            "در حالت پردازشگر آفلاین تنها دیکته آفلاین فعال است."
                        } else {
                            "موتور فعلی از صوت ابری پشتیبانی نمی‌کند؛ دیکته آفلاین استفاده می‌شود."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("offline_voice_guard_note")
                    )
                }

                AnimatedVisibility(visible = effectiveOfflineDictation) {
                    OfflinePersianModelInlineCard(
                        modelState = uiState.offlineVoiceModelState,
                        usePersianDigits = uiState.prefs.usePersianDigits,
                        onDownload = onDownloadOfflineModel,
                        onDelete = onDeleteOfflineModel
                    )
                }
            }
        }

        // Chat Feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 860.dp)
                .align(Alignment.CenterHorizontally)
                .testTag("assistant_chat_lazy_column"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.chatMessages.isEmpty()) {
                item {
                    ClayCard(
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "سلام! راحت و محاوره‌ای هرچی تو ذهنت هست بگو یا بنویس:",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "من صحبت‌های فارسی تو را می‌شنوم و می‌خوانم؛ کارها، قرارها، یادآورها و یادداشت‌ها را دقیق جدا و ثبت می‌کنم.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                starterPrompts.forEach { prompt ->
                                    ClayPill(
                                        onClick = { onSendMessage(prompt) },
                                        selected = false,
                                        color = accentViolet
                                    ) {
                                        Text(
                                            prompt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                items(uiState.chatMessages, key = { "msg_${it.id}" }) { msg ->
                    ChatBubble(
                        message = msg,
                        ttsState = uiState.ttsState,
                        onSpeak = { onSpeakText(msg.text, msg.id) }
                    )
                }
            }

            if (uiState.isAiThinking) {
                item {
                    ClayCard(
                        shape = RoundedCornerShape(22.dp),
                        accentColor = accentViolet,
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.5.dp,
                                color = accentViolet
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "در حال شنیدن، درک پیام و سازمان‌دهی...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            uiState.activeClarification?.let { clarification ->
                item(key = "active_clarification_card") {
                    ClarificationSuggestionsCard(
                        clarification = clarification,
                        usePersianDigits = uiState.prefs.usePersianDigits,
                        onSelectSuggestion = { suggestion -> onSendMessage(suggestion) }
                    )
                }
            }

            uiState.activeProposedPlan?.let { plan ->
                item(key = "active_proposed_plan_card") {
                    ProposedPlanPreviewCard(
                        plan = plan,
                        usePersianDigits = uiState.prefs.usePersianDigits,
                        isBusy = uiState.isAiThinking,
                        onConfirmPlan = onConfirmProposedPlan,
                        onRejectPlan = onRejectProposedPlan
                    )
                }
            }

            uiState.pendingConfirmation?.let { pending ->
                item {
                    ClayCard(
                        accentColor = accentCoral,
                        elevated = true,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "تأیید عملیات حساس",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = pending.descriptionFa,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ClayPrimaryButton(
                                    onClick = onConfirmPending,
                                    containerColor = accentCoral,
                                    modifier = Modifier.testTag("confirm_sensitive_action_button")
                                ) {
                                    Text("بله، انجام شود", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                ClayTonalButton(
                                    onClick = onCancelPending
                                ) {
                                    Text("انصراف", color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }

        uiState.pendingVoiceRecovery?.let { recovery ->
            val activeModelId = when (uiState.prefs.activeProvider) {
                AiProviderId.FIREBASE_GEMINI -> uiState.prefs.firebaseModelId
                AiProviderId.GEMINI_DIRECT -> uiState.prefs.geminiDirectModelId
                AiProviderId.OPENROUTER -> uiState.prefs.openRouterModelId
                AiProviderId.NVIDIA_NIM -> uiState.prefs.nvidiaModelId
                AiProviderId.LOCAL_OLLAMA -> uiState.prefs.localOllamaModelId
                AiProviderId.OFFLINE_NLP -> "persian-offline-parser-v2"
            }
            val supportsAudioRetry = recovery.audioBytes != null &&
                AiModelCapabilityRegistry.resolve(uiState.prefs.activeProvider, activeModelId).supportsAudioInput
            PendingVoiceRecoveryCard(
                recovery = recovery,
                supportsAudioRetry = supportsAudioRetry,
                isBusy = uiState.isAiThinking,
                onRetryAsText = onRetryPendingVoiceText,
                onRetryAudio = onRetryPendingVoiceAudio,
                onDismiss = onDismissPendingVoiceRecovery
            )
        }

        if (activeErrorBanner != null && uiState.pendingVoiceRecovery == null) {
            ClayInsetWell(
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = activeErrorBanner,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            micPermissionError = null
                            onDismissTtsError()
                            onDismissAiError()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "بستن خطا",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Animated Active Voice Recording Bar (MediaRecorder)
        val recordingState = uiState.voiceState as? VoiceUiState.RecordingAudio
        AnimatedVisibility(visible = recordingState != null) {
            if (recordingState != null) {
                VoiceRecordingPanel(
                    elapsedSeconds = recordingState.elapsedSeconds,
                    amplitude = recordingState.amplitude,
                    usePersianDigits = uiState.prefs.usePersianDigits,
                    onCancel = onCancelVoice,
                    onStopAndSend = onStopVoice
                )
            }
        }

        // Tactile Clay Voice + Text Composer Dock
        ClayCard(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isListening = uiState.voiceState is VoiceUiState.RecordingAudio ||
                    uiState.voiceState is VoiceUiState.ListeningDictation

                Surface(
                    onClick = {
                        if (isListening) {
                            onStopVoice()
                        } else {
                            micPermissionError = null
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) {
                                onStartVoice(effectiveOfflineDictation)
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    enabled = !uiState.isAiThinking,
                    shape = CircleShape,
                    color = if (isListening) accentCoral else if (isDark) ClayVioletDarkHero else ClayViolet,
                    contentColor = Color.White,
                    modifier = Modifier
                        .size(48.dp)
                        .clayElevation(
                            shape = CircleShape,
                            lightShadowColor = if (isListening) accentCoral else ClayViolet,
                            elevation = 6.dp
                        )
                        .testTag("assistant_mic_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isListening) "توقف و ارسال صدا" else "صحبت به فارسی",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                ClayInsetWell(
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    val placeholderText = when (val vs = uiState.voiceState) {
                        is VoiceUiState.RecordingAudio -> "در حال ضبط صدا... برای ارسال دکمه توقف را بزن"
                        is VoiceUiState.ListeningDictation -> if (vs.isLoading) {
                            "در حال بارگذاری مدل فارسی آفلاین..."
                        } else {
                            "در حال شنیدن فارسی..."
                        }
                        else -> "بگو چه کاری داری..."
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = placeholderText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(accentViolet),
                            maxLines = 4,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("assistant_text_input")
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                val sendEnabled = inputText.isNotBlank() && !uiState.isAiThinking
                Surface(
                    onClick = {
                        val toSend = inputText.trim()
                        if (toSend.isNotBlank()) {
                            inputText = ""
                            onSendMessage(toSend)
                        }
                    },
                    enabled = sendEnabled,
                    shape = CircleShape,
                    color = if (sendEnabled) {
                        if (isDark) ClayVioletDarkHero else ClayViolet
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = if (sendEnabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(48.dp)
                        .clayElevation(
                            shape = CircleShape,
                            lightShadowColor = if (sendEnabled) ClayViolet else Color.Transparent,
                            elevation = if (sendEnabled) 6.dp else 0.dp
                        )
                        .testTag("assistant_send_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "ارسال پیام",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceRecordingPanel(
    elapsedSeconds: Int,
    amplitude: Float,
    usePersianDigits: Boolean = true,
    onCancel: () -> Unit,
    onStopAndSend: () -> Unit
) {
    val smoothedAmp by animateFloatAsState(targetValue = amplitude, label = "voice_amp")
    val mins = elapsedSeconds / 60
    val secs = elapsedSeconds % 60
    val rawTimer = "%02d:%02d".format(mins, secs)
    val timerText = if (usePersianDigits) JalaliCalendar.toPersianDigits(rawTimer) else rawTimer

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "در حال ضبط ($timerText)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(12.dp))
                // Mini live amplitude bars
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(0.55f, 0.9f, 1.0f, 0.75f, 0.45f).forEach { factor ->
                        val barH = (8f + 18f * smoothedAmp * factor).dp
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(barH)
                                .clip(RoundedCornerShape(4.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cancel_voice_button")
                ) {
                    Text("لغو", color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = onStopAndSend,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("stop_and_send_voice_button")
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("توقف و ارسال")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatBubble(
    message: ChatMessageEntity,
    ttsState: TtsPlaybackState,
    onSpeak: () -> Unit
) {
    val isUser = message.role == "USER"
    val isThisLoading = ttsState is TtsPlaybackState.Loading && ttsState.messageId == message.id
    val isThisSpeaking = ttsState is TtsPlaybackState.Speaking && ttsState.messageId == message.id

    val isDark = isClayDarkTheme()
    val userBubbleColor = if (isDark) ClayVioletDarkHero else ClayViolet
    val bubbleShape = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 22.dp,
        bottomStart = if (isUser) 22.dp else 8.dp,
        bottomEnd = if (isUser) 8.dp else 22.dp
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        if (isUser) {
            Surface(
                color = userBubbleColor,
                contentColor = Color.White,
                shape = bubbleShape,
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .clayElevation(
                        shape = bubbleShape,
                        lightShadowColor = userBubbleColor,
                        elevation = 6.dp
                    )
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White
                    )
                }
            }
        } else {
            ClayCard(
                shape = bubbleShape,
                modifier = Modifier.fillMaxWidth(0.90f)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                if (!isUser && message.actionSummary.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "اقدامات ثبت‌شده: ${message.actionSummary}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                if (!isUser) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = message.providerName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 80.dp)
                        )
                        Surface(
                            onClick = onSpeak,
                            color = if (isThisSpeaking) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                            modifier = Modifier.testTag("speak_message_${message.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                when {
                                    isThisLoading -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            "تولید صدا...",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    isThisSpeaking -> {
                                        Icon(
                                            Icons.Rounded.StopCircle,
                                            contentDescription = "توقف خوانش",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            "در حال خواندن",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    else -> {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.VolumeUp,
                                            contentDescription = "پخش صوتی پاسخ",
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            "خواندن فارسی",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflinePersianModelInlineCard(
    modelState: OfflineModelDownloadState,
    usePersianDigits: Boolean = true,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_voice_model_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (modelState) {
                OfflineModelDownloadState.NotDownloaded -> {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "برای تشخیص گفتار فارسی کاملاً آفلاین، مدل Vosk را دانلود کن (~۴۵ مگابایت).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.widthIn(min = 160.dp)
                        )
                        Button(
                            onClick = onDownload,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("download_offline_voice_button")
                        ) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("دانلود مدل فارسی آفلاین")
                        }
                    }
                }
                is OfflineModelDownloadState.Downloading -> {
                    val pctStr = if (usePersianDigits) {
                        JalaliCalendar.toPersianDigits(modelState.progressPercent.toString())
                    } else {
                        modelState.progressPercent.toString()
                    }
                    Text(
                        text = "در حال دانلود مدل فارسی آفلاین: ${pctStr}٪",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    LinearProgressIndicator(
                        progress = { (modelState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OfflineModelDownloadState.Extracting -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            "در حال استخراج و آماده‌سازی مدل فارسی...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                is OfflineModelDownloadState.Ready -> {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                "مدل فارسی آفلاین (Vosk) آماده است",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        TextButton(
                            onClick = onDelete,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("حذف مدل", color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
                is OfflineModelDownloadState.Error -> {
                    Text(
                        text = modelState.messageFa,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    ClayTonalButton(onClick = onDownload) {
                        Text("تلاش مجدد دانلود مدل فارسی")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClarificationSuggestionsCard(
    clarification: ClarifyingPromptState,
    usePersianDigits: Boolean = true,
    onSelectSuggestion: (String) -> Unit
) {
    val isDark = isClayDarkTheme()
    val accentViolet = if (isDark) ClayVioletDark else ClayViolet
    ClayCard(
        accentColor = accentViolet,
        elevated = true,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("clarification_suggestions_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "تکمیل اطلاعات برای برنامه‌ریزی «${clarification.topicGoal}»",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            clarification.questionsFa.forEachIndexed { idx, q ->
                val numStr = if (usePersianDigits) JalaliCalendar.toPersianDigits((idx + 1).toString()) else (idx + 1).toString()
                Text(
                    text = "$numStr. $q",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (clarification.quickSuggestions.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    clarification.quickSuggestions.forEachIndexed { idx, suggestion ->
                        ClayPill(
                            onClick = { onSelectSuggestion(suggestion) },
                            selected = false,
                            color = accentViolet,
                            modifier = Modifier.testTag("clarification_chip_$idx")
                        ) {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposedPlanPreviewCard(
    plan: ProposedTaskPlan,
    usePersianDigits: Boolean,
    isBusy: Boolean,
    onConfirmPlan: () -> Unit,
    onRejectPlan: () -> Unit
) {
    val isDark = isClayDarkTheme()
    val accentPeach = if (isDark) ClayPeachDark else ClayPeach
    ClayCard(
        accentColor = accentPeach,
        elevated = true,
        shape = RoundedCornerShape(26.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("proposed_plan_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "پیش‌نویس برنامه: ${plan.goalTitle}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                ClayPill(color = accentPeach, selected = true) {
                    val stepCountStr = if (usePersianDigits) {
                        JalaliCalendar.toPersianDigits(plan.steps.size.toString())
                    } else {
                        plan.steps.size.toString()
                    }
                    Text(
                        text = "$stepCountStr مرحله",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            Text(
                text = plan.goalSummaryFa,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            plan.steps.forEach { step ->
                val stepNum = if (usePersianDigits) JalaliCalendar.toPersianDigits(step.stepIndex.toString()) else step.stepIndex.toString()
                val durationStr = if (usePersianDigits) JalaliCalendar.toPersianDigits(step.estimatedMinutes.toString()) else step.estimatedMinutes.toString()
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("proposed_plan_step_${step.stepIndex}")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = CircleShape,
                                modifier = Modifier.size(26.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = stepNum,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Text(
                                text = step.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (step.description.isNotBlank()) {
                            Text(
                                text = step.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "$durationStr دقیقه",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = step.priority.labelFa,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            if (step.prerequisiteStepIndices.isNotEmpty()) {
                                val deps = step.prerequisiteStepIndices.joinToString("، ") {
                                    if (usePersianDigits) JalaliCalendar.toPersianDigits(it.toString()) else it.toString()
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = "پیش‌نیاز: مرحله $deps",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        if (step.completionCriterion.isNotBlank()) {
                            Text(
                                text = "معیار تکمیل: ${step.completionCriterion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (step.subSteps.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                step.subSteps.forEach { sub ->
                                    Text(
                                        text = "• $sub",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                text = "برای اصلاح هر مرحله کافیست بنویسی: «مرحله دوم رو تغییر بده به ...»",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClayPrimaryButton(
                    onClick = onConfirmPlan,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_proposed_plan_button")
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تأیید و ثبت نهایی")
                }
                ClayTonalButton(
                    onClick = onRejectPlan,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("reject_proposed_plan_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("لغو پیش‌نویس")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingVoiceRecoveryCard(
    recovery: PendingVoiceRecoveryUiState,
    supportsAudioRetry: Boolean,
    isBusy: Boolean,
    onRetryAsText: (String) -> Unit,
    onRetryAudio: () -> Unit,
    onDismiss: () -> Unit
) {
    var editedTranscript by remember(recovery.sessionId, recovery.transcriptDraft) {
        mutableStateOf(recovery.transcriptDraft)
    }
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pending_voice_recovery_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "بازیابی پیام صوتی ناموفق (${recovery.errorCategory.name})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "بستن کارت بازیابی")
                }
            }
            Text(
                text = recovery.errorMessageFa,
                style = MaterialTheme.typography.bodySmall
            )
            ClayInsetWell(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                    if (editedTranscript.isEmpty()) {
                        Text(
                            text = "در صورت نیاز متن را اصلاح و ارسال کن...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    BasicTextField(
                        value = editedTranscript,
                        onValueChange = { editedTranscript = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_recovery_text_input")
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ClayPrimaryButton(
                    onClick = { onRetryAsText(editedTranscript) },
                    enabled = !isBusy && editedTranscript.isNotBlank(),
                    modifier = Modifier.testTag("voice_recovery_retry_text_button")
                ) {
                    Text("تلاش مجدد با متن")
                }
                if (supportsAudioRetry) {
                    ClayTonalButton(
                        onClick = onRetryAudio,
                        enabled = !isBusy,
                        modifier = Modifier.testTag("voice_recovery_retry_audio_button")
                    ) {
                        Text("ارسال مجدد صوت")
                    }
                }
            }
        }
    }
}
