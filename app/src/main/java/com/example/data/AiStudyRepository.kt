package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class ImageAspectOption(val label: String) {
    SQUARE("1:1 Square"),
    LANDSCAPE("16:9 Wide"),
    PORTRAIT("9:16 Tall")
}

data class StreamedAiChunk(
    val text: String,
    val sources: List<SearchSource> = emptyList()
)

class AiStudyRepository {

    companion object {
        private const val TAG = "AiStudyRepository"
        const val PRIMARY_FREE_MODEL = "gemini-3.8-flash"
        const val FALLBACK_FREE_MODEL = "gemini-3.8-flash"
        private const val REQUEST_TIMEOUT_MS = 60_000L
        private const val POLLINATIONS_BASE_URL = "https://image.pollinations.ai/prompt/"
        private const val MAX_IMAGE_BYTES = 15 * 1024 * 1024 // 15 MB safety cap

        fun isQuotaOrRateLimitError(t: Throwable): Boolean {
            val chain = generateSequence(t) { it.cause }
            return chain.any { err ->
                if (err is QuotaExceededException) return@any true
                val msg = err.message.orEmpty().lowercase()
                msg.contains("quota") ||
                    msg.contains("resource_exhausted") ||
                    msg.contains("rate limit") ||
                    msg.contains("too many requests") ||
                    msg.contains("429")
            }
        }

        fun formatExactApiError(t: Throwable, webSearchEnabled: Boolean): String {
            if (webSearchEnabled && isQuotaOrRateLimitError(t)) {
                return "Live Web Search quota limit reached. Please turn off Live Web Search or wait 1 minute and try again."
            }
            val directMsg = t.message?.trim().orEmpty()
            val cause = t.cause
            val causeMsg = cause?.message?.trim().orEmpty()
            return when {
                directMsg.isNotEmpty() && causeMsg.isNotEmpty() && !directMsg.contains(causeMsg) ->
                    "$directMsg ($causeMsg)"
                directMsg.isNotEmpty() -> directMsg
                causeMsg.isNotEmpty() -> "${t.javaClass.simpleName}: $causeMsg"
                else -> "${t.javaClass.simpleName}: Failed to get AI response."
            }
        }
    }

    private data class StudyModelKey(
        val modelName: String,
        val fullInstruction: String,
        val enableWebSearch: Boolean
    )

    private val studyTutorModels = mutableMapOf<StudyModelKey, GenerativeModel>()

    @Synchronized
    private fun getStudyTutorModel(
        modelName: String,
        customSystemPrompt: String,
        enableWebSearch: Boolean
    ): GenerativeModel {
        val fullInstruction = buildFullSystemPrompt(customSystemPrompt, enableWebSearch)
        val key = StudyModelKey(modelName, fullInstruction, enableWebSearch)
        studyTutorModels[key]?.let { return it }

        val requestOpts = RequestOptions(timeoutInMillis = REQUEST_TIMEOUT_MS)
        val model = if (enableWebSearch) {
            Firebase.ai.generativeModel(
                modelName = modelName,
                generationConfig = generationConfig {
                    temperature = 0.2f
                },
                tools = listOf(Tool.googleSearch()),
                systemInstruction = content {
                    text(fullInstruction)
                },
                requestOptions = requestOpts
            )
        } else {
            Firebase.ai.generativeModel(
                modelName = modelName,
                generationConfig = generationConfig {
                    temperature = 0.2f
                },
                systemInstruction = content {
                    text(fullInstruction)
                },
                requestOptions = requestOpts
            )
        }
        if (studyTutorModels.size >= 8) {
            studyTutorModels.clear()
        }
        studyTutorModels[key] = model
        return model
    }

    private fun buildFullSystemPrompt(customSystemPrompt: String, enableWebSearch: Boolean): String {
        val base = customSystemPrompt.trim().ifBlank { DEFAULT_ANSH_SYSTEM_PROMPT }
        return buildString {
            append(base)
            append("\n\nResponse Guidelines:\n")
            append("- Be polite, respectful, and strictly refuse harmful or illegal requests.\n")
            append("- Always reply in the user's exact language and script.\n")
            append("- Keep greetings and simple replies brief and friendly; give accurate, step-by-step explanations for math, homework, and study questions.")
            if (enableWebSearch) {
                append("\n- Use Google Search when needed to verify facts or retrieve recent information.")
            }
        }
    }

