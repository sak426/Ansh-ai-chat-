package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.data.AppConfig
import com.example.data.ChatThread
import com.example.data.EffectiveStaffAccess
import com.example.data.PreferencesRepository
import com.example.data.ThemeMode
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.firebase.isOwnerAdmin
import com.example.firebase.signOutGoogle
import com.example.viewmodel.AdminViewModel
import com.example.viewmodel.ChatViewModel
import com.example.viewmodel.ImageGenViewModel
import com.example.viewmodel.LEGACY_THREAD_ID
import com.example.viewmodel.MainViewModel
import com.example.viewmodel.WorkspaceViewModel
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch

private enum class AppDestination {
    CHAT,
    IMAGE_GEN,
    WORKSPACE,
    PROFILE
}

@Composable
fun StudySparkApp(
    firebaseUser: FirebaseUser,
    preferencesRepository: PreferencesRepository,
    themeMode: ThemeMode
) {
    val uid = firebaseUser.uid
    val isSuperOwner = firebaseUser.isOwnerAdmin()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }

    val mainViewModel: MainViewModel = viewModel(
        key = "main_$uid",
        factory = MainViewModel.provideFactory(uid, isSuperOwner, preferencesRepository)
    )
    val chatViewModel: ChatViewModel = viewModel(
        key = "chat_$uid",
        factory = ChatViewModel.provideFactory(uid)
    )
    val imageGenViewModel: ImageGenViewModel = viewModel(
        key = "img_$uid",
        factory = ImageGenViewModel.provideFactory(uid)
    )
    val workspaceViewModel: WorkspaceViewModel = viewModel(
        key = "ws_$uid",
        factory = WorkspaceViewModel.provideFactory(uid)
    )

    val userProfileState by mainViewModel.userProfileState.collectAsStateWithLifecycle()
    val branding by mainViewModel.branding.collectAsStateWithLifecycle()
    val announcement by mainViewModel.announcement.collectAsStateWithLifecycle()
    val usageLimits by mainViewModel.usageLimits.collectAsStateWithLifecycle()
    val appConfig by mainViewModel.appConfig.collectAsStateWithLifecycle()
    val staffAccess by mainViewModel.staffAccess.collectAsStateWithLifecycle()
    val todayKey by mainViewModel.todayKey.collectAsStateWithLifecycle()

    val chatThreads by chatViewModel.chatThreads.collectAsStateWithLifecycle()
    val activeThreadId by chatViewModel.activeThreadId.collectAsStateWithLifecycle()
    val hasLegacyMessages by chatViewModel.hasLegacyMessages.collectAsStateWithLifecycle()

    val userProfile = (userProfileState as? UiState.Success)?.data
    val isBlocked = userProfile?.blocked == true && !isSuperOwner
    val isVipUnlimited = userProfile?.vipUnlimited == true || isSuperOwner

    val dailyChatLimit = usageLimits.chatLimitInt()
    val dailyImageLimit = usageLimits.imageLimitInt()
    val remainingQuestions = (dailyChatLimit - (userProfile?.usedChatsToday(todayKey) ?: 0)).coerceAtLeast(0)
    val remainingImages = (dailyImageLimit - (userProfile?.usedImagesToday(todayKey) ?: 0)).coerceAtLeast(0)

    val onSignOut: () -> Unit = {
        signOutGoogle(credentialManager = credentialManager, scope = scope)
    }

    // Ban gate (shows custom ban reason)
    if (isBlocked) {
        BlockedAccountScreen(
            userEmail = firebaseUser.email.orEmpty(),
            banReason = userProfile?.banReason.orEmpty(),
            onSignOut = onSignOut
        )
        return
    }

    // Maintenance Mode gate (Owner bypasses so they can disable it anytime)
    if (appConfig.maintenanceMode && !isSuperOwner) {
        MaintenanceScreen(
            branding = branding,
            maintenanceMessage = appConfig.maintenanceMessage,
            onSignOut = onSignOut
        )
        return
    }

    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.CHAT) }
    var showAdminDashboard by rememberSaveable { mutableStateOf(false) }
    var dismissedAnnouncementId by rememberSaveable { mutableStateOf<String?>(null) }

    // Respect live feature toggles automatically
    LaunchedEffect(appConfig.imageGenEnabled, appConfig.notesEnabled, isSuperOwner) {
        if (!isSuperOwner) {
            if (currentDestination == AppDestination.IMAGE_GEN && !appConfig.imageGenEnabled) {
                currentDestination = AppDestination.CHAT
            }
            if (currentDestination == AppDestination.WORKSPACE && !appConfig.notesEnabled) {
                currentDestination = AppDestination.CHAT
            }
        }
    }

    val currentAnnouncementKey = announcement?.let { "${it.title}|${it.message}|${it.updatedAt?.seconds}" }
    val announcementDismissed = currentAnnouncementKey != null && dismissedAnnouncementId == currentAnnouncementKey

    if (showAdminDashboard && staffAccess.hasAnyAdminAccess) {
        val adminViewModel: AdminViewModel = viewModel(
            key = "admin_${uid}_${staffAccess.isSuperOwner}_${staffAccess.permissions.hashCode()}",
            factory = AdminViewModel.provideFactory(uid, staffAccess)
        )
        AdminDashboardScreen(
            viewModel = adminViewModel,
            staffUid = uid,
            staffAccess = staffAccess,
            currentBranding = branding,
            currentAnnouncement = announcement,
            currentUsageLimits = usageLimits,
            currentAppConfig = appConfig,
            todayKey = todayKey,
            onBack = { showAdminDashboard = false }
        )
        return
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp

        val drawerContent: @Composable () -> Unit = {
            ChatGptSidebarContent(
                firebaseUser = firebaseUser,
                userProfile = userProfile,
                appConfig = appConfig,
                staffAccess = staffAccess,
                currentDestination = currentDestination,
                chatThreads = chatThreads,
                activeThreadId = activeThreadId,
                hasLegacyMessages = hasLegacyMessages,
                onNewChat = {
                    chatViewModel.startNewChat()
                    currentDestination = AppDestination.CHAT
                    if (!isExpanded) scope.launch { drawerState.close() }
                },
                onSelectThread = { threadId ->
                    chatViewModel.selectThread(threadId)
                    currentDestination = AppDestination.CHAT
                    if (!isExpanded) scope.launch { drawerState.close() }
                },
                onDeleteThread = { threadId ->
                    chatViewModel.deleteThread(threadId)
                },
                onSelectDestination = { dest ->
                    currentDestination = dest
                    if (!isExpanded) scope.launch { drawerState.close() }
                },
                onOpenAdmin = {
                    showAdminDashboard = true
                    if (!isExpanded) scope.launch { drawerState.close() }
                }
            )
        }

        val mainContent: @Composable (onOpenDrawer: (() -> Unit)?) -> Unit = { openDrawer ->
            when (currentDestination) {
                AppDestination.CHAT -> ChatScreen(
                    viewModel = chatViewModel,
                    branding = branding,
                    appConfig = appConfig,
                    announcement = announcement,
                    announcementDismissed = announcementDismissed,
                    onDismissAnnouncement = { dismissedAnnouncementId = currentAnnouncementKey },
                    remainingQuestions = remainingQuestions,
                    dailyChatLimit = dailyChatLimit,
                    isVipUnlimited = isVipUnlimited,
                    onOpenDrawer = openDrawer
                )

                AppDestination.IMAGE_GEN -> ImageGenScreen(
                    viewModel = imageGenViewModel,
                    remainingImages = remainingImages,
                    dailyImageLimit = dailyImageLimit,
                    isVipUnlimited = isVipUnlimited,
                    onOpenDrawer = openDrawer
                )

                AppDestination.WORKSPACE -> WorkspaceScreen(
                    viewModel = workspaceViewModel,
                    onOpenDrawer = openDrawer
                )

                AppDestination.PROFILE -> ProfileScreen(
                    firebaseUser = firebaseUser,
                    userProfile = userProfile,
                    staffAccess = staffAccess,
                    themeMode = themeMode,
                    onThemeModeChange = { mainViewModel.setThemeMode(it) },
                    onOpenAdminDashboard = { showAdminDashboard = true },
                    onSignOut = onSignOut,
                    onOpenDrawer = openDrawer
                )
            }
        }

        if (isExpanded) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.width(284.dp)
                    ) {
                        drawerContent()
                    }
                }
            ) {
                mainContent(null)
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.width(292.dp)
                    ) {
                        drawerContent()
                    }
                }
            ) {
                mainContent {
                    scope.launch { drawerState.open() }
                }
            }
        }
    }
}

