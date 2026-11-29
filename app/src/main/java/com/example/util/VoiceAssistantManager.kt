package com.example.util

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Manages Gemini-style natural neural Text-to-Speech (TTS) and Speech-to-Text (STT)
 * for Ansh AI Chat, including hands-free back-and-forth Voice Chat mode.
 */
class VoiceAssistantManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: PendingSpeech? = null
    private var activeSpeech: PendingSpeech? = null
    private var activeSpeechUsedNetworkVoice = false
    private var finalUtteranceId: String? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var activeListenCallback: ((String) -> Unit)? = null
    private var isReleased = false

    private val _speakingMessageId = MutableStateFlow<String?>(null)
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private val _isVoiceChatMode = MutableStateFlow(false)
    val isVoiceChatMode: StateFlow<Boolean> = _isVoiceChatMode.asStateFlow()

    private data class PendingSpeech(
        val messageId: String,
        val rawText: String,
        val onComplete: (() -> Unit)?
    )

    init {
        initTts()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (isReleased) return@TextToSpeech
                try {
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                _isSpeaking.value = true
                            }

                            override fun onDone(utteranceId: String?) {
                                if (utteranceId == finalUtteranceId) {
                                    val callback = onSpeechFinishedCallback
                                    finalUtteranceId = null
                                    activeSpeech = null
                                    activeSpeechUsedNetworkVoice = false
                                    onSpeechFinishedCallback = null
                                    _isSpeaking.value = false
                                    _speakingMessageId.value = null
                                    if (callback != null) {
                                        mainHandler.post { if (!isReleased) callback() }
                                    }
                                }
                            }

                            @Deprecated("Deprecated in Android API")
                            override fun onError(utteranceId: String?) {
                                handleTtsError(utteranceId)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                handleTtsError(utteranceId)
                            }
                        })

                        val queued = pendingSpeech
                        pendingSpeech = null
                        if (queued != null) {
                            speak(queued.messageId, queued.rawText, queued.onComplete)
                        }
                    } else {
                        Log.w(TAG, "TextToSpeech initialization failed with status=$status")
                    }
                } catch (t: Throwable) {
                    ttsReady = false
                    Log.e(TAG, "TextToSpeech init callback failed", t)
                }
            }
        } catch (t: Throwable) {
            ttsReady = false
            Log.e(TAG, "Unable to initialize TextToSpeech", t)
        }
    }

    private fun handleTtsError(utteranceId: String?) {
        val retrySpeech = activeSpeech
        if (activeSpeechUsedNetworkVoice && retrySpeech != null && !isReleased) {
            // Network neural voice failed (e.g., offline); retry once using best local/on-device voice
            activeSpeechUsedNetworkVoice = false
            mainHandler.post {
                if (!isReleased) {
                    speakInternal(
                        messageId = retrySpeech.messageId,
                        rawText = retrySpeech.rawText,
                        onComplete = retrySpeech.onComplete,
                        preferOfflineOnly = true
                    )
                }
            }
            return
        }
        if (utteranceId == finalUtteranceId || finalUtteranceId == null) {
            finalUtteranceId = null
            activeSpeech = null
            activeSpeechUsedNetworkVoice = false
            onSpeechFinishedCallback = null
            _isSpeaking.value = false
            _speakingMessageId.value = null
        }
    }

    fun setVoiceChatMode(enabled: Boolean) {
        _isVoiceChatMode.value = enabled
        if (!enabled) {
            stopListening()
            stopSpeaking()
        }
    }

    fun clearVoiceError() {
        _voiceError.value = null
    }

    fun toggleSpeak(messageId: String, text: String) {
        if (_speakingMessageId.value == messageId && _isSpeaking.value) {
            stopSpeaking()
        } else {
            speak(messageId = messageId, rawText = text, onComplete = null)
        }
    }

    fun speak(
        messageId: String,
        rawText: String,
        onComplete: (() -> Unit)? = null
    ) {
        speakInternal(messageId, rawText, onComplete, preferOfflineOnly = false)
    }

    private fun speakInternal(
        messageId: String,
        rawText: String,
        onComplete: (() -> Unit)?,
        preferOfflineOnly: Boolean
    ) {
        if (isReleased) return
        stopListening()
        _voiceError.value = null

        val cleanSpeech = prepareTextForSpeech(rawText)
        if (cleanSpeech.isBlank()) {
            onComplete?.invoke()
            return
        }

        val engine = tts
        if (engine == null || !ttsReady) {
            pendingSpeech = PendingSpeech(messageId, rawText, onComplete)
            if (engine == null) initTts()
            return
        }

        val targetLocale = detectBestLocale(rawText)
        activeSpeechUsedNetworkVoice = applyBestNaturalVoice(engine, targetLocale, preferOfflineOnly)
        activeSpeech = PendingSpeech(messageId, rawText, onComplete)
        runCatching {
            engine.setSpeechRate(1.0f)
            engine.setPitch(1.0f)
        }

        val chunks = splitIntoNaturalChunks(cleanSpeech, maxChunkLength = 900)
        if (chunks.isEmpty()) {
            onComplete?.invoke()
            return
        }

        val baseId = UUID.randomUUID().toString().take(8)
        val lastId = "${baseId}_${chunks.lastIndex}"
        finalUtteranceId = lastId
        onSpeechFinishedCallback = onComplete
        _speakingMessageId.value = messageId
        _isSpeaking.value = true

        val speakOutcome = runCatching {
            chunks.forEachIndexed { index, chunk ->
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                val utteranceId = "${baseId}_$index"
                engine.speak(chunk, queueMode, null, utteranceId)
            }
        }
        if (speakOutcome.isFailure) {
            Log.e(TAG, "TTS speak call failed", speakOutcome.exceptionOrNull())
            stopSpeaking()
        }
    }

    fun stopSpeaking() {
        pendingSpeech = null
        activeSpeech = null
        activeSpeechUsedNetworkVoice = false
        finalUtteranceId = null
        onSpeechFinishedCallback = null
        runCatching { tts?.stop() }
        _isSpeaking.value = false
        _speakingMessageId.value = null
    }

    fun startListening(onFinalResult: (String) -> Unit) {
        if (isReleased) return
        mainHandler.post {
            if (isReleased) return@post
            stopSpeaking()
            _voiceError.value = null
            _partialTranscript.value = ""

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _voiceError.value = "Speech recognition service is not available on this device."
                _isListening.value = false
                return@post
            }

            activeListenCallback = onFinalResult

            try {
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _isListening.value = true
                        _voiceError.value = null
                    }

                    override fun onBeginningOfSpeech() {
                        _isListening.value = true
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        _rmsLevel.value = normalized
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        _rmsLevel.value = 0f
                    }

                    override fun onError(error: Int) {
                        _isListening.value = false
                        _rmsLevel.value = 0f
                        val message = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Please check your microphone."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice input."
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network issue while listening. Please check your connection."
                            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap the mic and try speaking again."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected. Tap the mic when you're ready."
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice input is busy. Please try again in a moment."
                            SpeechRecognizer.ERROR_CLIENT -> null
                            else -> "Couldn't hear clearly. Please try again."
                        }
                        if (message != null) {
                            _voiceError.value = message
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _isListening.value = false
                        _rmsLevel.value = 0f
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val transcript = matches?.firstOrNull()?.trim().orEmpty()
                        _partialTranscript.value = ""
                        val callback = activeListenCallback
                        activeListenCallback = null
                        if (transcript.isNotBlank()) {
                            callback?.invoke(transcript)
                        } else {
                            _voiceError.value = "Didn't catch that. Tap the mic and speak again."
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotBlank()) {
                            _partialTranscript.value = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                    putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                        1200L
                    )
                }
                _isListening.value = true
                recognizer.startListening(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start speech recognizer", e)
                _isListening.value = false
                _voiceError.value = "Unable to start microphone right now."
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            activeListenCallback = null
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.cancel() }
            _isListening.value = false
            _rmsLevel.value = 0f
            _partialTranscript.value = ""
        }
    }

    fun release() {
        isReleased = true
        stopSpeaking()
        mainHandler.post {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    /**
     * Selects the highest-quality, most natural Google neural/network voice on the device
     * matching the detected response language.
     */
    private fun applyBestNaturalVoice(
        engine: TextToSpeech,
        targetLocale: Locale,
        preferOfflineOnly: Boolean
    ): Boolean {
        val availableVoices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (availableVoices.isNotEmpty()) {
            val bestVoice = pickHighestQualityVoice(availableVoices, targetLocale, preferOfflineOnly)
                ?: if (targetLocale.language == "en" && targetLocale.country == "IN") {
                    pickHighestQualityVoice(availableVoices, Locale.US, preferOfflineOnly)
                } else {
                    null
                }
            if (bestVoice != null) {
                val applied = runCatching { engine.voice = bestVoice }.isSuccess
                if (applied) return bestVoice.isNetworkConnectionRequired
            }
        }

        val langStatus = runCatching { engine.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langStatus == TextToSpeech.LANG_MISSING_DATA || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale.US) }
        }
        return false
    }

    private fun pickHighestQualityVoice(
        voices: List<Voice>,
        targetLocale: Locale,
        preferOfflineOnly: Boolean
    ): Voice? {
        val matchingLanguage = voices.filter { voice ->
            val locale = voice.locale ?: return@filter false
            val notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
            val networkAllowed = !preferOfflineOnly || !voice.isNetworkConnectionRequired
            !notInstalled && networkAllowed && locale.language.equals(targetLocale.language, ignoreCase = true)
        }
        if (matchingLanguage.isEmpty()) return null

        return matchingLanguage.maxByOrNull { voice ->
            var score = 0
            val name = voice.name.orEmpty().lowercase(Locale.US)
            val countryMatches = voice.locale.country.equals(targetLocale.country, ignoreCase = true)
            if (countryMatches) score += 120

            // Prefer highest fidelity neural/network voices (Gemini-like natural prosody)
            score += when (voice.quality) {
                Voice.QUALITY_VERY_HIGH -> 90
                Voice.QUALITY_HIGH -> 65
                Voice.QUALITY_NORMAL -> 25
                else -> 0
            }

            if (voice.isNetworkConnectionRequired) score += 55
            if (name.contains("network") || name.contains("neural") || name.contains("wavenet") || name.contains("studio")) {
                score += 50
            }
            if (name.contains("x-")) score += 20 // Google neural voice family naming pattern
            if (voice.latency <= Voice.LATENCY_NORMAL) score += 15

            // Avoid robotic legacy synthesizers
            if (name.contains("espeak") || name.contains("compact") || name.contains("pico")) {
                score -= 150
            }
            score
        }
    }

    private fun detectBestLocale(text: String): Locale {
        var devanagariCount = 0
        var bengaliCount = 0
        var tamilCount = 0
        var teluguCount = 0
        var gujaratiCount = 0
        var kannadaCount = 0
        var malayalamCount = 0
        var gurmukhiCount = 0
        var arabicCount = 0

        for (ch in text) {
            when (ch.code) {
                in 0x0900..0x097F -> devanagariCount++
                in 0x0980..0x09FF -> bengaliCount++
                in 0x0B80..0x0BFF -> tamilCount++
                in 0x0C00..0x0C7F -> teluguCount++
                in 0x0A80..0x0AFF -> gujaratiCount++
                in 0x0C80..0x0CFF -> kannadaCount++
                in 0x0D00..0x0D7F -> malayalamCount++
                in 0x0A00..0x0A7F -> gurmukhiCount++
                in 0x0600..0x06FF -> arabicCount++
            }
        }

        val scriptCounts = listOf(
            Locale("hi", "IN") to devanagariCount,
            Locale("bn", "IN") to bengaliCount,
            Locale("ta", "IN") to tamilCount,
            Locale("te", "IN") to teluguCount,
            Locale("gu", "IN") to gujaratiCount,
            Locale("kn", "IN") to kannadaCount,
            Locale("ml", "IN") to malayalamCount,
            Locale("pa", "IN") to gurmukhiCount,
            Locale("ur", "IN") to arabicCount
        )
        val topScript = scriptCounts.maxByOrNull { it.second }
        if (topScript != null && topScript.second >= 6) {
            return topScript.first
        }

        // Check for Hinglish / Indian English natural tone
        val lowerTokens = text.lowercase(Locale.US)
            .split(Regex("[^a-z]+"))
            .filter { it.isNotBlank() }
        val hinglishHits = lowerTokens.count { it in HINGLISH_MARKERS }
        if (hinglishHits >= 2) {
            return Locale("en", "IN")
        }

        // Default to warm Indian English if available, with automatic fallback to US English
        return Locale("en", "IN")
    }

    private fun prepareTextForSpeech(raw: String): String {
        return raw
            // Summarize fenced code blocks gracefully instead of reading raw syntax symbols
            .replace(Regex("```[a-zA-Z0-9_+-]*\\n[\\s\\S]*?```"), " Here is a code snippet. ")
            // Strip display math delimiters while keeping readable expression text
            .replace("$$", " ")
            // Remove markdown links [label](url) -> label
            .replace(Regex("\\[([^\\]]+)]\\((https?://[^)]+)\\)"), "$1")
            // Strip bare URLs
            .replace(Regex("https?://\\S+"), "")
            // Strip markdown formatting characters
            .replace(Regex("(^|\\n)\\s{0,3}#{1,6}\\s+"), "$1")
            .replace(Regex("(^|\\n)\\s*>\\s?"), "$1")
            .replace(Regex("(^|\\n)\\s*[-*+]\\s+"), "$1")
            .replace("**", "")
            .replace("__", "")
            .replace("*", "")
            .replace("`", "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun splitIntoNaturalChunks(text: String, maxChunkLength: Int): List<String> {
        if (text.length <= maxChunkLength) return listOf(text)
        val sentences = text.split(Regex("(?<=[.!?।\\n])\\s+"))
        val chunks = mutableListOf<String>()
        val current = StringBuilder()

        for (sentence in sentences) {
            val trimmed = sentence.trim()
            if (trimmed.isEmpty()) continue
            if (current.length + trimmed.length + 1 <= maxChunkLength) {
                if (current.isNotEmpty()) current.append(' ')
                current.append(trimmed)
            } else {
                if (current.isNotEmpty()) {
                    chunks.add(current.toString())
                    current.clear()
                }
                if (trimmed.length <= maxChunkLength) {
                    current.append(trimmed)
                } else {
                    trimmed.chunked(maxChunkLength).forEach { chunks.add(it) }
                }
            }
        }
        if (current.isNotEmpty()) {
            chunks.add(current.toString())
        }
        return chunks
    }

    companion object {
        private const val TAG = "VoiceAssistantManager"
        private val HINGLISH_MARKERS = setOf(
            "kya", "hai", "hain", "kaise", "samjhao", "mein", "aap", "nahi", "haan",
            "bahut", "accha", "karo", "hota", "chahiye", "hum", "tum", "yeh", "woh",
            "kyun", "kahan", "kab", "namaste", "shukriya", "dhanyavaad", "bhai"
        )
    }
}
