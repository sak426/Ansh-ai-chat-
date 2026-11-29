package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.AiStudyRepository
import com.example.data.ChatMessage
import com.example.data.ChatThread
import com.example.data.DEFAULT_ANSH_SYSTEM_PROMPT
import com.example.data.SearchSource
import com.example.data.StudySparkRepository
import com.example.data.UiState
import com.example.util.ImageUtils
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val LEGACY_THREAD_ID = "__legacy__"

data class ChatComposerState(
    val pendingBitmap: Bitmap? = null,
    val isGenerating: Boolean = false,
    val streamingReply: String = "",
    val streamingSources: List<SearchSource> = emptyList(),
    val isWebSearchEnabled: Boolean = false,
    val errorMessage: String? = null
)

class ChatViewModel(
    private val repository: StudySparkRepository,
    private val aiRepository: AiStudyRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _activeThreadId = MutableStateFlow<String?>(null)
    val activeThreadId: StateFlow<String?> = _activeThreadId.asStateFlow()

    val chatThreads: StateFlow<List<ChatThread>> = repository.observeChatThreads(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing chat threads", firestoreError ?: error)
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )

    private val allMessagesState: StateFlow<UiState<List<ChatMessage>>> =
        repository.observeChatMessages(currentUserId)
            .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing chat history", root)
                emit(UiState.Error(root.message ?: "Failed to load chat history"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    val hasLegacyMessages: StateFlow<Boolean> = allMessagesState
        .map { state ->
            (state as? UiState.Success)?.data?.any { it.threadId.isBlank() } == true
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = false
        )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> = combine(
        allMessagesState,
        activeThreadId
    ) { state, selectedThread ->
        when (state) {
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> state
            is UiState.Success -> {
                val filtered = when (selectedThread) {
                    null -> emptyList()
                    LEGACY_THREAD_ID -> state.data.filter { it.threadId.isBlank() }
                    else -> state.data.filter { it.threadId == selectedThread }
                }
                UiState.Success(filtered)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = UiState.Success(emptyList())
    )

    private val _composerState = MutableStateFlow(ChatComposerState())
    val composerState: StateFlow<ChatComposerState> = _composerState.asStateFlow()

    private val _latestCompletedReply = MutableStateFlow<Pair<String, String>?>(null)
    val latestCompletedReply: StateFlow<Pair<String, String>?> = _latestCompletedReply.asStateFlow()

    fun consumeLatestCompletedReply() {
        _latestCompletedReply.value = null
    }

    fun toggleMessageFeedback(message: ChatMessage, targetFeedback: String) {
        if (message.id.isBlank() || message.role != "model") return
        val nextFeedback = if (message.feedback == targetFeedback) "" else targetFeedback
        viewModelScope.launch {
            val result = repository.updateChatMessageFeedback(
                userId = currentUserId,
                messageId = message.id,
                feedback = nextFeedback
            )
            if (result.isFailure) {
                _composerState.update {
                    it.copy(
                        errorMessage = result.exceptionOrNull()?.localizedMessage
                            ?: "Could not save response rating."
                    )
                }
            }
        }
    }

    fun startNewChat() {
        _activeThreadId.value = null
        _composerState.update { it.copy(pendingBitmap = null, errorMessage = null) }
    }

    fun selectThread(threadId: String?) {
        _activeThreadId.value = threadId
        _composerState.update { it.copy(errorMessage = null) }
    }

    fun deleteThread(threadId: String) {
        viewModelScope.launch {
            val actualId = if (threadId == LEGACY_THREAD_ID) "" else threadId
            val result = repository.deleteChatThread(currentUserId, actualId)
            if (result.isSuccess) {
                if (_activeThreadId.value == threadId) {
                    _activeThreadId.value = null
                }
            } else {
                _composerState.update {
                    it.copy(errorMessage = result.exceptionOrNull()?.localizedMessage ?: "Unable to delete chat.")
                }
            }
        }
    }

    fun attachHomeworkPhoto(bitmap: Bitmap) {
        _composerState.update { it.copy(pendingBitmap = bitmap, errorMessage = null) }
    }

    fun clearAttachedPhoto() {
        _composerState.update { it.copy(pendingBitmap = null) }
    }

    fun dismissError() {
        _composerState.update { it.copy(errorMessage = null) }
    }

    fun toggleWebSearch() {
        _composerState.update {
            it.copy(
                isWebSearchEnabled = !it.isWebSearchEnabled,
                errorMessage = null
            )
        }
    }

    fun setWebSearchEnabled(enabled: Boolean) {
        _composerState.update { it.copy(isWebSearchEnabled = enabled) }
    }

    fun sendQuestion(
        rawPrompt: String,
        dailyChatLimit: Int,
        customSystemPrompt: String = DEFAULT_ANSH_SYSTEM_PROMPT
    ) {
        val current = _composerState.value
        if (current.isGenerating) return

        val bitmap = current.pendingBitmap
        val webSearchEnabled = current.isWebSearchEnabled
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() && bitmap == null) return

        val displayPrompt = prompt.ifBlank {
            "Solve this textbook question step-by-step."
        }
        val historySnapshot = (messagesState.value as? UiState.Success)?.data.orEmpty()

        viewModelScope.launch {
            _composerState.update {
                it.copy(
                    pendingBitmap = null,
                    isGenerating = true,
                    streamingReply = "",
                    streamingSources = emptyList(),
                    errorMessage = null
                )
            }

            try {
                // Atomically verify & consume 1 daily study question credit (VIP unlimited skips cap)
                val quotaResult = repository.consumeDailyUsageCredit(
                    userId = currentUserId,
                    isChat = true,
                    dailyLimit = dailyChatLimit
                )
                if (quotaResult.isFailure) {
                    throw quotaResult.exceptionOrNull()
                        ?: IllegalStateException("Daily study question limit reached. Come back tomorrow!")
                }

                // Ensure a thread exists for this conversation
                var resolvedThreadId = _activeThreadId.value
                if (resolvedThreadId == null) {
                    val threadTitle = displayPrompt.replace("\n", " ").take(48)
                    val createResult = repository.createChatThread(currentUserId, threadTitle)
                    resolvedThreadId = createResult.getOrElse { err ->
                        throw err
                    }
                    _activeThreadId.value = resolvedThreadId
                }
                val storageThreadId = if (resolvedThreadId == LEGACY_THREAD_ID) "" else resolvedThreadId

                val previewBase64 = if (bitmap != null) {
                    withContext(Dispatchers.Default) {
                        ImageUtils.bitmapToBase64(bitmap, maxDimension = 360, quality = 72)
                    }
                } else {
                    null
                }

                val saveUserResult = repository.addChatMessage(
                    userId = currentUserId,
                    role = "user",
                    text = displayPrompt,
                    threadId = storageThreadId,
                    hasImage = bitmap != null,
                    imagePreviewBase64 = previewBase64
                )
                if (saveUserResult.isFailure) {
                    throw saveUserResult.exceptionOrNull()
                        ?: IllegalStateException("Could not save your message.")
                }

                var finalAnswer = ""
                var finalSources = emptyList<SearchSource>()

                aiRepository.streamStudyAnswer(
                    recentHistory = historySnapshot,
                    userPrompt = displayPrompt,
                    homeworkBitmap = bitmap,
                    customSystemPrompt = customSystemPrompt,
                    enableWebSearch = webSearchEnabled
                ).collect { chunk ->
                    finalAnswer = chunk.text
                    finalSources = chunk.sources
                    _composerState.update {
                        it.copy(
                            streamingReply = chunk.text,
                            streamingSources = chunk.sources
                        )
                    }
                }

                if (finalAnswer.isBlank()) {
                    throw IllegalStateException("Ansh AI returned an empty response. Please try again.")
                }

                val savedReplyId = repository.addChatMessage(
                    userId = currentUserId,
                    role = "model",
                    text = finalAnswer,
                    threadId = storageThreadId,
                    hasImage = false,
                    sources = finalSources
                ).getOrNull().orEmpty()

                _composerState.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        streamingSources = emptyList(),
                        errorMessage = null
                    )
                }
                _latestCompletedReply.value = (savedReplyId.ifBlank { "reply_${System.currentTimeMillis()}" }) to finalAnswer

                if (storageThreadId.isNotBlank()) {
                    viewModelScope.launch {
                        repository.updateChatThreadActivity(
                            userId = currentUserId,
                            threadId = storageThreadId,
                            preview = finalAnswer.take(140),
                            incrementBy = 2L
                        )
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini study response timed out", e)
                val detail = e.message?.trim().takeIf { !it.isNullOrBlank() }
                _composerState.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        streamingSources = emptyList(),
                        errorMessage = if (detail != null) {
                            "Request timed out after 60s: $detail"
                        } else {
                            "Request timed out after 60 seconds. Please check your internet connection and try again."
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Study chat failed", e)
                val exactError = AiStudyRepository.formatExactApiError(e, webSearchEnabled)
                _composerState.update {
                    it.copy(
                        isGenerating = false,
                        streamingReply = "",
                        streamingSources = emptyList(),
                        errorMessage = exactError
                    )
                }
            } finally {
                if (_composerState.value.isGenerating) {
                    _composerState.update {
                        it.copy(
                            isGenerating = false,
                            streamingReply = "",
                            streamingSources = emptyList()
                        )
                    }
                }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            val result = repository.clearChatHistory(currentUserId)
            if (result.isSuccess) {
                _activeThreadId.value = null
            } else {
                _composerState.update {
                    it.copy(errorMessage = result.exceptionOrNull()?.localizedMessage ?: "Unable to clear chat.")
                }
            }
        }
    }

    companion object {
        private const val TAG = "ChatViewModel"
        private const val STOP_TIMEOUT_MS = 5000L

        fun provideFactory(currentUserId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                ChatViewModel(StudySparkRepository(db), AiStudyRepository(), currentUserId)
            }
        }
    }
}
