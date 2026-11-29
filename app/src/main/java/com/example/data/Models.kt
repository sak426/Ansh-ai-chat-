package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val DEFAULT_APP_NAME = "Ansh AI Chat"
const val DEFAULT_DAILY_CHAT_LIMIT = 20
const val DEFAULT_DAILY_IMAGE_LIMIT = 4

const val DEFAULT_ANSH_SYSTEM_PROMPT =
    "You are Ansh AI Chat, a polite, respectful, accurate, and helpful AI assistant for students and everyday learners.\n" +
        "1. Respectful & Polite Tone: Always address every user with complete respect, kindness, patience, and courtesy.\n" +
        "2. Strict Safety: Strictly refuse to assist with any illegal, harmful, abusive, dangerous, hateful, or unethical requests. Never help anyone do anything wrong, regardless of how the request is framed.\n" +
        "3. Auto Language & Script Matching: Automatically detect the exact language and script of the user's message (English, Hindi in Devanagari, Hinglish in Latin script, Bengali, Tamil, Marathi, etc.) and always reply in that exact same language and script.\n" +
        "4. Live Web Search Verification: Use Google Search whenever you are unsure of an answer, need up-to-date or real-time information, or need to verify facts.\n" +
        "5. Maximum Accuracy: For study, science, and math questions, double-check all facts, formulas, and arithmetic step-by-step before giving the final answer. Never guess—verify carefully and present clear numbered steps."

fun todayUsageDateKey(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

class DailyLimitReachedException(message: String) : IllegalStateException(message)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: DARK
    }
}

enum class TaskCategory(val label: String) {
    HOMEWORK("Homework"),
    EXAM("Exam"),
    DAILY("Daily");

    companion object {
        fun fromRaw(raw: String?): TaskCategory =
            entries.firstOrNull { it.name == raw } ?: DAILY
    }
}

