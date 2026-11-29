package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.AdminActionItem
import com.example.data.AdminAssistantMessage
import com.example.data.AdminControlRepository
import com.example.data.AdminPermission
import com.example.data.AiStudyRepository
import com.example.data.Announcement
import com.example.data.AppConfig
import com.example.data.ChatMessage
import com.example.data.CustomRank
import com.example.data.DEFAULT_SYSTEM_RANKS
import com.example.data.EffectiveStaffAccess
import com.example.data.UiState
import com.example.data.UsageLimits
import com.example.data.UserProfile
import com.example.data.UserRoleAssignment
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class AdminFeedbackState(
    val isSaving: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

class AdminViewModel(
    private val adminRepository: AdminControlRepository,
    private val aiRepository: AiStudyRepository,
    private val staffUid: String,
    private val staffAccess: EffectiveStaffAccess
) : ViewModel() {

    private val canReadUsers = staffAccess.can(AdminPermission.VIEW_ANALYTICS) ||
        staffAccess.can(AdminPermission.MANAGE_USERS)

    val usersState: StateFlow<UiState<List<UserProfile>>> = if (canReadUsers) {
        adminRepository.observeAllUsers(staffUid)
            .map<List<UserProfile>, UiState<List<UserProfile>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Error observing users", root)
                emit(UiState.Error(root.message ?: "Unable to load users list"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )
    } else {
        MutableStateFlow<UiState<List<UserProfile>>>(UiState.Success(emptyList())).asStateFlow()
    }

    // STRICTLY OWNER-ONLY private ranks & role assignments
    val customRanks: StateFlow<List<CustomRank>> = if (staffAccess.isSuperOwner) {
        adminRepository.observeAllCustomRanks(staffUid)
            .catch { error ->
                if (error is CancellationException) throw error
                emit(DEFAULT_SYSTEM_RANKS)
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = DEFAULT_SYSTEM_RANKS
            )
    } else {
        flowOf(emptyList<CustomRank>()).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )
    }

    val userRoles: StateFlow<List<UserRoleAssignment>> = if (staffAccess.isSuperOwner) {
        adminRepository.observeAllUserRoles(staffUid)
            .catch { error ->
                if (error is CancellationException) throw error
                emit(emptyList())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = emptyList()
            )
    } else {
        flowOf(emptyList<UserRoleAssignment>()).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = emptyList()
        )
    }

    private val _feedbackState = MutableStateFlow(AdminFeedbackState())
    val feedbackState: StateFlow<AdminFeedbackState> = _feedbackState.asStateFlow()

    private val _inspectedUser = MutableStateFlow<UserProfile?>(null)
    val inspectedUser: StateFlow<UserProfile?> = _inspectedUser.asStateFlow()

    private val _inspectedHistoryState = MutableStateFlow<UiState<List<ChatMessage>>>(UiState.Success(emptyList()))
    val inspectedHistoryState: StateFlow<UiState<List<ChatMessage>>> = _inspectedHistoryState.asStateFlow()

    private val _assistantMessages = MutableStateFlow(
        listOf(
            AdminAssistantMessage(
                id = "welcome",
                isOwner = false,
                text = "Welcome, Owner. I have direct live access to Firestore controls for Ansh AI Chat. Ask me to update daily limits, toggle maintenance mode, enable/disable features, edit the AI system prompt, publish/remove banners, manage users (ban, VIP, reset limits), or create & assign private ranks."
            )
        )
    )
    val assistantMessages: StateFlow<List<AdminAssistantMessage>> = _assistantMessages.asStateFlow()

    private val _isAssistantWorking = MutableStateFlow(false)
    val isAssistantWorking: StateFlow<Boolean> = _isAssistantWorking.asStateFlow()

    init {
        if (staffAccess.isSuperOwner) {
            viewModelScope.launch {
                adminRepository.ensureDefaultRanksSeeded(staffUid)
            }
        }
    }

    fun clearFeedback() {
        _feedbackState.update { it.copy(message = null, error = null) }
    }

    // --- USER MANAGEMENT ---

    fun banOrUnbanUser(user: UserProfile, blocked: Boolean, reason: String) {
        if (!staffAccess.can(AdminPermission.MANAGE_USERS)) return
        if (user.userId == staffUid) {
            _feedbackState.update { it.copy(error = "You cannot ban your own account.") }
            return
        }
        viewModelScope.launch {
            adminRepository.banOrUnbanUser(user.userId, blocked, reason).fold(
                onSuccess = {
                    val verb = if (blocked) "banned" else "unbanned"
                    _feedbackState.update { it.copy(message = "${user.displayName} has been $verb.", error = null) }
                },
                onFailure = { err ->
                    _feedbackState.update { it.copy(error = err.localizedMessage ?: "Failed to update user.") }
                }
            )
        }
    }

    fun toggleUserVip(user: UserProfile) {
        if (!staffAccess.can(AdminPermission.MANAGE_USERS)) return
        viewModelScope.launch {
            val nextVip = !user.vipUnlimited
            adminRepository.setUserVipUnlimited(user.userId, nextVip).fold(
                onSuccess = {
                    val label = if (nextVip) "granted VIP Unlimited access" else "returned to standard daily limits"
                    _feedbackState.update { it.copy(message = "${user.displayName} $label.", error = null) }
                },
                onFailure = { err ->
                    _feedbackState.update { it.copy(error = err.localizedMessage ?: "Failed to update VIP status.") }
                }
            )
        }
    }

    fun resetUserDailyLimits(user: UserProfile) {
        if (!staffAccess.can(AdminPermission.MANAGE_USERS)) return
        viewModelScope.launch {
            adminRepository.resetUserDailyLimits(user.userId).fold(
                onSuccess = {
                    _feedbackState.update { it.copy(message = "Daily limits reset for ${user.displayName}.", error = null) }
                },
                onFailure = { err ->
                    _feedbackState.update { it.copy(error = err.localizedMessage ?: "Failed to reset daily limits.") }
                }
            )
        }
    }

    fun inspectUserChatHistory(user: UserProfile) {
        if (!staffAccess.can(AdminPermission.MANAGE_USERS)) return
        _inspectedUser.value = user
        _inspectedHistoryState.value = UiState.Loading
        viewModelScope.launch {
            adminRepository.fetchUserChatHistory(user.userId).fold(
                onSuccess = { msgs -> _inspectedHistoryState.value = UiState.Success(msgs) },
                onFailure = { err ->
                    _inspectedHistoryState.value = UiState.Error(err.localizedMessage ?: "Could not load chat history.")
                }
            )
        }
    }

    fun closeUserChatHistory() {
        _inspectedUser.value = null
    }

    // --- OWNER-ONLY PRIVATE ROLES & CUSTOM RANKS ---

    fun saveCustomRank(
        rankId: String?,
        name: String,
        badgeColorHex: String,
        permissions: List<String>,
        systemDefault: Boolean = false
    ) {
        if (!staffAccess.isSuperOwner) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.saveCustomRank(rankId, name, badgeColorHex, permissions, systemDefault).fold(
                onSuccess = { saved ->
                    _feedbackState.update {
                        it.copy(isSaving = false, message = "Private rank '${saved.name}' saved.")
                    }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to save rank.")
                    }
                }
            )
        }
    }

    fun deleteCustomRank(rank: CustomRank) {
        if (!staffAccess.isSuperOwner) return
        viewModelScope.launch {
            adminRepository.deleteCustomRank(rank.resolvedId()).fold(
                onSuccess = {
                    _feedbackState.update { it.copy(message = "Rank '${rank.name}' deleted.", error = null) }
                },
                onFailure = { err ->
                    _feedbackState.update { it.copy(error = err.localizedMessage ?: "Failed to delete rank.") }
                }
            )
        }
    }

    fun assignUserRole(targetUser: UserProfile, rank: CustomRank) {
        if (!staffAccess.isSuperOwner) return
        viewModelScope.launch {
            adminRepository.assignUserRole(targetUser.userId, targetUser.email, rank).fold(
                onSuccess = {
                    _feedbackState.update {
                        it.copy(message = "Assigned private rank '${rank.name}' to ${targetUser.email}.", error = null)
                    }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(error = err.localizedMessage ?: "Failed to assign role.")
                    }
                }
            )
        }
    }

    // --- APP CONTROLS, LIMITS, BRANDING & ANNOUNCEMENTS ---

    fun saveAppConfig(config: AppConfig) {
        if (!staffAccess.can(AdminPermission.MANAGE_APP_CONFIG)) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.saveAppConfig(config).fold(
                onSuccess = {
                    _feedbackState.update { it.copy(isSaving = false, message = "App controls saved live!") }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to save app config.")
                    }
                }
            )
        }
    }

    fun saveUsageLimits(dailyChatLimit: Int, dailyImageLimit: Int) {
        if (!staffAccess.can(AdminPermission.MANAGE_APP_CONFIG)) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.saveUsageLimits(dailyChatLimit, dailyImageLimit).fold(
                onSuccess = {
                    _feedbackState.update {
                        it.copy(
                            isSaving = false,
                            message = "Daily limits updated ($dailyChatLimit questions, $dailyImageLimit images/day)!"
                        )
                    }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to save daily limits.")
                    }
                }
            )
        }
    }

    fun saveBranding(
        appName: String,
        logoBase64: String,
        bannerBase64: String,
        bannerTitle: String,
        bannerSubtitle: String
    ) {
        if (!staffAccess.can(AdminPermission.MANAGE_BANNERS)) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.saveBranding(appName, logoBase64, bannerBase64, bannerTitle, bannerSubtitle).fold(
                onSuccess = {
                    _feedbackState.update { it.copy(isSaving = false, message = "Branding updated live!") }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to save branding.")
                    }
                }
            )
        }
    }

    fun saveAnnouncement(title: String, message: String, active: Boolean) {
        if (!staffAccess.can(AdminPermission.MANAGE_BANNERS)) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.saveAnnouncement(title, message, active).fold(
                onSuccess = {
                    val msg = if (active) "Announcement published live!" else "Announcement hidden."
                    _feedbackState.update { it.copy(isSaving = false, message = msg) }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to save announcement.")
                    }
                }
            )
        }
    }

    fun removeAnnouncement() {
        if (!staffAccess.can(AdminPermission.MANAGE_BANNERS)) return
        viewModelScope.launch {
            _feedbackState.update { it.copy(isSaving = true, message = null, error = null) }
            adminRepository.removeAnnouncement().fold(
                onSuccess = {
                    _feedbackState.update { it.copy(isSaving = false, message = "Announcement removed.") }
                },
                onFailure = { err ->
                    _feedbackState.update {
                        it.copy(isSaving = false, error = err.localizedMessage ?: "Failed to remove announcement.")
                    }
                }
            )
        }
    }

    // --- OWNER-ONLY ADMIN AI ASSISTANT ---

    fun sendAdminAssistantCommand(
        rawInstruction: String,
        currentConfig: AppConfig,
        currentLimits: UsageLimits,
        currentAnnouncement: Announcement?,
        todayKey: String
    ) {
        if (!staffAccess.isSuperOwner) return
        val instruction = rawInstruction.trim()
        if (instruction.isEmpty() || _isAssistantWorking.value) return

        val ownerMsg = AdminAssistantMessage(
            id = UUID.randomUUID().toString(),
            isOwner = true,
            text = instruction
        )
        _assistantMessages.update { it + ownerMsg }
        _isAssistantWorking.value = true

        viewModelScope.launch {
            try {
                val users = (usersState.value as? UiState.Success)?.data.orEmpty()
                val ranks = customRanks.value
                val roles = userRoles.value.associateBy { it.userId }
                val activeTodayCount = users.count { it.isActiveToday(todayKey) }
                val totalQ = users.sumOf { it.chatCount }
                val totalImg = users.sumOf { it.imageGenCount }

                val contextSummary = buildString {
                    appendLine("Analytics: totalUsers=${users.size}, activeToday=$activeTodayCount, totalQuestions=$totalQ, totalImages=$totalImg")
                    appendLine("DailyLimits: chat=${currentLimits.chatLimitInt()}, images=${currentLimits.imageLimitInt()}")
                    appendLine(
                        "AppConfig: maintenanceMode=${currentConfig.maintenanceMode}, " +
                            "maintenanceMessage=\"${currentConfig.maintenanceMessage}\", " +
                            "imageGenEnabled=${currentConfig.imageGenEnabled}, " +
                            "photoSolverEnabled=${currentConfig.photoSolverEnabled}, " +
                            "notesEnabled=${currentConfig.notesEnabled}"
                    )
                    appendLine("Announcement: active=${currentAnnouncement?.active == true}, title=\"${currentAnnouncement?.title.orEmpty()}\", message=\"${currentAnnouncement?.message.orEmpty()}\"")
                    appendLine("Ranks: " + ranks.joinToString("; ") { "${it.name}(id=${it.resolvedId()}, color=${it.badgeColorHex}, perms=${it.permissions})" })
                    appendLine("Users (up to 40): " + users.take(40).joinToString("; ") { u ->
                        val r = roles[u.userId]?.rankName ?: "User"
                        "${u.displayName} <${u.email}> uid=${u.userId} rank=$r vip=${u.vipUnlimited} banned=${u.blocked} todayQ=${u.usedChatsToday(todayKey)} todayImg=${u.usedImagesToday(todayKey)}"
                    })
                }

                val plan = aiRepository.runAdminAssistant(
                    instruction = instruction,
                    recentHistory = _assistantMessages.value,
                    liveContextSummary = contextSummary
                )

                var workingConfig = currentConfig
                var workingLimits = currentLimits
                var workingRanks = ranks.toMutableList()
                val executionLogs = mutableListOf<String>()

                for (action in plan.actions) {
                    val outcome = executeAdminAction(
                        action = action,
                        users = users,
                        currentConfig = workingConfig,
                        currentLimits = workingLimits,
                        availableRanks = workingRanks,
                        onConfigUpdated = { workingConfig = it },
                        onLimitsUpdated = { workingLimits = it },
                        onRankAddedOrUpdated = { updated ->
                            workingRanks.removeAll { it.resolvedId() == updated.resolvedId() }
                            workingRanks.add(updated)
                        }
                    )
                    executionLogs.add(outcome)
                }

                val replyMsg = AdminAssistantMessage(
                    id = UUID.randomUUID().toString(),
                    isOwner = false,
                    text = plan.reply.ifBlank {
                        if (executionLogs.isNotEmpty()) "All requested Firestore changes have been processed."
                        else "How else can I help you manage Ansh AI Chat?"
                    },
                    executedActions = executionLogs
                )
                _assistantMessages.update { it + replyMsg }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Admin AI Assistant command failed", e)
                val errMsg = AdminAssistantMessage(
                    id = UUID.randomUUID().toString(),
                    isOwner = false,
                    text = "I couldn't complete that command: ${e.localizedMessage ?: "Unknown error"}."
                )
                _assistantMessages.update { it + errMsg }
            } finally {
                _isAssistantWorking.value = false
            }
        }
    }

    private suspend fun executeAdminAction(
        action: AdminActionItem,
        users: List<UserProfile>,
        currentConfig: AppConfig,
        currentLimits: UsageLimits,
        availableRanks: List<CustomRank>,
        onConfigUpdated: (AppConfig) -> Unit,
        onLimitsUpdated: (UsageLimits) -> Unit,
        onRankAddedOrUpdated: (CustomRank) -> Unit
    ): String {
        return when (action.actionType) {
            "SET_DAILY_LIMITS" -> {
                val chatLim = (action.dailyChatLimit ?: currentLimits.chatLimitInt()).coerceIn(1, 500)
                val imgLim = (action.dailyImageLimit ?: currentLimits.imageLimitInt()).coerceIn(1, 100)
                adminRepository.saveUsageLimits(chatLim, imgLim).fold(
                    onSuccess = {
                        onLimitsUpdated(currentLimits.copy(dailyChatLimit = chatLim.toLong(), dailyImageLimit = imgLim.toLong()))
                        "Updated daily limits to $chatLim questions & $imgLim images/day"
                    },
                    onFailure = { "Failed to update daily limits: ${it.localizedMessage}" }
                )
            }

            "SET_MAINTENANCE_MODE" -> {
                val nextEnabled = action.enabled ?: !currentConfig.maintenanceMode
                val nextMsg = action.message?.takeIf { it.isNotBlank() } ?: currentConfig.maintenanceMessage
                val updated = currentConfig.copy(maintenanceMode = nextEnabled, maintenanceMessage = nextMsg)
                adminRepository.saveAppConfig(updated).fold(
                    onSuccess = {
                        onConfigUpdated(updated)
                        if (nextEnabled) "Enabled Maintenance Mode (\"$nextMsg\")" else "Disabled Maintenance Mode"
                    },
                    onFailure = { "Failed to toggle Maintenance Mode: ${it.localizedMessage}" }
                )
            }

            "SET_FEATURE_TOGGLES" -> {
                val updated = currentConfig.copy(
                    imageGenEnabled = action.imageGenEnabled ?: currentConfig.imageGenEnabled,
                    photoSolverEnabled = action.photoSolverEnabled ?: currentConfig.photoSolverEnabled,
                    notesEnabled = action.notesEnabled ?: currentConfig.notesEnabled
                )
                adminRepository.saveAppConfig(updated).fold(
                    onSuccess = {
                        onConfigUpdated(updated)
                        "Updated features: ImageGen=${updated.imageGenEnabled}, PhotoSolver=${updated.photoSolverEnabled}, Notes=${updated.notesEnabled}"
                    },
                    onFailure = { "Failed to update feature toggles: ${it.localizedMessage}" }
                )
            }

            "SET_SYSTEM_PROMPT" -> {
                val prompt = action.systemPrompt?.trim().orEmpty()
                if (prompt.isBlank()) return "Skipped system prompt update (empty prompt)."
                val updated = currentConfig.copy(systemPrompt = prompt)
                adminRepository.saveAppConfig(updated).fold(
                    onSuccess = {
                        onConfigUpdated(updated)
                        "Updated live AI system prompt (${prompt.length} chars)"
                    },
                    onFailure = { "Failed to update system prompt: ${it.localizedMessage}" }
                )
            }

            "PUBLISH_ANNOUNCEMENT" -> {
                val title = action.title?.trim()?.ifBlank { "Announcement" } ?: "Announcement"
                val msg = action.message?.trim().orEmpty()
                val active = action.enabled ?: true
                adminRepository.saveAnnouncement(title, msg, active).fold(
                    onSuccess = { "Published announcement: \"$title\"" },
                    onFailure = { "Failed to publish announcement: ${it.localizedMessage}" }
                )
            }

            "REMOVE_ANNOUNCEMENT" -> {
                adminRepository.removeAnnouncement().fold(
                    onSuccess = { "Removed live announcement banner" },
                    onFailure = { "Failed to remove announcement: ${it.localizedMessage}" }
                )
            }

            "BAN_USER" -> {
                val target = resolveUser(users, action.targetQuery)
                    ?: return "Could not find user matching '${action.targetQuery}'."
                val reason = action.reason?.ifBlank { null } ?: "Suspended by Owner"
                adminRepository.banOrUnbanUser(target.userId, true, reason).fold(
                    onSuccess = { "Banned ${target.email} (Reason: $reason)" },
                    onFailure = { "Failed to ban ${target.email}: ${it.localizedMessage}" }
                )
            }

            "UNBAN_USER" -> {
                val target = resolveUser(users, action.targetQuery)
                    ?: return "Could not find user matching '${action.targetQuery}'."
                adminRepository.banOrUnbanUser(target.userId, false, "").fold(
                    onSuccess = { "Unbanned ${target.email}" },
                    onFailure = { "Failed to unban ${target.email}: ${it.localizedMessage}" }
                )
            }

            "SET_USER_VIP" -> {
                val target = resolveUser(users, action.targetQuery)
                    ?: return "Could not find user matching '${action.targetQuery}'."
                val vip = action.vipUnlimited ?: true
                adminRepository.setUserVipUnlimited(target.userId, vip).fold(
                    onSuccess = {
                        if (vip) "Granted VIP Unlimited access to ${target.email}"
                        else "Revoked VIP Unlimited access for ${target.email}"
                    },
                    onFailure = { "Failed to update VIP for ${target.email}: ${it.localizedMessage}" }
                )
            }

            "RESET_USER_DAILY_LIMITS" -> {
                val target = resolveUser(users, action.targetQuery)
                    ?: return "Could not find user matching '${action.targetQuery}'."
                adminRepository.resetUserDailyLimits(target.userId).fold(
                    onSuccess = { "Reset today's daily limits for ${target.email}" },
                    onFailure = { "Failed to reset limits for ${target.email}: ${it.localizedMessage}" }
                )
            }

            "CREATE_OR_UPDATE_RANK" -> {
                val rankName = action.rankName?.trim().orEmpty()
                if (rankName.isBlank()) return "Skipped rank creation (missing rank name)."
                val existing = availableRanks.firstOrNull {
                    it.name.equals(rankName, ignoreCase = true) || it.resolvedId().equals(rankName, ignoreCase = true)
                }
                val color = action.badgeColorHex ?: existing?.badgeColorHex ?: "#10A37F"
                val perms = if (action.permissions.isNotEmpty()) action.permissions else existing?.permissions.orEmpty()
                adminRepository.saveCustomRank(existing?.resolvedId(), rankName, color, perms, existing?.systemDefault == true).fold(
                    onSuccess = { saved ->
                        onRankAddedOrUpdated(saved)
                        "Saved private rank '${saved.name}' ($color) with ${saved.permissions.size} permissions"
                    },
                    onFailure = { "Failed to save rank '$rankName': ${it.localizedMessage}" }
                )
            }

            "DELETE_RANK" -> {
                val query = action.rankName?.trim().orEmpty()
                val match = availableRanks.firstOrNull {
                    it.name.equals(query, ignoreCase = true) || it.resolvedId().equals(query, ignoreCase = true)
                } ?: return "Rank '$query' not found."
                adminRepository.deleteCustomRank(match.resolvedId()).fold(
                    onSuccess = { "Deleted private rank '${match.name}'" },
                    onFailure = { "Failed to delete rank '${match.name}': ${it.localizedMessage}" }
                )
            }

            "ASSIGN_USER_ROLE" -> {
                val target = resolveUser(users, action.targetQuery)
                    ?: return "Could not find user matching '${action.targetQuery}'."
                val rankQuery = action.rankName?.trim().orEmpty()
                val rank = availableRanks.firstOrNull {
                    it.name.equals(rankQuery, ignoreCase = true) || it.resolvedId().equals(rankQuery, ignoreCase = true)
                } ?: return "Rank '$rankQuery' not found. Create it first."
                adminRepository.assignUserRole(target.userId, target.email, rank).fold(
                    onSuccess = { "Assigned private rank '${rank.name}' to ${target.email}" },
                    onFailure = { "Failed to assign rank to ${target.email}: ${it.localizedMessage}" }
                )
            }

            else -> "Ignored unsupported action: ${action.actionType}"
        }
    }

    private fun resolveUser(users: List<UserProfile>, query: String?): UserProfile? {
        val q = query?.trim()?.lowercase().orEmpty()
        if (q.isBlank()) return null
        return users.firstOrNull { it.email.equals(q, ignoreCase = true) || it.userId.equals(q, ignoreCase = true) }
            ?: users.firstOrNull {
                it.email.lowercase().contains(q) || it.displayName.lowercase().contains(q)
            }
    }

    companion object {
        private const val TAG = "AdminViewModel"
        private const val STOP_TIMEOUT_MS = 5000L

        fun provideFactory(
            staffUid: String,
            staffAccess: EffectiveStaffAccess
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val db = FirebaseFirestore.getInstance(app.getString(R.string.firestore_database_id))
                AdminViewModel(
                    adminRepository = AdminControlRepository(db),
                    aiRepository = AiStudyRepository(),
                    staffUid = staffUid,
                    staffAccess = staffAccess
                )
            }
        }
    }
}
