package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.Announcement
import com.example.data.AppBranding
import com.example.data.AppConfig
import com.example.data.ChatMessage
import com.example.data.SearchSource
import com.example.data.UiState
import com.example.ui.components.AiMessageActionBar
import com.example.ui.components.AnnouncementBanner
import com.example.ui.components.BrandLogoImage
import com.example.ui.components.DailyCreditsPill
import com.example.ui.components.DailyLimitReachedCard
import com.example.ui.components.FormattedAiMessageContent
import com.example.ui.components.HandsFreeVoiceChatDock
import com.example.ui.components.PromotionalBannerCard
import com.example.util.ImageUtils
import com.example.util.VoiceAssistantManager
import com.example.viewmodel.ChatViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class PendingAudioAction {
    SINGLE_MIC_INPUT,
    HANDS_FREE_VOICE_CHAT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    branding: AppBranding,
    appConfig: AppConfig,
    announcement: Announcement?,
    announcementDismissed: Boolean,
    onDismissAnnouncement: () -> Unit,
    remainingQuestions: Int,
    dailyChatLimit: Int,
    isVipUnlimited: Boolean,
    onOpenDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val composerState by viewModel.composerState.collectAsStateWithLifecycle()
    val latestCompletedReply by viewModel.latestCompletedReply.collectAsStateWithLifecycle()

    val voiceManager = remember(context) { VoiceAssistantManager(context) }
    val speakingMessageId by voiceManager.speakingMessageId.collectAsStateWithLifecycle()
    val isSpeaking by voiceManager.isSpeaking.collectAsStateWithLifecycle()
    val isListening by voiceManager.isListening.collectAsStateWithLifecycle()
    val partialTranscript by voiceManager.partialTranscript.collectAsStateWithLifecycle()
    val rmsLevel by voiceManager.rmsLevel.collectAsStateWithLifecycle()
    val voiceError by voiceManager.voiceError.collectAsStateWithLifecycle()
    val isVoiceChatMode by voiceManager.isVoiceChatMode.collectAsStateWithLifecycle()

    DisposableEffect(voiceManager) {
        onDispose {
            voiceManager.release()
        }
    }

    var inputText by remember { mutableStateOf("") }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingAudioAction by remember { mutableStateOf<PendingAudioAction?>(null) }

    val listState = rememberLazyListState()
    val displayAppName = branding.resolvedAppName()
    val isLimitReached = !isVipUnlimited && remainingQuestions <= 0
    val systemPrompt = appConfig.effectiveSystemPrompt()

    val copyToClipboard: (String) -> Unit = remember(context) {
        { textToCopy ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Ansh AI Chat", textToCopy))
            Toast.makeText(
                context,
                context.getString(R.string.copied_to_clipboard),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val currentLimitReached by rememberUpdatedState(isLimitReached)
    val currentIsGenerating by rememberUpdatedState(composerState.isGenerating)
    val currentDailyChatLimit by rememberUpdatedState(dailyChatLimit)
    val currentSystemPrompt by rememberUpdatedState(systemPrompt)

    val startVoiceTurn: () -> Unit = {
        if (!currentLimitReached && !currentIsGenerating) {
            voiceManager.startListening { spokenText ->
                val trimmed = spokenText.trim()
                if (trimmed.isNotEmpty() && !currentLimitReached) {
                    viewModel.sendQuestion(trimmed, currentDailyChatLimit, currentSystemPrompt)
                }
            }
        }
    }

    // Automatically read AI replies aloud in Hands-Free Voice Chat mode and resume listening after
    LaunchedEffect(latestCompletedReply, isVoiceChatMode) {
        val replyPair = latestCompletedReply ?: return@LaunchedEffect
        viewModel.consumeLatestCompletedReply()
        if (isVoiceChatMode) {
            val (msgId, replyText) = replyPair
            voiceManager.speak(messageId = msgId, rawText = replyText) {
                scope.launch {
                    delay(350L)
                    if (voiceManager.isVoiceChatMode.value && !currentLimitReached) {
                        startVoiceTurn()
                    }
                }
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bitmap = ImageUtils.decodeUriToBitmap(context, uri, maxDimension = 1280)
                if (bitmap != null) {
                    viewModel.attachHomeworkPhoto(bitmap)
                }
            }
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            scope.launch {
                val bitmap = ImageUtils.decodeUriToBitmap(context, uri, maxDimension = 1280)
                if (bitmap != null) {
                    viewModel.attachHomeworkPhoto(bitmap)
                }
            }
        }
    }

    val launchCameraSafely: () -> Unit = {
        try {
            val uri = ImageUtils.createTempCameraUri(context)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (_: Exception) {
            permissionMessage = "No camera app available on this device. You can pick a photo from your gallery instead."
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraSafely()
        } else {
            permissionMessage = "Camera permission is needed to snap photos. You can still pick from your gallery."
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingAudioAction
        pendingAudioAction = null
        if (granted) {
            permissionMessage = null
            when (action) {
                PendingAudioAction.SINGLE_MIC_INPUT -> startVoiceTurn()
                PendingAudioAction.HANDS_FREE_VOICE_CHAT -> {
                    voiceManager.setVoiceChatMode(true)
                    startVoiceTurn()
                }
                null -> Unit
            }
        } else {
            voiceManager.setVoiceChatMode(false)
            permissionMessage = context.getString(R.string.mic_permission_denied)
        }
    }

    fun requestAudioAndRun(action: PendingAudioAction) {
        permissionMessage = null
        voiceManager.clearVoiceError()
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasAudioPermission) {
            when (action) {
                PendingAudioAction.SINGLE_MIC_INPUT -> startVoiceTurn()
                PendingAudioAction.HANDS_FREE_VOICE_CHAT -> {
                    voiceManager.setVoiceChatMode(true)
                    startVoiceTurn()
                }
            }
        } else {
            pendingAudioAction = action
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val messages = (messagesState as? UiState.Success)?.data.orEmpty()

    LaunchedEffect(messages.size, composerState.streamingReply.length, composerState.isGenerating) {
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex >= 0 && (messages.isNotEmpty() || composerState.isGenerating)) {
            listState.animateScrollToItem(lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Minimal ChatGPT-style top bar
        CenterAlignedTopAppBar(
            navigationIcon = {
                if (onOpenDrawer != null) {
                    IconButton(
                        onClick = onOpenDrawer,
                        modifier = Modifier.testTag("chat_open_drawer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Menu,
                            contentDescription = "Open chat history drawer"
                        )
                    }
                }
            },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = displayAppName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isVoiceChatMode) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Voice Chat Active",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        val webSearchOn = composerState.isWebSearchEnabled
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (webSearchOn) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable(enabled = !composerState.isGenerating) {
                                    viewModel.toggleWebSearch()
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .testTag("toggle_web_search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = if (webSearchOn) "Disable Live Web Search" else "Enable Live Web Search",
                                tint = if (webSearchOn) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (webSearchOn) "Live Web Search: ON" else "Live Web Search: OFF",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (webSearchOn) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            },
            actions = {
                DailyCreditsPill(
                    remaining = remainingQuestions,
                    limit = dailyChatLimit,
                    unitLabel = "",
                    isVipUnlimited = isVipUnlimited,
                    modifier = Modifier.testTag("chat_daily_credits_pill")
                )
                IconButton(
                    onClick = {
                        voiceManager.setVoiceChatMode(false)
                        viewModel.startNewChat()
                    },
                    modifier = Modifier.testTag("top_new_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EditNote,
                        contentDescription = "Start new chat"
                    )
                }
            },
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = MaterialTheme.colorScheme.background
            )
        )

        // Centered message column
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 740.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "announcement_header") {
                    AnnouncementBanner(
                        announcement = announcement,
                        dismissed = announcementDismissed,
                        onDismiss = onDismissAnnouncement
                    )
                }

                when (val state = messagesState) {
                    is UiState.Loading -> {
                        item(key = "chat_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(strokeWidth = 2.5.dp)
                            }
                        }
                    }

                    is UiState.Error -> {
                        item(key = "chat_error") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = state.message,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }

                    is UiState.Success -> {
                        if (state.data.isEmpty() && !composerState.isGenerating) {
                            item(key = "chatgpt_empty_state") {
                                MinimalEmptyCanvas(
                                    branding = branding,
                                    enabled = !isLimitReached,
                                    onPromptPicked = { starter ->
                                        viewModel.sendQuestion(starter, dailyChatLimit, systemPrompt)
                                    }
                                )
                            }
                        } else {
                            items(state.data, key = { it.id }) { msg ->
                                ChatMessageRow(
                                    message = msg,
                                    isSpeakingThisMessage = speakingMessageId == msg.id && isSpeaking,
                                    onToggleSpeak = { voiceManager.toggleSpeak(msg.id, msg.text) },
                                    onLike = { viewModel.toggleMessageFeedback(msg, "like") },
                                    onDislike = { viewModel.toggleMessageFeedback(msg, "dislike") },
                                    onCopyText = copyToClipboard
                                )
                            }
                        }
                    }
                }

                if (composerState.isGenerating) {
                    item(key = "streaming_reply") {
                        StreamingAiRow(
                            text = composerState.streamingReply,
                            sources = composerState.streamingSources,
                            onCopyText = copyToClipboard
                        )
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }

        // Inline error banners (AI, camera, microphone, or speech recognition)
        val bannerError = composerState.errorMessage ?: permissionMessage ?: voiceError
        if (bannerError != null) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bannerError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                viewModel.dismissError()
                                permissionMessage = null
                                voiceManager.clearVoiceError()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isLimitReached) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                DailyLimitReachedCard(
                    title = "Daily Question Limit Reached",
                    message = "You've used all $dailyChatLimit questions today. Come back tomorrow after midnight when credits reset!",
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("chat_limit_reached_card")
                )
            }
        }

        // Bottom Controls: Hands-Free Voice Chat Dock OR Centered ChatGPT Floating Input Pill
        if (isVoiceChatMode) {
            HandsFreeVoiceChatDock(
                isListening = isListening,
                isThinking = composerState.isGenerating,
                isSpeaking = isSpeaking,
                rmsLevel = rmsLevel,
                partialTranscript = partialTranscript,
                isLimitReached = isLimitReached,
                onTapPrimaryAction = {
                    when {
                        isSpeaking -> {
                            voiceManager.stopSpeaking()
                            startVoiceTurn()
                        }
                        isListening -> voiceManager.stopListening()
                        else -> startVoiceTurn()
                    }
                },
                onEndVoiceChat = { voiceManager.setVoiceChatMode(false) }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .border(
                            width = 1.dp,
                            color = if (isListening) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(28.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        if (isListening) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = partialTranscript.ifBlank { "Listening... speak your question" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { voiceManager.stopListening() },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop listening",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        val pendingBitmap = composerState.pendingBitmap
                        if (pendingBitmap != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 6.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(8.dp)
                            ) {
                                Image(
                                    bitmap = pendingBitmap.asImageBitmap(),
                                    contentDescription = "Attached photo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Photo attached",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Ready for step-by-step analysis",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { viewModel.clearAttachedPhoto() }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove attached photo"
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (appConfig.photoSolverEnabled) {
                                IconButton(
                                    onClick = {
                                        permissionMessage = null
                                        val hasPermission = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.CAMERA
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPermission) {
                                            launchCameraSafely()
                                        } else {
                                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                        }
                                    },
                                    enabled = !composerState.isGenerating && !isLimitReached,
                                    modifier = Modifier.testTag("chat_camera_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CameraAlt,
                                        contentDescription = "Take photo of homework",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        runCatching {
                                            photoPickerLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        }.onFailure {
                                            permissionMessage = "Unable to open photo gallery on this device."
                                        }
                                    },
                                    enabled = !composerState.isGenerating && !isLimitReached,
                                    modifier = Modifier.testTag("chat_gallery_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PhotoLibrary,
                                        contentDescription = "Upload photo from gallery",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            TextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                enabled = !isLimitReached,
                                placeholder = {
                                    Text(
                                        text = if (isLimitReached) {
                                            "Daily limit reached — resets at midnight"
                                        } else {
                                            "Message $displayAppName"
                                        },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                maxLines = 5,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    disabledContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    disabledIndicatorColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chat_input")
                            )

                            // Microphone button for Speech-to-Text
                            IconButton(
                                onClick = {
                                    if (isListening) {
                                        voiceManager.stopListening()
                                    } else {
                                        requestAudioAndRun(PendingAudioAction.SINGLE_MIC_INPUT)
                                    }
                                },
                                enabled = !composerState.isGenerating && !isLimitReached,
                                modifier = Modifier
                                    .padding(bottom = 2.dp)
                                    .testTag("chat_mic_button")
                            ) {
                                Icon(
                                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                    contentDescription = if (isListening) "Stop voice input" else "Speak question",
                                    tint = if (isListening) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }

                            val hasDraftContent = inputText.isNotBlank() || composerState.pendingBitmap != null

                            if (hasDraftContent || composerState.isGenerating) {
                                // Send button when user has text or photo ready
                                FilledIconButton(
                                    onClick = {
                                        voiceManager.stopSpeaking()
                                        val toSend = inputText
                                        inputText = ""
                                        viewModel.sendQuestion(toSend, dailyChatLimit, systemPrompt)
                                    },
                                    enabled = !isLimitReached && !composerState.isGenerating && hasDraftContent,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier
                                        .padding(bottom = 4.dp)
                                        .size(44.dp)
                                        .testTag("chat_send_button")
                                ) {
                                    if (composerState.isGenerating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowUpward,
                                            contentDescription = "Send message"
                                        )
                                    }
                                }
                            } else {
                                // Gemini / ChatGPT-style Hands-Free Voice Chat Mode button
                                FilledIconButton(
                                    onClick = {
                                        requestAudioAndRun(PendingAudioAction.HANDS_FREE_VOICE_CHAT)
                                    },
                                    enabled = !isLimitReached && !composerState.isGenerating,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier
                                        .padding(bottom = 4.dp)
                                        .size(44.dp)
                                        .testTag("chat_voice_mode_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GraphicEq,
                                        contentDescription = "Start Hands-Free Voice Chat"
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MinimalEmptyCanvas(
    branding: AppBranding,
    enabled: Boolean,
    onPromptPicked: (String) -> Unit
) {
    val quickPrompts = listOf(
        "Solve 2x² - 5x - 3 = 0 step-by-step",
        "Explain photosynthesis clearly",
        "Write a Python binary search with code",
        "Newton's 2nd law Hindi mein samjhao"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 28.dp, bottom = 12.dp)
    ) {
        BrandLogoImage(
            logoBase64 = branding.logoBase64,
            contentDescription = "${branding.resolvedAppName()} logo",
            size = 56.dp,
            cornerRadius = 16.dp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "What can I help with?",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Ask by text, photo, or natural voice • Verified with live Google Search",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        if (branding.bannerBase64.isNotBlank()) {
            Spacer(modifier = Modifier.height(18.dp))
            PromotionalBannerCard(branding = branding)
        }

        Spacer(modifier = Modifier.height(24.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            quickPrompts.forEach { prompt ->
                Surface(
                    onClick = { if (enabled) onPromptPicked(prompt) },
                    enabled = enabled,
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(18.dp)
                    )
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatMessage,
    isSpeakingThisMessage: Boolean,
    onToggleSpeak: () -> Unit,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onCopyText: (String) -> Unit
) {
    val isUser = message.role == "user"
    val previewBitmap = remember(message.imagePreviewBase64) {
        ImageUtils.base64ToBitmap(message.imagePreviewBase64)
    }
    val sources = remember(message.sources) { message.parsedSources() }

    if (isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(max = 310.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = "Uploaded photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(144.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    } else {
        // Minimal ChatGPT/Gemini-style full-width assistant response with copyable blocks + action bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp, end = 12.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = "Ansh AI",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(15.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                FormattedAiMessageContent(
                    text = message.text,
                    onCopyText = onCopyText
                )
                if (sources.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    GroundedSourcesStrip(sources = sources)
                }
                AiMessageActionBar(
                    message = message,
                    isSpeakingThisMessage = isSpeakingThisMessage,
                    onToggleSpeak = onToggleSpeak,
                    onLike = onLike,
                    onDislike = onDislike,
                    onCopy = { onCopyText(message.text) }
                )
            }
        }
    }
}

@Composable
private fun StreamingAiRow(
    text: String,
    sources: List<SearchSource>,
    onCopyText: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp, end = 12.dp)
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            if (text.isBlank()) {
                Text(
                    text = "Thinking & verifying...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                FormattedAiMessageContent(
                    text = text,
                    onCopyText = onCopyText
                )
            }
            if (sources.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                GroundedSourcesStrip(sources = sources)
            }
        }
    }
}

@Composable
private fun GroundedSourcesStrip(sources: List<SearchSource>) {
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Public,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = "Sources",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            sources.forEach { source ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(999.dp)
                        )
                        .clickable {
                            if (source.url.startsWith("https://") || source.url.startsWith("http://")) {
                                runCatching { uriHandler.openUri(source.url) }
                            }
                        }
                ) {
                    Text(
                        text = source.title.take(32),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}