@Composable
private fun ChatGptSidebarContent(
    firebaseUser: FirebaseUser,
    userProfile: UserProfile?,
    appConfig: AppConfig,
    staffAccess: EffectiveStaffAccess,
    currentDestination: AppDestination,
    chatThreads: List<ChatThread>,
    activeThreadId: String?,
    hasLegacyMessages: Boolean,
    onNewChat: () -> Unit,
    onSelectThread: (String?) -> Unit,
    onDeleteThread: (String) -> Unit,
    onSelectDestination: (AppDestination) -> Unit,
    onOpenAdmin: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filteredThreads = remember(chatThreads, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) chatThreads
        else chatThreads.filter {
            it.title.lowercase().contains(q) || it.lastMessagePreview.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        // New Chat primary button (ChatGPT style)
        Surface(
            onClick = onNewChat,
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .testTag("drawer_new_chat_button")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "New chat",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "New chat",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Search chats bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = {
                Text(
                    text = "Search chats",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedBorderColor = MaterialTheme.colorScheme.outline,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            ),
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("drawer_search_input")
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Feature-gated tools section
        SidebarNavRow(
            icon = Icons.Rounded.AutoAwesome,
            label = "Ansh AI Chat",
            selected = currentDestination == AppDestination.CHAT && activeThreadId == null,
            onClick = onNewChat,
            tag = "nav_chat"
        )
        if (appConfig.imageGenEnabled || staffAccess.isSuperOwner) {
            SidebarNavRow(
                icon = Icons.Rounded.Palette,
                label = "Image Studio",
                selected = currentDestination == AppDestination.IMAGE_GEN,
                onClick = { onSelectDestination(AppDestination.IMAGE_GEN) },
                tag = "nav_image_gen"
            )
        }
        if (appConfig.notesEnabled || staffAccess.isSuperOwner) {
            SidebarNavRow(
                icon = Icons.Rounded.Dashboard,
                label = "Notes & Planner",
                selected = currentDestination == AppDestination.WORKSPACE,
                onClick = { onSelectDestination(AppDestination.WORKSPACE) },
                tag = "nav_workspace"
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Chat History",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )

        // Scrollable chat history list
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (filteredThreads.isEmpty() && !hasLegacyMessages) {
                item(key = "empty_history") {
                    Text(
                        text = if (searchQuery.isBlank()) "Your recent chats will appear here." else "No matching chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp)
                    )
                }
            } else {
                items(filteredThreads, key = { it.id }) { thread ->
                    val selected = currentDestination == AppDestination.CHAT && activeThreadId == thread.id
                    SidebarThreadRow(
                        title = thread.title.ifBlank { "Untitled Chat" },
                        selected = selected,
                        onSelect = { onSelectThread(thread.id) },
                        onDelete = { onDeleteThread(thread.id) }
                    )
                }
                if (hasLegacyMessages && searchQuery.isBlank()) {
                    item(key = "legacy_thread") {
                        SidebarThreadRow(
                            title = "Previous Chats",
                            selected = currentDestination == AppDestination.CHAT && activeThreadId == LEGACY_THREAD_ID,
                            onSelect = { onSelectThread(LEGACY_THREAD_ID) },
                            onDelete = { onDeleteThread(LEGACY_THREAD_ID) }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(8.dp))

        // Bottom user profile row (strictly NO rank/role badge displayed)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (currentDestination == AppDestination.PROFILE) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    }
                )
                .clickable { onSelectDestination(AppDestination.PROFILE) }
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .testTag("nav_profile")
        ) {
            val photoUrl = firebaseUser.photoUrl?.toString()
            if (!photoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = photoUrl,
                    contentDescription = "User avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = "User avatar",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = userProfile?.displayName?.ifBlank { null }
                        ?: firebaseUser.displayName?.ifBlank { null }
                        ?: "Student",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = firebaseUser.email.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (staffAccess.hasAnyAdminAccess) {
                IconButton(
                    onClick = onOpenAdmin,
                    modifier = Modifier.testTag("drawer_open_admin_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AdminPanelSettings,
                        contentDescription = "Open Admin Panel",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarNavRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SidebarThreadRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .clickable(onClick = onSelect)
            .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.ChatBubbleOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "Delete chat",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