    private fun createSummarizerModel(modelName: String): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.2f
            },
            systemInstruction = content {
                text(
                    "You are an expert, polite academic note summarizer. Detect the user's exact language and script and reply in that same language and script. " +
                        "Convert student notes into crisp, memorable bullet points starting with '• '. " +
                        "Highlight key definitions, formulas, dates, and exam-ready takeaways. Strictly refuse harmful or illegal content."
                )
            },
            requestOptions = RequestOptions(timeoutInMillis = REQUEST_TIMEOUT_MS)
        )

    private val primarySummarizerModel by lazy { createSummarizerModel(PRIMARY_FREE_MODEL) }
    private val fallbackSummarizerModel by lazy { createSummarizerModel(FALLBACK_FREE_MODEL) }

    private fun createAdminAssistantModel(modelName: String): GenerativeModel {
        val actionSchema = Schema.obj(
            properties = mapOf(
                "actionType" to Schema.enumeration(
                    values = listOf(
                        "SET_DAILY_LIMITS",
                        "SET_MAINTENANCE_MODE",
                        "SET_FEATURE_TOGGLES",
                        "SET_SYSTEM_PROMPT",
                        "PUBLISH_ANNOUNCEMENT",
                        "REMOVE_ANNOUNCEMENT",
                        "BAN_USER",
                        "UNBAN_USER",
                        "SET_USER_VIP",
                        "RESET_USER_DAILY_LIMITS",
                        "ASSIGN_USER_ROLE",
                        "CREATE_OR_UPDATE_RANK",
                        "DELETE_RANK"
                    )
                ),
                "dailyChatLimit" to Schema.integer(),
                "dailyImageLimit" to Schema.integer(),
                "enabled" to Schema.boolean(),
                "message" to Schema.string(),
                "title" to Schema.string(),
                "imageGenEnabled" to Schema.boolean(),
                "photoSolverEnabled" to Schema.boolean(),
                "notesEnabled" to Schema.boolean(),
                "systemPrompt" to Schema.string(),
                "targetQuery" to Schema.string(),
                "reason" to Schema.string(),
                "vipUnlimited" to Schema.boolean(),
                "rankName" to Schema.string(),
                "badgeColorHex" to Schema.string(),
                "permissions" to Schema.array(
                    Schema.enumeration(
                        values = listOf(
                            "VIEW_ANALYTICS",
                            "MANAGE_USERS",
                            "MANAGE_BANNERS",
                            "MANAGE_APP_CONFIG"
                        )
                    )
                )
            ),
            optionalProperties = listOf(
                "dailyChatLimit",
                "dailyImageLimit",
                "enabled",
                "message",
                "title",
                "imageGenEnabled",
                "photoSolverEnabled",
                "notesEnabled",
                "systemPrompt",
                "targetQuery",
                "reason",
                "vipUnlimited",
                "rankName",
                "badgeColorHex",
                "permissions"
            )
        )

        val responseSchema = Schema.obj(
            properties = mapOf(
                "reply" to Schema.string(),
                "actions" to Schema.array(actionSchema)
            )
        )

        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.1f
                responseMimeType = "application/json"
                this.responseSchema = responseSchema
            },
            systemInstruction = content {
                text(
                    "You are the Owner Admin AI Assistant for Ansh AI Chat. Only the Supreme Owner can talk to you. " +
                        "You help the Owner manage the app by converting natural-language commands into concrete Firestore actions.\n" +
                        "Rules:\n" +
                        "- Always respond politely and match the Owner's language/script.\n" +
                        "- When the Owner asks to change settings, limits, maintenance mode, feature toggles, system prompt, announcements, user bans/VIP/daily resets, or private roles/ranks, emit the exact structured actions in the 'actions' array.\n" +
                        "- For 'targetQuery', pass the email, UID, or display name from the live users context.\n" +
                        "- For 'CREATE_OR_UPDATE_RANK', choose a valid 6-digit hex color like '#8B5CF6' if none specified and pick relevant permissions from VIEW_ANALYTICS, MANAGE_USERS, MANAGE_BANNERS, MANAGE_APP_CONFIG.\n" +
                        "- If the Owner is only asking a question about stats/users/config, return an empty 'actions' list and answer accurately from the provided live context.\n" +
                        "- Never fabricate changes that you didn't include in 'actions'."
                )
            },
            requestOptions = RequestOptions(timeoutInMillis = REQUEST_TIMEOUT_MS)
        )
    }

    private val primaryAdminAssistantModel by lazy { createAdminAssistantModel(PRIMARY_FREE_MODEL) }
    private val fallbackAdminAssistantModel by lazy { createAdminAssistantModel(FALLBACK_FREE_MODEL) }

    fun streamStudyAnswer(
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        homeworkBitmap: Bitmap?,
        customSystemPrompt: String = DEFAULT_ANSH_SYSTEM_PROMPT,
        enableWebSearch: Boolean = false
    ): Flow<StreamedAiChunk> = flow {
        // Ensure Gemini multi-turn history strictly alternates user -> model, starts with user,
        // and ends with model so retries after offline/failed messages never trigger API 400 errors.
        val normalizedHistory = mutableListOf<Pair<String, String>>()
        for (msg in recentHistory.takeLast(12)) {
            val cleanText = msg.text.trim()
            if (cleanText.isEmpty()) continue
            val role = if (msg.role == "model") "model" else "user"
            if (normalizedHistory.isEmpty() && role != "user") continue
            val last = normalizedHistory.lastOrNull()
            if (last != null && last.first == role) {
                normalizedHistory[normalizedHistory.lastIndex] = role to cleanText
            } else {
                normalizedHistory.add(role to cleanText)
            }
        }
        if (normalizedHistory.lastOrNull()?.first == "user") {
            normalizedHistory.removeAt(normalizedHistory.lastIndex)
        }
        val historyContent = normalizedHistory.takeLast(10).map { (role, text) ->
            content(role = role) { text(text) }
        }
        val inputContent = content("user") {
            if (homeworkBitmap != null) {
                image(homeworkBitmap)
            }
            val effectivePrompt = userPrompt.ifBlank {
                "Please read this homework or textbook question from the photo and solve it accurately step-by-step."
            }
            text(effectivePrompt)
        }
        val requestContents = historyContent + inputContent

        val modelsToTry = listOf(PRIMARY_FREE_MODEL, FALLBACK_FREE_MODEL).distinct()
        var lastError: Exception? = null

        for ((index, modelName) in modelsToTry.withIndex()) {
            val accumulated = StringBuilder()
            val seenUrls = LinkedHashSet<String>()
            val discoveredSources = mutableListOf<SearchSource>()
            var emittedAny = false

            try {
                val model = getStudyTutorModel(
                    modelName = modelName,
                    customSystemPrompt = customSystemPrompt,
                    enableWebSearch = enableWebSearch
                )

                withTimeout(REQUEST_TIMEOUT_MS) {
                    model.generateContentStream(requestContents).collect { chunk ->
                        val part = chunk.text.orEmpty()
                        if (part.isNotEmpty()) {
                            accumulated.append(part)
                        }

                        // Extract Google Search grounding sources if web search was enabled
                        val groundingChunks = if (enableWebSearch) {
                            chunk.candidates.firstOrNull()
                                ?.groundingMetadata
                                ?.groundingChunks
                                .orEmpty()
                        } else {
                            emptyList()
                        }

                        var sourcesAdded = false
                        for (gChunk in groundingChunks) {
                            val web = gChunk.web ?: continue
                            val uri = web.uri?.trim().orEmpty()
                            if ((uri.startsWith("https://") || uri.startsWith("http://")) && seenUrls.add(uri)) {
                                if (discoveredSources.size < 8) {
                                    val title = web.title?.trim()?.takeIf { it.isNotBlank() } ?: uri
                                    discoveredSources.add(SearchSource(title = title, url = uri))
                                    sourcesAdded = true
                                }
                            }
                        }

                        if (part.isNotEmpty() || sourcesAdded) {
                            emittedAny = true
                            emit(
                                StreamedAiChunk(
                                    text = accumulated.toString(),
                                    sources = discoveredSources.toList()
                                )
                            )
                        }
                    }
                }
                return@flow
            } catch (e: TimeoutCancellationException) {
                // If tokens were already streamed before timeout, gracefully complete with received text
                if (emittedAny && accumulated.isNotBlank()) {
                    Log.w(TAG, "Stream timed out after receiving partial text; completing cleanly")
                    return@flow
                }
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val canRetryFallback = index < modelsToTry.lastIndex && !emittedAny
                if (canRetryFallback) {
                    Log.w(TAG, "Primary model $modelName failed; falling back to ${modelsToTry[index + 1]}", e)
                    continue
                }
                throw mapFriendlyAiError(e, enableWebSearch)
            }
        }

        if (lastError != null) {
            throw mapFriendlyAiError(lastError, enableWebSearch)
        }
    }.flowOn(Dispatchers.IO)

    private fun mapFriendlyAiError(e: Exception, enableWebSearch: Boolean): Exception {
        if (enableWebSearch && isQuotaOrRateLimitError(e)) {
            return IllegalStateException(
                "Live Web Search quota limit reached. Please turn off Live Web Search or wait 1 minute and try again.",
                e
            )
        }
        return e
    }

    suspend fun runAdminAssistant(
        instruction: String,
        recentHistory: List<AdminAssistantMessage>,
        liveContextSummary: String
    ): AdminAssistantPlan = withContext(Dispatchers.IO) {
        val prompt = buildString {
            append("LIVE APP STATE CONTEXT:\n")
            append(liveContextSummary)
            append("\n\nRECENT CONVERSATION:\n")
            recentHistory.takeLast(6).forEach { msg ->
                append(if (msg.isOwner) "Owner: " else "Assistant: ")
                append(msg.text.take(400)).append("\n")
            }
            append("\nNEW OWNER COMMAND:\n")
            append(instruction.trim())
        }

        val response = try {
            withTimeout(REQUEST_TIMEOUT_MS) {
                primaryAdminAssistantModel.generateContent(prompt)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (FALLBACK_FREE_MODEL == PRIMARY_FREE_MODEL) throw mapFriendlyAiError(e, enableWebSearch = false)
            Log.w(TAG, "Primary admin model $PRIMARY_FREE_MODEL failed; falling back to $FALLBACK_FREE_MODEL", e)
            withTimeout(REQUEST_TIMEOUT_MS) {
                fallbackAdminAssistantModel.generateContent(prompt)
            }
        }

        val rawJson = response.text?.trim()
            ?: throw IllegalStateException("Admin AI Assistant returned an empty response.")

        parseAdminAssistantPlan(rawJson)
    }

    private fun parseAdminAssistantPlan(rawJson: String): AdminAssistantPlan {
        val root = JSONObject(rawJson)
        val reply = root.optString("reply", "Done.").trim()
        val actionsJson = root.optJSONArray("actions")
        val actions = mutableListOf<AdminActionItem>()

        if (actionsJson != null) {
            for (i in 0 until actionsJson.length()) {
                val obj = actionsJson.optJSONObject(i) ?: continue
                val actionType = obj.optString("actionType", "").trim()
                if (actionType.isBlank()) continue
                val permsList = mutableListOf<String>()
                val permsArr = obj.optJSONArray("permissions")
                if (permsArr != null) {
                    for (j in 0 until permsArr.length()) {
                        val p = permsArr.optString(j, "").trim()
                        if (p.isNotBlank()) permsList.add(p)
                    }
                }
                actions.add(
                    AdminActionItem(
                        actionType = actionType,
                        dailyChatLimit = if (obj.has("dailyChatLimit") && !obj.isNull("dailyChatLimit")) obj.optInt("dailyChatLimit") else null,
                        dailyImageLimit = if (obj.has("dailyImageLimit") && !obj.isNull("dailyImageLimit")) obj.optInt("dailyImageLimit") else null,
                        enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null,
                        message = if (obj.has("message") && !obj.isNull("message")) obj.optString("message") else null,
                        title = if (obj.has("title") && !obj.isNull("title")) obj.optString("title") else null,
                        imageGenEnabled = if (obj.has("imageGenEnabled") && !obj.isNull("imageGenEnabled")) obj.optBoolean("imageGenEnabled") else null,
                        photoSolverEnabled = if (obj.has("photoSolverEnabled") && !obj.isNull("photoSolverEnabled")) obj.optBoolean("photoSolverEnabled") else null,
                        notesEnabled = if (obj.has("notesEnabled") && !obj.isNull("notesEnabled")) obj.optBoolean("notesEnabled") else null,
                        systemPrompt = if (obj.has("systemPrompt") && !obj.isNull("systemPrompt")) obj.optString("systemPrompt") else null,
                        targetQuery = if (obj.has("targetQuery") && !obj.isNull("targetQuery")) obj.optString("targetQuery") else null,
                        reason = if (obj.has("reason") && !obj.isNull("reason")) obj.optString("reason") else null,
                        vipUnlimited = if (obj.has("vipUnlimited") && !obj.isNull("vipUnlimited")) obj.optBoolean("vipUnlimited") else null,
                        rankName = if (obj.has("rankName") && !obj.isNull("rankName")) obj.optString("rankName") else null,
                        badgeColorHex = if (obj.has("badgeColorHex") && !obj.isNull("badgeColorHex")) obj.optString("badgeColorHex") else null,
                        permissions = permsList
                    )
                )
            }
        }
        return AdminAssistantPlan(reply = reply, actions = actions)
    }

    suspend fun summarizeNotes(title: String, noteContent: String): String = withContext(Dispatchers.IO) {
        val prompt = buildString {
            if (title.isNotBlank()) {
                append("Topic: ").append(title.trim()).append("\n\n")
            }
            append("Summarize the following study notes into clear bullet points:\n\n")
            append(noteContent.trim())
        }
        val response = try {
            withTimeout(REQUEST_TIMEOUT_MS) {
                primarySummarizerModel.generateContent(prompt)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (FALLBACK_FREE_MODEL == PRIMARY_FREE_MODEL) {
                throw mapFriendlyAiError(e, enableWebSearch = false)
            }
            Log.w(TAG, "Primary summarizer $PRIMARY_FREE_MODEL failed; falling back to $FALLBACK_FREE_MODEL", e)
            try {
                withTimeout(REQUEST_TIMEOUT_MS) {
                    fallbackSummarizerModel.generateContent(prompt)
                }
            } catch (fallbackErr: CancellationException) {
                throw fallbackErr
            } catch (fallbackErr: Exception) {
                throw mapFriendlyAiError(fallbackErr, enableWebSearch = false)
            }
        }
        response.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Gemini returned an empty summary.")
    }

    suspend fun generateEducationalImage(
        prompt: String,
        aspectOption: ImageAspectOption
    ): Bitmap? = withTimeout(REQUEST_TIMEOUT_MS) {
        withContext(Dispatchers.IO) {
            val cleanPrompt = prompt.trim().take(500)
            require(cleanPrompt.isNotEmpty()) { "Prompt cannot be empty." }

            val (width, height) = when (aspectOption) {
                ImageAspectOption.SQUARE -> 1024 to 1024
                ImageAspectOption.LANDSCAPE -> 1280 to 720
                ImageAspectOption.PORTRAIT -> 720 to 1280
            }

            val encodedPrompt = URLEncoder.encode(cleanPrompt, "UTF-8").replace("+", "%20")
            val initialUrl = "${POLLINATIONS_BASE_URL}${encodedPrompt}?width=${width}&height=${height}&nologo=true"

            val imageBytes = fetchImageBytes(initialUrl)
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                ?: throw IllegalStateException("Unable to decode generated image. Please try another prompt.")
        }
    }

    private fun fetchImageBytes(initialUrl: String): ByteArray {
        var currentUrl = initialUrl
        var redirects = 0
        val maxRedirects = 5

        while (redirects <= maxRedirects) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 60_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AnshAIChat-Android/1.0")
                setRequestProperty("Accept", "image/*")
            }

            try {
                val statusCode = connection.responseCode
                if (statusCode in listOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("Image server returned redirect without Location header.")
                    currentUrl = URL(URL(currentUrl), location).toString()
                    redirects++
                    continue
                }

                if (statusCode == 429) {
                    throw IllegalStateException("Free image generator is temporarily busy. Please wait 1 minute and try again.")
                }

                if (statusCode !in 200..299) {
                    throw IOException("Image generator returned HTTP $statusCode. Please try again shortly.")
                }

                connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_IMAGE_BYTES) {
                            throw IOException("Generated image exceeded maximum supported size.")
                        }
                        output.write(buffer, 0, read)
                    }
                    val bytes = output.toByteArray()
                    if (bytes.isEmpty()) {
                        throw IOException("Image server returned empty image data.")
                    }
                    return bytes
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects while fetching generated image.")
    }
}
