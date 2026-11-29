package com.example.data

import android.graphics.Bitmap
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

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

    private var cachedPromptKey: String? = null
    private var cachedStudyTutorModel: GenerativeModel? = null

    private fun getStudyTutorModel(customSystemPrompt: String): GenerativeModel {
        val fullInstruction = buildFullSystemPrompt(customSystemPrompt)
        if (cachedPromptKey == fullInstruction && cachedStudyTutorModel != null) {
            return cachedStudyTutorModel!!
        }
        val model = Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
            },
            tools = listOf(Tool.googleSearch()),
            systemInstruction = content {
                text(fullInstruction)
            }
        )
        cachedPromptKey = fullInstruction
        cachedStudyTutorModel = model
        return model
    }

    private fun buildFullSystemPrompt(customSystemPrompt: String): String {
        val base = customSystemPrompt.trim().ifBlank { DEFAULT_ANSH_SYSTEM_PROMPT }
        return buildString {
            append(base)
            append("\n\nMANDATORY PLATFORM RULES (ALWAYS ENFORCED):\n")
            append("- Tone: Always speak with complete respect, politeness, and kindness.\n")
            append("- Safety: Strictly refuse any illegal, harmful, abusive, dangerous, or unethical request without exception.\n")
            append("- Exact Language & Script Matching: Detect the user's exact language and script (English, Hindi Devanagari, Hinglish Latin, Bengali, Tamil, etc.) and always reply in that exact same language and script.\n")
            append("- Accuracy & Web Verification: Use Google Search whenever unsure, needing up-to-date/real-time info, or verifying facts. For math and study problems, verify every step and formula carefully before concluding. Never guess.")
        }
    }

    private val summarizerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                temperature = 0.2f
            },
            systemInstruction = content {
                text(
                    "You are an expert, polite academic note summarizer. Detect the user's exact language and script and reply in that same language and script. " +
                        "Convert student notes into crisp, memorable bullet points starting with '• '. " +
                        "Highlight key definitions, formulas, dates, and exam-ready takeaways. Strictly refuse harmful or illegal content."
                )
            }
        )
    }

    private val adminAssistantModel by lazy {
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

        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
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
            }
        )
    }

    private val squareImageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private val landscapeImageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(AspectRatio.LANDSCAPE_16x9)
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        )
    }

    private val portraitImageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(AspectRatio.PORTRAIT_9x16)
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        )
    }

    fun streamStudyAnswer(
        recentHistory: List<ChatMessage>,
        userPrompt: String,
        homeworkBitmap: Bitmap?,
        customSystemPrompt: String = DEFAULT_ANSH_SYSTEM_PROMPT
    ): Flow<StreamedAiChunk> = flow {
        val model = getStudyTutorModel(customSystemPrompt)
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
        val chat = model.startChat(history = historyContent)
        val inputContent = content("user") {
            if (homeworkBitmap != null) {
                image(homeworkBitmap)
            }
            val effectivePrompt = userPrompt.ifBlank {
                "Please read this homework or textbook question from the photo and solve it accurately step-by-step."
            }
            text(effectivePrompt)
        }
        val accumulated = StringBuilder()
        val seenUrls = LinkedHashSet<String>()
        val discoveredSources = mutableListOf<SearchSource>()

        withTimeout(65_000L) {
            chat.sendMessageStream(inputContent).collect { chunk ->
                val part = chunk.text.orEmpty()
                if (part.isNotEmpty()) {
                    accumulated.append(part)
                }

                // Extract Google Search grounding sources if present
                val groundingChunks = chunk.candidates.firstOrNull()
                    ?.groundingMetadata
                    ?.groundingChunks
                    .orEmpty()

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
                    emit(
                        StreamedAiChunk(
                            text = accumulated.toString(),
                            sources = discoveredSources.toList()
                        )
                    )
                }
            }
        }
    }

    suspend fun runAdminAssistant(
        instruction: String,
        recentHistory: List<AdminAssistantMessage>,
        liveContextSummary: String
    ): AdminAssistantPlan {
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

        val response = withTimeout(60_000L) {
            adminAssistantModel.generateContent(prompt)
        }
        val rawJson = response.text?.trim()
            ?: throw IllegalStateException("Admin AI Assistant returned an empty response.")

        return parseAdminAssistantPlan(rawJson)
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

    suspend fun summarizeNotes(title: String, noteContent: String): String {
        val prompt = buildString {
            if (title.isNotBlank()) {
                append("Topic: ").append(title.trim()).append("\n\n")
            }
            append("Summarize the following study notes into clear bullet points:\n\n")
            append(noteContent.trim())
        }
        val response = withTimeout(60_000L) {
            summarizerModel.generateContent(prompt)
        }
        return response.text?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Gemini returned an empty summary.")
    }

    suspend fun generateEducationalImage(
        prompt: String,
        aspectOption: ImageAspectOption
    ): Bitmap? {
        val model = when (aspectOption) {
            ImageAspectOption.SQUARE -> squareImageModel
            ImageAspectOption.LANDSCAPE -> landscapeImageModel
            ImageAspectOption.PORTRAIT -> portraitImageModel
        }
        val response = withTimeout(60_000L) {
            model.generateContent(prompt)
        }
        val imagePart = response.candidates.firstOrNull()
            ?.content?.parts?.filterIsInstance<ImagePart>()
            ?.firstOrNull()
        return imagePart?.image
    }
}