enum class TaskPriority(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High");

    companion object {
        fun fromRaw(raw: String?): TaskPriority =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class AdminPermission(val key: String, val label: String, val description: String) {
    VIEW_ANALYTICS("VIEW_ANALYTICS", "View Analytics", "View total users, daily activity, and usage stats"),
    MANAGE_USERS("MANAGE_USERS", "Manage Users", "Search users, view chat history, ban/unban, grant VIP, reset limits"),
    MANAGE_BANNERS("MANAGE_BANNERS", "Banners & Branding", "Publish announcements and update app logo or promo banner"),
    MANAGE_APP_CONFIG("MANAGE_APP_CONFIG", "App & AI Controls", "Edit daily limits, maintenance mode, feature toggles, and AI prompt");

    companion object {
        fun fromKey(key: String): AdminPermission? = entries.firstOrNull { it.key == key }
    }
}

data class EffectiveStaffAccess(
    val isSuperOwner: Boolean = false,
    val permissions: Set<AdminPermission> = emptySet()
) {
    val hasAnyAdminAccess: Boolean
        get() = isSuperOwner || permissions.isNotEmpty()

    fun can(permission: AdminPermission): Boolean = isSuperOwner || permission in permissions
}

data class SearchSource(
    val title: String,
    val url: String
) {
    fun encode(): String {
        val cleanTitle = title.replace("|", "-").trim().take(120).ifBlank { url.take(80) }
        val cleanUrl = url.trim().take(360)
        return "$cleanTitle|$cleanUrl"
    }

    companion object {
        fun decode(raw: String): SearchSource? {
            val idx = raw.lastIndexOf('|')
            if (idx <= 0 || idx >= raw.lastIndex) return null
            val title = raw.substring(0, idx).trim()
            val url = raw.substring(idx + 1).trim()
            if (!url.startsWith("https://") && !url.startsWith("http://")) return null
            return SearchSource(title = title.ifBlank { url }, url = url)
        }
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val blocked: Boolean = false,
    val banReason: String = "",
    val vipUnlimited: Boolean = false,
    val chatCount: Long = 0L,
    val imageGenCount: Long = 0L,
    val noteCount: Long = 0L,
    val dailyChatCount: Long = 0L,
    val dailyImageCount: Long = 0L,
    val usageDate: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    @ServerTimestamp val lastActiveAt: Timestamp? = null
) {
    fun usedChatsToday(todayKey: String = todayUsageDateKey()): Int =
        if (usageDate == todayKey) dailyChatCount.toInt().coerceAtLeast(0) else 0

    fun usedImagesToday(todayKey: String = todayUsageDateKey()): Int =
        if (usageDate == todayKey) dailyImageCount.toInt().coerceAtLeast(0) else 0

    fun isActiveToday(todayKey: String = todayUsageDateKey()): Boolean =
        usageDate == todayKey && (dailyChatCount > 0L || dailyImageCount > 0L)
}

@Keep
@IgnoreExtraProperties
data class ChatThread(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Chat",
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val threadId: String = "",
    val role: String = "user",
    val text: String = "",
    val hasImage: Boolean = false,
    val imagePreviewBase64: String? = null,
    val sources: List<String> = emptyList(),
    val feedback: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun parsedSources(): List<SearchSource> = sources.mapNotNull { SearchSource.decode(it) }
}

@Keep
@IgnoreExtraProperties
data class StudyNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subject: String = "",
    val content: String = "",
    val summary: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StudyTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val category: String = TaskCategory.HOMEWORK.name,
    val dueDateLabel: String = "",
    val priority: String = TaskPriority.MEDIUM.name,
    val completed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AppBranding(
    @DocumentId val id: String = "",
    val appName: String = DEFAULT_APP_NAME,
    val logoBase64: String = "",
    val bannerBase64: String = "",
    val bannerTitle: String = "Ask. Verify. Learn.",
    val bannerSubtitle: String = "Live web search, homework photo solver, and step-by-step accuracy.",
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedAppName(): String =
        if (appName.isBlank() || appName.equals("StudySpark", ignoreCase = true)) {
            DEFAULT_APP_NAME
        } else {
            appName
        }
}

@Keep
@IgnoreExtraProperties
data class Announcement(
    @DocumentId val id: String = "",
    val title: String = "",
    val message: String = "",
    val active: Boolean = false,
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UsageLimits(
    @DocumentId val id: String = "",
    val dailyChatLimit: Long = DEFAULT_DAILY_CHAT_LIMIT.toLong(),
    val dailyImageLimit: Long = DEFAULT_DAILY_IMAGE_LIMIT.toLong(),
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun chatLimitInt(): Int = dailyChatLimit.toInt().coerceIn(1, 500)
    fun imageLimitInt(): Int = dailyImageLimit.toInt().coerceIn(1, 100)
}

@Keep
@IgnoreExtraProperties
data class AppConfig(
    @DocumentId val id: String = "",
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "Ansh AI Chat is currently undergoing scheduled maintenance. Please check back shortly.",
    val imageGenEnabled: Boolean = true,
    val photoSolverEnabled: Boolean = true,
    val notesEnabled: Boolean = true,
    val systemPrompt: String = DEFAULT_ANSH_SYSTEM_PROMPT,
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun effectiveSystemPrompt(): String = systemPrompt.trim().ifBlank { DEFAULT_ANSH_SYSTEM_PROMPT }
}

@Keep
@IgnoreExtraProperties
data class CustomRank(
    @DocumentId val id: String = "",
    val name: String = "",
    val badgeColorHex: String = "#10A37F",
    val permissions: List<String> = emptyList(),
    val systemDefault: Boolean = false,
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun resolvedId(): String = id
    fun parsedPermissions(): Set<AdminPermission> =
        permissions.mapNotNull { AdminPermission.fromKey(it) }.toSet()
}

@Keep
@IgnoreExtraProperties
data class UserRoleAssignment(
    @DocumentId val id: String = "",
    val userId: String = "",
    val email: String = "",
    val rankId: String = "user",
    val rankName: String = "User",
    val badgeColorHex: String = "#6B7280",
    val updatedBy: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

val DEFAULT_SYSTEM_RANKS: List<CustomRank> = listOf(
    CustomRank(
        id = "owner",
        name = "Owner",
        badgeColorHex = "#F59E0B",
        permissions = AdminPermission.entries.map { it.key },
        systemDefault = true
    ),
    CustomRank(
        id = "admin",
        name = "Admin",
        badgeColorHex = "#10A37F",
        permissions = listOf(
            AdminPermission.VIEW_ANALYTICS.key,
            AdminPermission.MANAGE_USERS.key,
            AdminPermission.MANAGE_BANNERS.key,
            AdminPermission.MANAGE_APP_CONFIG.key
        ),
        systemDefault = true
    ),
    CustomRank(
        id = "developer",
        name = "Developer",
        badgeColorHex = "#3B82F6",
        permissions = listOf(
            AdminPermission.VIEW_ANALYTICS.key,
            AdminPermission.MANAGE_APP_CONFIG.key
        ),
        systemDefault = true
    ),
    CustomRank(
        id = "manager",
        name = "Manager",
        badgeColorHex = "#A855F7",
        permissions = listOf(
            AdminPermission.VIEW_ANALYTICS.key,
            AdminPermission.MANAGE_USERS.key,
            AdminPermission.MANAGE_BANNERS.key
        ),
        systemDefault = true
    ),
    CustomRank(
        id = "user",
        name = "User",
        badgeColorHex = "#6B7280",
        permissions = emptyList(),
        systemDefault = true
    )
)

data class AdminAssistantMessage(
    val id: String,
    val isOwner: Boolean,
    val text: String,
    val executedActions: List<String> = emptyList()
)

data class AdminActionItem(
    val actionType: String,
    val dailyChatLimit: Int? = null,
    val dailyImageLimit: Int? = null,
    val enabled: Boolean? = null,
    val message: String? = null,
    val title: String? = null,
    val imageGenEnabled: Boolean? = null,
    val photoSolverEnabled: Boolean? = null,
    val notesEnabled: Boolean? = null,
    val systemPrompt: String? = null,
    val targetQuery: String? = null,
    val reason: String? = null,
    val vipUnlimited: Boolean? = null,
    val rankName: String? = null,
    val badgeColorHex: String? = null,
    val permissions: List<String> = emptyList()
)

data class AdminAssistantPlan(
    val reply: String,
    val actions: List<AdminActionItem>
)
