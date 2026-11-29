package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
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

class StudySparkRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    // --- USER PROFILE & USAGE STATS ---

    suspend fun syncUserProfileOnSignIn(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            require(uid.isNotBlank()) { "Authenticated user ID is blank" }
            val docRef = db.collection("users").document(uid)
            val snapshot = docRef.get().await()
            val safeName = (user.displayName?.trim()?.takeIf { it.isNotBlank() } ?: "Student").take(100)
            val safeEmail = (user.email?.trim()?.takeIf { it.length >= 3 } ?: "student@anshaichat.app").take(200)
            val safePhoto = user.photoUrl?.toString()?.take(1000)
            val todayKey = todayUsageDateKey()

            if (!snapshot.exists()) {
                val payload = buildMap<String, Any> {
                    put("userId", uid)
                    put("displayName", safeName)
                    put("email", safeEmail)
                    if (!safePhoto.isNullOrBlank()) {
                        put("photoUrl", safePhoto)
                    }
                    put("blocked", false)
                    put("banReason", "")
                    put("vipUnlimited", false)
                    put("chatCount", 0L)
                    put("imageGenCount", 0L)
                    put("noteCount", 0L)
                    put("dailyChatCount", 0L)
                    put("dailyImageCount", 0L)
                    put("usageDate", todayKey)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                    put("lastActiveAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            } else {
                val isBlocked = snapshot.getBoolean("blocked") == true
                if (!isBlocked) {
                    val storedDate = snapshot.getString("usageDate")
                    val updates = buildMap<String, Any> {
                        put("displayName", safeName)
                        put("email", safeEmail)
                        if (!safePhoto.isNullOrBlank()) {
                            put("photoUrl", safePhoto)
                        }
                        if (storedDate != todayKey) {
                            put("dailyChatCount", 0L)
                            put("dailyImageCount", 0L)
                            put("usageDate", todayKey)
                        }
                        put("updatedAt", FieldValue.serverTimestamp())
                        put("lastActiveAt", FieldValue.serverTimestamp())
                    }
                    docRef.update(updates).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    suspend fun incrementUsageCounter(userId: String, counterField: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user usage update." }
            require(counterField in setOf("chatCount", "imageGenCount", "noteCount")) {
                "Unsupported usage field: $counterField"
            }
            db.collection("users").document(userId).update(
                mapOf(
                    counterField to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastActiveAt" to FieldValue.serverTimestamp()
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

    /**
     * Atomically verifies and consumes 1 daily AI credit in Firestore.
     * Skips daily limit rejection for VIP Unlimited users while still recording usage analytics.
     */
    suspend fun consumeDailyUsageCredit(
        userId: String,
        isChat: Boolean,
        dailyLimit: Int
    ): Result<Int> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user quota write." }
            val todayKey = todayUsageDateKey()
            val userRef = db.collection("users").document(userId)

            val newUsedCount = db.runTransaction { transaction ->
                val snapshot = transaction.get(userRef)
                if (!snapshot.exists()) {
                    throw IllegalStateException("Profile is still syncing. Please try again in a moment.")
                }
                val isVip = snapshot.getBoolean("vipUnlimited") == true
                val storedDate = snapshot.getString("usageDate").orEmpty()
                val isNewDay = storedDate != todayKey
                val currentDailyChat = if (isNewDay) 0L else (snapshot.getLong("dailyChatCount") ?: 0L)
                val currentDailyImage = if (isNewDay) 0L else (snapshot.getLong("dailyImageCount") ?: 0L)
                val currentTotalChat = snapshot.getLong("chatCount") ?: 0L
                val currentTotalImage = snapshot.getLong("imageGenCount") ?: 0L

                val currentUsed = if (isChat) currentDailyChat.toInt() else currentDailyImage.toInt()
                if (!isVip && currentUsed >= dailyLimit) {
                    val itemLabel = if (isChat) "study questions" else "AI images"
                    throw DailyLimitReachedException(
                        "You've reached today's limit of $dailyLimit $itemLabel. Please come back tomorrow after midnight!"
                    )
                }

                val nextDailyChat = if (isChat) currentDailyChat + 1L else currentDailyChat
                val nextDailyImage = if (isChat) currentDailyImage else currentDailyImage + 1L
                val updates = mutableMapOf<String, Any>(
                    "dailyChatCount" to nextDailyChat,
                    "dailyImageCount" to nextDailyImage,
                    "usageDate" to todayKey,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastActiveAt" to FieldValue.serverTimestamp()
                )
                if (isChat) {
                    updates["chatCount"] = currentTotalChat + 1L
                } else {
                    updates["imageGenCount"] = currentTotalImage + 1L
                }
                transaction.update(userRef, updates)
                if (isChat) nextDailyChat.toInt() else nextDailyImage.toInt()
            }.await()

            Result.success(newUsedCount)
        } catch (e: DailyLimitReachedException) {
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetDailyUsageIfNewDay(userId: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user daily reset." }
            val todayKey = todayUsageDateKey()
            val userRef = db.collection("users").document(userId)
            val snapshot = userRef.get().await()
            if (snapshot.exists() && snapshot.getBoolean("blocked") != true && snapshot.getString("usageDate") != todayKey) {
                userRef.update(
                    mapOf(
                        "dailyChatCount" to 0L,
                        "dailyImageCount" to 0L,
                        "usageDate" to todayKey,
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "lastActiveAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- CHAT THREADS & MESSAGES ---

    fun observeChatThreads(userId: String): Flow<List<ChatThread>> = flow {
        val path = "users/$userId/chatThreads"
        emitAll(
            db.collection("users").document(userId).collection("chatThreads")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatThread::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun createChatThread(userId: String, title: String): Result<String> {
        var path = "users/$userId/chatThreads"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user thread write." }
            val cleanTitle = title.trim().replace("\n", " ").take(80).ifBlank { "New Chat" }
            val docRef = db.collection("users").document(userId)
                .collection("chatThreads").document()
            path = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "lastMessagePreview" to "",
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateChatThreadActivity(
        userId: String,
        threadId: String,
        preview: String,
        incrementBy: Long = 1L
    ): Result<Unit> {
        val path = "users/$userId/chatThreads/$threadId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user thread update." }
            require(threadId.isNotBlank()) { "Thread ID cannot be blank" }
            val cleanPreview = preview.trim().replace("\n", " ").take(180)
            db.collection("users").document(userId)
                .collection("chatThreads").document(threadId)
                .update(
                    mapOf(
                        "lastMessagePreview" to cleanPreview,
                        "messageCount" to FieldValue.increment(incrementBy),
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

    suspend fun deleteChatThread(userId: String, threadId: String): Result<Unit> {
        val path = "users/$userId/chatThreads/$threadId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user thread delete." }
            val msgDocs = db.collection("users").document(userId)
                .collection("chatMessages")
                .whereEqualTo("threadId", threadId)
                .get().await().documents

            msgDocs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            if (threadId.isNotBlank()) {
                db.collection("users").document(userId)
                    .collection("chatThreads").document(threadId)
                    .delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeChatMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val path = "users/$userId/chatMessages"
        emitAll(
            db.collection("users").document(userId).collection("chatMessages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun addChatMessage(
        userId: String,
        role: String,
        text: String,
        threadId: String = "",
        hasImage: Boolean = false,
        imagePreviewBase64: String? = null,
        sources: List<SearchSource> = emptyList()
    ): Result<String> {
        var path = "users/$userId/chatMessages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user chat write." }
            require(role == "user" || role == "model") { "Invalid chat role" }
            val trimmedText = text.trim().take(20000)
            require(trimmedText.isNotEmpty()) { "Message cannot be empty" }

            val docRef = db.collection("users").document(userId)
                .collection("chatMessages").document()
            path = docRef.path

            val encodedSources = sources.take(8).map { it.encode() }
            val payload = buildMap<String, Any> {
                put("userId", uid)
                put("threadId", threadId.take(128))
                put("role", role)
                put("text", trimmedText)
                put("hasImage", hasImage)
                put("feedback", "")
                if (encodedSources.isNotEmpty()) {
                    put("sources", encodedSources)
                }
                val safePreview = imagePreviewBase64?.takeIf { it.isNotBlank() && it.length <= 120000 }
                if (safePreview != null) {
                    put("imagePreviewBase64", safePreview)
                }
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateChatMessageFeedback(
        userId: String,
        messageId: String,
        feedback: String
    ): Result<Unit> {
        val path = "users/$userId/chatMessages/$messageId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user feedback update." }
            require(messageId.isNotBlank()) { "Message ID cannot be blank" }
            require(feedback in setOf("", "like", "dislike")) { "Invalid feedback value" }
            db.collection("users").document(userId)
                .collection("chatMessages").document(messageId)
                .update(
                    mapOf(
                        "feedback" to feedback,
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

    suspend fun clearChatHistory(userId: String): Result<Unit> {
        val path = "users/$userId/chatMessages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user chat clear." }
            val docs = db.collection("users").document(userId)
                .collection("chatMessages").get().await().documents
            docs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            val threadDocs = db.collection("users").document(userId)
                .collection("chatThreads").get().await().documents
            threadDocs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- STUDY NOTES ---

    fun observeNotes(userId: String): Flow<List<StudyNote>> = flow {
        val path = "users/$userId/studyNotes"
        emitAll(
            db.collection("users").document(userId).collection("studyNotes")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StudyNote::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun addNote(
        userId: String,
        title: String,
        subject: String,
        content: String,
        summary: String = ""
    ): Result<String> {
        var path = "users/$userId/studyNotes"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user note write." }
            val cleanTitle = title.trim().take(150)
            val cleanContent = content.trim().take(25000)
            require(cleanTitle.isNotEmpty()) { "Note title cannot be empty" }
            require(cleanContent.isNotEmpty()) { "Note content cannot be empty" }

            val docRef = db.collection("users").document(userId)
                .collection("studyNotes").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "subject" to subject.trim().take(60),
                "content" to cleanContent,
                "summary" to summary.trim().take(8000),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            incrementUsageCounter(uid, "noteCount")
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateNote(
        userId: String,
        noteId: String,
        title: String,
        subject: String,
        content: String,
        summary: String
    ): Result<Unit> {
        val path = "users/$userId/studyNotes/$noteId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user note update." }
            require(noteId.isNotBlank()) { "Note ID must not be blank" }
            val cleanTitle = title.trim().take(150)
            val cleanContent = content.trim().take(25000)
            require(cleanTitle.isNotEmpty()) { "Note title cannot be empty" }
            require(cleanContent.isNotEmpty()) { "Note content cannot be empty" }

            db.collection("users").document(userId)
                .collection("studyNotes").document(noteId)
                .update(
                    mapOf(
                        "title" to cleanTitle,
                        "subject" to subject.trim().take(60),
                        "content" to cleanContent,
                        "summary" to summary.trim().take(8000),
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

    suspend fun updateNoteSummary(userId: String, noteId: String, summary: String): Result<Unit> {
        val path = "users/$userId/studyNotes/$noteId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user summary update." }
            require(noteId.isNotBlank()) { "Note ID must not be blank" }
            db.collection("users").document(userId)
                .collection("studyNotes").document(noteId)
                .update(
                    mapOf(
                        "summary" to summary.trim().take(8000),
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

    suspend fun deleteNote(userId: String, noteId: String): Result<Unit> {
        val path = "users/$userId/studyNotes/$noteId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user note delete." }
            require(noteId.isNotBlank()) { "Note ID must not be blank" }
            db.collection("users").document(userId)
                .collection("studyNotes").document(noteId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- STUDY PLANNER TASKS ---

    fun observeTasks(userId: String): Flow<List<StudyTask>> = flow {
        val path = "users/$userId/studyTasks"
        emitAll(
            db.collection("users").document(userId).collection("studyTasks")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StudyTask::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun addTask(
        userId: String,
        title: String,
        category: TaskCategory,
        dueDateLabel: String,
        priority: TaskPriority
    ): Result<String> {
        var path = "users/$userId/studyTasks"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user task write." }
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty" }

            val docRef = db.collection("users").document(userId)
                .collection("studyTasks").document()
            path = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "category" to category.name,
                "dueDateLabel" to dueDateLabel.trim().take(40),
                "priority" to priority.name,
                "completed" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleTaskCompleted(userId: String, taskId: String, completed: Boolean): Result<Unit> {
        val path = "users/$userId/studyTasks/$taskId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user task update." }
            require(taskId.isNotBlank()) { "Task ID must not be blank" }
            db.collection("users").document(userId)
                .collection("studyTasks").document(taskId)
                .update(
                    mapOf(
                        "completed" to completed,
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

    suspend fun deleteTask(userId: String, taskId: String): Result<Unit> {
        val path = "users/$userId/studyTasks/$taskId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Refusing cross-user task delete." }
            require(taskId.isNotBlank()) { "Task ID must not be blank" }
            db.collection("users").document(userId)
                .collection("studyTasks").document(taskId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- GLOBAL SINGLETON OBSERVERS ---

    fun observeBranding(userId: String): Flow<AppBranding> = flow {
        val path = "appBranding/current"
        emitAll(
            db.collection("appBranding").document("current")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            AppBranding::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: AppBranding()
                    } else {
                        AppBranding()
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    fun observeAnnouncement(userId: String): Flow<Announcement?> = flow {
        val path = "announcements/current"
        emitAll(
            db.collection("announcements").document("current")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            Announcement::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

    fun observeUsageLimits(userId: String): Flow<UsageLimits> = flow {
        val path = "usageLimits/current"
        emitAll(
            db.collection("usageLimits").document("current")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UsageLimits::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ) ?: UsageLimits()
                    } else {
                        UsageLimits()
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(error, OperationType.GET, path, userId)
                    throw error
                }
        )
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
