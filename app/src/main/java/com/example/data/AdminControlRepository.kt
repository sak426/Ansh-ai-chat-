package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * Dedicated repository for Owner & delegated Staff Admin controls:
 * - Global AppConfig (Maintenance Mode, Feature Toggles, Live AI System Prompt)
 * - Private Owner-Only Roles & Custom Ranks (/customRanks, /userRoles)
 * - Complete User Moderation (Ban with Reason, VIP Unlimited, Reset Daily Limits, Chat History Audit)
 * - Live Announcements, Usage Limits, and Branding
 */
class AdminControlRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing admin controls.")

    // --- GLOBAL APP CONFIG ---

    fun observeAppConfig(userId: String): Flow<AppConfig> = flow {
        val path = "appConfig/current"
        emitAll(
            db.collection("appConfig").document("current")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            AppConfig::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: AppConfig()
                    } else {
                        AppConfig()
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, userId)
                    emit(AppConfig())
                }
        )
    }

    suspend fun saveAppConfig(config: AppConfig): Result<Unit> {
        val path = "appConfig/current"
        return try {
            val adminUid = requireUserId()
            val payload = mapOf(
                "maintenanceMode" to config.maintenanceMode,
                "maintenanceMessage" to config.maintenanceMessage.trim().take(500)
                    .ifBlank { "Ansh AI Chat is undergoing scheduled maintenance. Please check back shortly." },
                "imageGenEnabled" to config.imageGenEnabled,
                "photoSolverEnabled" to config.photoSolverEnabled,
                "notesEnabled" to config.notesEnabled,
                "systemPrompt" to config.systemPrompt.trim().take(4000)
                    .ifBlank { DEFAULT_ANSH_SYSTEM_PROMPT },
                "updatedBy" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("appConfig").document("current").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- EFFECTIVE STAFF PERMISSIONS (STRICTLY PRIVATE: NEVER EXPOSES RANK NAME TO REGULAR UI) ---

    fun observeMyStaffAccess(userId: String, isSuperOwner: Boolean): Flow<EffectiveStaffAccess> = flow {
        if (isSuperOwner) {
            emit(
                EffectiveStaffAccess(
                    isSuperOwner = true,
                    permissions = AdminPermission.entries.toSet()
                )
            )
            return@flow
        }

        emitAll(
            db.collection("userRoles").document(userId)
                .snapshots()
                .map { roleSnap ->
                    if (!roleSnap.exists()) {
                        EffectiveStaffAccess(isSuperOwner = false, permissions = emptySet())
                    } else {
                        val rankId = roleSnap.getString("rankId").orEmpty().trim()
                        if (rankId.isBlank() || rankId == "user") {
                            EffectiveStaffAccess(isSuperOwner = false, permissions = emptySet())
                        } else {
                            val rankDoc = runCatching {
                                db.collection("customRanks").document(rankId).get().await()
                            }.getOrNull()
                            val rawPerms = (rankDoc?.get("permissions") as? List<*>)
                                ?.mapNotNull { it as? String }
                                .orEmpty()
                            val perms = rawPerms.mapNotNull { AdminPermission.fromKey(it) }.toSet()
                            EffectiveStaffAccess(isSuperOwner = false, permissions = perms)
                        }
                    }
                }
                .catch { error ->
                    if (error is CancellationException) throw error
                    emit(EffectiveStaffAccess(isSuperOwner = false, permissions = emptySet()))
                }
        )
    }

    // --- USERS, ANALYTICS & MODERATION ---

    fun observeAllUsers(staffUid: String): Flow<List<UserProfile>> = flow {
        val path = "users"
        emitAll(
            db.collection("users")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, staffUid)
                    throw error
                }
        )
    }

    suspend fun banOrUnbanUser(
        targetUserId: String,
        blocked: Boolean,
        banReason: String
    ): Result<Unit> {
        val path = "users/$targetUserId"
        return try {
            val adminUid = requireUserId()
            require(targetUserId.isNotBlank()) { "Target user ID cannot be blank" }
            require(targetUserId != adminUid) { "You cannot ban your own account." }
            val cleanReason = if (blocked) banReason.trim().take(300) else ""
            db.collection("users").document(targetUserId)
                .update(
                    mapOf(
                        "blocked" to blocked,
                        "banReason" to cleanReason,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setUserVipUnlimited(targetUserId: String, vipUnlimited: Boolean): Result<Unit> {
        val path = "users/$targetUserId"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank()) { "Target user ID cannot be blank" }
            db.collection("users").document(targetUserId)
                .update(
                    mapOf(
                        "vipUnlimited" to vipUnlimited,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetUserDailyLimits(targetUserId: String): Result<Unit> {
        val path = "users/$targetUserId"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank()) { "Target user ID cannot be blank" }
            db.collection("users").document(targetUserId)
                .update(
                    mapOf(
                        "dailyChatCount" to 0L,
                        "dailyImageCount" to 0L,
                        "usageDate" to todayUsageDateKey(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun fetchUserChatHistory(targetUserId: String): Result<List<ChatMessage>> {
        val path = "users/$targetUserId/chatMessages"
        return try {
            requireUserId()
            require(targetUserId.isNotBlank()) { "Target user ID cannot be blank" }
            val snapshot = db.collection("users").document(targetUserId)
                .collection("chatMessages")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(60)
                .get().await()
            val messages = snapshot.toObjects(
                ChatMessage::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).reversed()
            Result.success(messages)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    // --- PRIVATE OWNER-ONLY ROLES & CUSTOM RANKS ---

    suspend fun ensureDefaultRanksSeeded(ownerUid: String): Result<Unit> {
        val path = "customRanks"
        return try {
            val existing = db.collection("customRanks").get().await()
            val existingIds = existing.documents.map { it.id }.toSet()
            val missing = DEFAULT_SYSTEM_RANKS.filter { it.resolvedId() !in existingIds }
            if (missing.isNotEmpty()) {
                val batch = db.batch()
                missing.forEach { rank ->
                    val ref = db.collection("customRanks").document(rank.resolvedId())
                    batch.set(
                        ref,
                        mapOf(
                            "name" to rank.name,
                            "badgeColorHex" to rank.badgeColorHex,
                            "permissions" to rank.permissions,
                            "systemDefault" to true,
                            "updatedBy" to ownerUid,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeAllCustomRanks(ownerUid: String): Flow<List<CustomRank>> = flow {
        val path = "customRanks"
        emitAll(
            db.collection("customRanks")
                .snapshots()
                .map { snapshot ->
                    val loaded = snapshot.toObjects(
                        CustomRank::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                    if (loaded.isEmpty()) DEFAULT_SYSTEM_RANKS
                    else loaded.sortedWith(compareByDescending<CustomRank> { it.systemDefault }.thenBy { it.name })
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, ownerUid)
                    throw error
                }
        )
    }

    suspend fun saveCustomRank(
        rankId: String?,
        name: String,
        badgeColorHex: String,
        permissions: List<String>,
        systemDefault: Boolean = false
    ): Result<CustomRank> {
        val cleanName = name.trim().take(40)
        val safeId = (rankId?.trim()?.takeIf { it.isNotBlank() }
            ?: cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(40)
                .ifBlank { "rank_${System.currentTimeMillis()}" })
        val path = "customRanks/$safeId"
        return try {
            val ownerUid = requireUserId()
            require(cleanName.isNotEmpty()) { "Rank name cannot be empty." }
            val normalizedColor = normalizeHexColor(badgeColorHex)
            val validPerms = permissions.filter { AdminPermission.fromKey(it) != null }.distinct()
            val docRef = db.collection("customRanks").document(safeId)
            val existing = docRef.get().await()
            val resolvedSystemDefault = existing.getBoolean("systemDefault") ?: systemDefault

            val payload = mapOf<String, Any>(
                "name" to cleanName,
                "badgeColorHex" to normalizedColor,
                "permissions" to validPerms,
                "systemDefault" to resolvedSystemDefault,
                "updatedBy" to ownerUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(
                CustomRank(
                    id = safeId,
                    name = cleanName,
                    badgeColorHex = normalizedColor,
                    permissions = validPerms,
                    systemDefault = resolvedSystemDefault,
                    updatedBy = ownerUid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCustomRank(rankId: String): Result<Unit> {
        val path = "customRanks/$rankId"
        return try {
            requireUserId()
            require(rankId !in setOf("owner", "admin", "developer", "manager", "user")) {
                "Default system ranks cannot be deleted."
            }
            db.collection("customRanks").document(rankId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeAllUserRoles(ownerUid: String): Flow<List<UserRoleAssignment>> = flow {
        val path = "userRoles"
        emitAll(
            db.collection("userRoles")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserRoleAssignment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, ownerUid)
                    throw error
                }
        )
    }

    suspend fun assignUserRole(
        targetUserId: String,
        targetEmail: String,
        rank: CustomRank
    ): Result<Unit> {
        val path = "userRoles/$targetUserId"
        return try {
            val ownerUid = requireUserId()
            require(targetUserId.isNotBlank()) { "Target user ID cannot be blank." }
            val safeEmail = targetEmail.trim().take(200).ifBlank { "user@anshaichat.app" }
            val payload = mapOf(
                "userId" to targetUserId,
                "email" to safeEmail,
                "rankId" to rank.resolvedId(),
                "rankName" to rank.name.trim().take(40),
                "badgeColorHex" to normalizeHexColor(rank.badgeColorHex),
                "updatedBy" to ownerUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("userRoles").document(targetUserId).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // --- BRANDING, ANNOUNCEMENTS & LIMITS ---

    suspend fun saveBranding(
        appName: String,
        logoBase64: String,
        bannerBase64: String,
        bannerTitle: String,
        bannerSubtitle: String
    ): Result<Unit> {
        val path = "appBranding/current"
        return try {
            val adminUid = requireUserId()
            val cleanAppName = appName.trim().ifBlank { DEFAULT_APP_NAME }.take(60)
            require(logoBase64.length <= 250000) { "Logo image is too large. Choose a smaller image." }
            require(bannerBase64.length <= 450000) { "Banner image is too large. Choose a smaller image." }

            val payload = mapOf(
                "appName" to cleanAppName,
                "logoBase64" to logoBase64,
                "bannerBase64" to bannerBase64,
                "bannerTitle" to bannerTitle.trim().take(100),
                "bannerSubtitle" to bannerSubtitle.trim().take(200),
                "updatedBy" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("appBranding").document("current").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveUsageLimits(
        dailyChatLimit: Int,
        dailyImageLimit: Int
    ): Result<Unit> {
        val path = "usageLimits/current"
        return try {
            val adminUid = requireUserId()
            require(dailyChatLimit in 1..500) { "Daily question limit must be between 1 and 500." }
            require(dailyImageLimit in 1..100) { "Daily image limit must be between 1 and 100." }

            val payload = mapOf(
                "dailyChatLimit" to dailyChatLimit.toLong(),
                "dailyImageLimit" to dailyImageLimit.toLong(),
                "updatedBy" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("usageLimits").document("current").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAnnouncement(
        title: String,
        message: String,
        active: Boolean
    ): Result<Unit> {
        val path = "announcements/current"
        return try {
            val adminUid = requireUserId()
            val cleanTitle = title.trim().ifBlank { "Announcement" }.take(100)
            val cleanMessage = message.trim().take(600)
            require(cleanMessage.isNotEmpty() || !active) { "Announcement message cannot be empty." }

            val payload = mapOf(
                "title" to cleanTitle,
                "message" to cleanMessage.ifBlank { "Announcement removed." },
                "active" to active,
                "updatedBy" to adminUid,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("announcements").document("current").set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun removeAnnouncement(): Result<Unit> =
        saveAnnouncement(title = "Announcement", message = "No active announcement", active = false)

    private fun normalizeHexColor(raw: String): String {
        val cleaned = raw.trim().uppercase()
        return if (Regex("^#[0-9A-F]{6}$").matches(cleaned)) cleaned else "#10A37F"
    }

    private fun logStreamErrorIfActive(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }
}
