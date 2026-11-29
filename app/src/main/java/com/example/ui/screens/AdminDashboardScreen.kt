package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AdminPermission
import com.example.data.Announcement
import com.example.data.AppBranding
import com.example.data.AppConfig
import com.example.data.EffectiveStaffAccess
import com.example.data.UiState
import com.example.data.UsageLimits
import com.example.viewmodel.AdminViewModel

private enum class AdminSection(
    val label: String,
    val icon: ImageVector,
    val tag: String
) {
    ANALYTICS("Analytics", Icons.Rounded.BarChart, "admin_tab_analytics"),
    USERS("Users", Icons.Rounded.Group, "admin_tab_users"),
    ROLES("Roles & Ranks", Icons.Rounded.Shield, "admin_tab_roles"),
    CONTROLS("Controls", Icons.Rounded.Tune, "admin_tab_controls"),
    ASSISTANT("Admin AI", Icons.Rounded.AutoAwesome, "admin_tab_assistant")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(
    viewModel: AdminViewModel,
    staffUid: String,
    staffAccess: EffectiveStaffAccess,
    currentBranding: AppBranding,
    currentAnnouncement: Announcement?,
    currentUsageLimits: UsageLimits,
    currentAppConfig: AppConfig,
    todayKey: String,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val usersState by viewModel.usersState.collectAsStateWithLifecycle()
    val customRanks by viewModel.customRanks.collectAsStateWithLifecycle()
    val userRoles by viewModel.userRoles.collectAsStateWithLifecycle()
    val feedbackState by viewModel.feedbackState.collectAsStateWithLifecycle()
    val inspectedUser by viewModel.inspectedUser.collectAsStateWithLifecycle()
    val inspectedHistoryState by viewModel.inspectedHistoryState.collectAsStateWithLifecycle()
    val assistantMessages by viewModel.assistantMessages.collectAsStateWithLifecycle()
    val isAssistantWorking by viewModel.isAssistantWorking.collectAsStateWithLifecycle()

    val availableSections = remember(staffAccess) {
        buildList {
            if (staffAccess.can(AdminPermission.VIEW_ANALYTICS)) add(AdminSection.ANALYTICS)
            if (staffAccess.can(AdminPermission.MANAGE_USERS)) add(AdminSection.USERS)
            if (staffAccess.isSuperOwner) add(AdminSection.ROLES)
            if (staffAccess.can(AdminPermission.MANAGE_APP_CONFIG) || staffAccess.can(AdminPermission.MANAGE_BANNERS)) {
                add(AdminSection.CONTROLS)
            }
            if (staffAccess.isSuperOwner) add(AdminSection.ASSISTANT)
        }
    }

    var selectedSection by remember(availableSections) {
        mutableStateOf(availableSections.firstOrNull() ?: AdminSection.ANALYTICS)
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(feedbackState.message, feedbackState.error) {
        val msg = feedbackState.error ?: feedbackState.message
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (staffAccess.isSuperOwner) "Owner Admin Panel" else "Admin Controls",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (staffAccess.isSuperOwner) {
                                "Supreme Authority • Live Firestore Control"
                            } else {
                                "Delegated Management Access"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("admin_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Minimal ChatGPT-style horizontal tab pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableSections.forEach { section ->
                    FilterChip(
                        selected = selectedSection == section,
                        onClick = { selectedSection = section },
                        leadingIcon = {
                            Icon(
                                imageVector = section.icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(section.label) },
                        modifier = Modifier.testTag(section.tag)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                when (selectedSection) {
                    AdminSection.ANALYTICS -> AdminAnalyticsTab(
                        usersState = usersState,
                        currentAppConfig = currentAppConfig,
                        currentUsageLimits = currentUsageLimits,
                        todayKey = todayKey
                    )

                    AdminSection.USERS -> AdminUsersTab(
                        usersState = usersState,
                        staffUid = staffUid,
                        isSuperOwner = staffAccess.isSuperOwner,
                        userRoles = userRoles,
                        currentUsageLimits = currentUsageLimits,
                        todayKey = todayKey,
                        onBanOrUnban = { user, blocked, reason ->
                            viewModel.banOrUnbanUser(user, blocked, reason)
                        },
                        onToggleVip = { viewModel.toggleUserVip(it) },
                        onResetDaily = { viewModel.resetUserDailyLimits(it) },
                        onInspectHistory = { viewModel.inspectUserChatHistory(it) }
                    )

                    AdminSection.ROLES -> if (staffAccess.isSuperOwner) {
                        AdminRolesTab(
                            users = (usersState as? UiState.Success)?.data.orEmpty(),
                            customRanks = customRanks,
                            userRoles = userRoles,
                            isSaving = feedbackState.isSaving,
                            onAssignRole = { user, rank -> viewModel.assignUserRole(user, rank) },
                            onSaveRank = { id, name, colorHex, perms, isSys ->
                                viewModel.saveCustomRank(id, name, colorHex, perms, isSys)
                            },
                            onDeleteRank = { viewModel.deleteCustomRank(it) }
                        )
                    }

                    AdminSection.CONTROLS -> AdminControlsTab(
                        canManageAppConfig = staffAccess.can(AdminPermission.MANAGE_APP_CONFIG),
                        canManageBanners = staffAccess.can(AdminPermission.MANAGE_BANNERS),
                        currentAppConfig = currentAppConfig,
                        currentUsageLimits = currentUsageLimits,
                        currentAnnouncement = currentAnnouncement,
                        currentBranding = currentBranding,
                        isSaving = feedbackState.isSaving,
                        onSaveAppConfig = { viewModel.saveAppConfig(it) },
                        onSaveUsageLimits = { q, img -> viewModel.saveUsageLimits(q, img) },
                        onSaveAnnouncement = { t, m, a -> viewModel.saveAnnouncement(t, m, a) },
                        onRemoveAnnouncement = { viewModel.removeAnnouncement() },
                        onSaveBranding = { n, l, b, bt, bs -> viewModel.saveBranding(n, l, b, bt, bs) }
                    )

                    AdminSection.ASSISTANT -> if (staffAccess.isSuperOwner) {
                        AdminAssistantTab(
                            messages = assistantMessages,
                            isWorking = isAssistantWorking,
                            onSendCommand = { cmd ->
                                viewModel.sendAdminAssistantCommand(
                                    rawInstruction = cmd,
                                    currentConfig = currentAppConfig,
                                    currentLimits = currentUsageLimits,
                                    currentAnnouncement = currentAnnouncement,
                                    todayKey = todayKey
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    // Chat History Audit Modal
    val targetUser = inspectedUser
    if (targetUser != null) {
        AlertDialog(
            onDismissRequest = { viewModel.closeUserChatHistory() },
            title = {
                Column {
                    Text(
                        text = "${targetUser.displayName.ifBlank { "User" }}'s Chat History",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = targetUser.email,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 380.dp)
                ) {
                    when (val state = inspectedHistoryState) {
                        is UiState.Loading -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        is UiState.Error -> {
                            Text(
                                text = state.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        is UiState.Success -> {
                            if (state.data.isEmpty()) {
                                Text(
                                    text = "No chat messages recorded for this user.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(state.data, key = { it.id }) { msg ->
                                        val isUserMsg = msg.role == "user"
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isUserMsg) {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainer
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .border(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.outlineVariant,
                                                    RoundedCornerShape(12.dp)
                                                )
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp)) {
                                                Text(
                                                    text = if (isUserMsg) "User" else "Ansh AI",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isUserMsg) {
                                                        MaterialTheme.colorScheme.secondary
                                                    } else {
                                                        MaterialTheme.colorScheme.primary
                                                    }
                                                )
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = msg.text.take(600),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.closeUserChatHistory() }) {
                    Text("Close")
                }
            }
        )
    }
}

internal fun parseBadgeColorSafely(hex: String, fallback: Color): Color {
    return try {
        val cleaned = hex.trim().removePrefix("#")
        if (cleaned.length == 6) {
            Color(android.graphics.Color.parseColor("#$cleaned"))
        } else {
            fallback
        }
    } catch (_: Exception) {
        fallback
    }
}
