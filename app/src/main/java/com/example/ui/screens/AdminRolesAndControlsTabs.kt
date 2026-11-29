package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.Announcement
import com.example.data.AppBranding
import com.example.data.AppConfig
import com.example.data.CustomRank
import com.example.data.DEFAULT_ANSH_SYSTEM_PROMPT
import com.example.data.DEFAULT_DAILY_CHAT_LIMIT
import com.example.data.DEFAULT_DAILY_IMAGE_LIMIT
import com.example.data.UsageLimits
import com.example.data.UserProfile
import com.example.data.UserRoleAssignment
import com.example.ui.components.BrandLogoImage
import com.example.ui.components.PromotionalBannerCard
import com.example.util.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RANK_COLOR_SWATCHES = listOf(
    "#10A37F",
    "#F59E0B",
    "#3B82F6",
    "#A855F7",
    "#EC4899",
    "#EF4444",
    "#14B8A6",
    "#6B7280"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminRolesTab(
    users: List<UserProfile>,
    customRanks: List<CustomRank>,
    userRoles: List<UserRoleAssignment>,
    isSaving: Boolean,
    onAssignRole: (UserProfile, CustomRank) -> Unit,
    onSaveRank: (String?, String, String, List<String>, Boolean) -> Unit,
    onDeleteRank: (CustomRank) -> Unit
) {
    var userLookup by remember { mutableStateOf("") }
    var selectedRankId by remember(customRanks) {
        mutableStateOf(customRanks.firstOrNull { it.resolvedId() == "admin" }?.resolvedId() ?: "user")
    }
    var showRankEditor by remember { mutableStateOf(false) }
    var editingRank by remember { mutableStateOf<CustomRank?>(null) }

    val matchedUser = remember(users, userLookup) {
        val q = userLookup.trim().lowercase()
        if (q.isEmpty()) null
        else users.firstOrNull {
            it.email.equals(q, ignoreCase = true) || it.userId.equals(q, ignoreCase = true)
        } ?: users.firstOrNull {
            it.email.lowercase().contains(q) || it.displayName.lowercase().contains(q)
        }
    }
    val selectedRank = customRanks.firstOrNull { it.resolvedId() == selectedRankId } ?: customRanks.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Strict privacy assurance card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Owner-Only Private Ranks: Role names and badges are strictly hidden from regular users and never appear on user profiles or the main UI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Assign Role by Email / UID
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Assign Role to User",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = userLookup,
                    onValueChange = { userLookup = it },
                    label = { Text("User Email, Name, or UID") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_role_user_lookup")
                )
                if (userLookup.isNotBlank()) {
                    Text(
                        text = if (matchedUser != null) {
                            "Matched: ${matchedUser.displayName} (${matchedUser.email})"
                        } else {
                            "No registered user matched '$userLookup'."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (matchedUser != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    customRanks.forEach { rank ->
                        val color = parseBadgeColorSafely(rank.badgeColorHex, MaterialTheme.colorScheme.primary)
                        FilterChip(
                            selected = selectedRankId == rank.resolvedId(),
                            onClick = { selectedRankId = rank.resolvedId() },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                )
                            },
                            label = { Text(rank.name) }
                        )
                    }
                }

                Button(
                    onClick = {
                        if (matchedUser != null && selectedRank != null) {
                            onAssignRole(matchedUser, selectedRank)
                        }
                    },
                    enabled = matchedUser != null && selectedRank != null && !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_assign_role_button")
                ) {
                    Text("Assign Private Rank")
                }

                if (userRoles.isNotEmpty()) {
                    Text(
                        text = "Active Private Assignments (${userRoles.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    userRoles.forEach { assignment ->
                        val c = parseBadgeColorSafely(assignment.badgeColorHex, MaterialTheme.colorScheme.primary)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = assignment.email.ifBlank { assignment.userId.take(16) },
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                color = c.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = assignment.rankName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = c,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Ranks & Custom Roles Management
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Ranks & Permissions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FilledTonalButton(
                onClick = {
                    editingRank = null
                    showRankEditor = true
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("admin_create_rank_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("New Rank")
            }
        }

        customRanks.forEach { rank ->
            val rankColor = parseBadgeColorSafely(rank.badgeColorHex, MaterialTheme.colorScheme.primary)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(rankColor)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rank.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (rank.systemDefault) "Default Role" else "Custom Rank",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (rank.resolvedId() != "owner") {
                            IconButton(onClick = {
                                editingRank = rank
                                showRankEditor = true
                            }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit rank", modifier = Modifier.size(18.dp))
                            }
                        }
                        if (!rank.systemDefault) {
                            IconButton(onClick = { onDeleteRank(rank) }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete custom rank",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val perms = rank.parsedPermissions()
                    Text(
                        text = if (perms.isEmpty()) {
                            "Permissions: Standard User (No admin access)"
                        } else {
                            "Permissions: " + perms.joinToString(", ") { it.label }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    if (showRankEditor) {
        CustomRankEditorDialog(
            initialRank = editingRank,
            onDismiss = { showRankEditor = false },
            onSave = { id, name, colorHex, perms, isSystem ->
                onSaveRank(id, name, colorHex, perms, isSystem)
                showRankEditor = false
            }
        )
    }
}

@Composable
private fun CustomRankEditorDialog(
    initialRank: CustomRank?,
    onDismiss: () -> Unit,
    onSave: (String?, String, String, List<String>, Boolean) -> Unit
) {
    var name by remember(initialRank) { mutableStateOf(initialRank?.name.orEmpty()) }
    var colorHex by remember(initialRank) { mutableStateOf(initialRank?.badgeColorHex ?: "#10A37F") }
    var selectedPerms by remember(initialRank) {
        mutableStateOf(initialRank?.permissions?.toSet() ?: emptySet())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialRank == null) "Create Custom Rank" else "Edit Rank: ${initialRank.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Rank Name") },
                    placeholder = { Text("e.g., Moderator, Senior Helper") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Badge Color (Owner-Only)", style = MaterialTheme.typography.labelMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    RANK_COLOR_SWATCHES.forEach { swatch ->
                        val swatchColor = parseBadgeColorSafely(swatch, MaterialTheme.colorScheme.primary)
                        val picked = colorHex.equals(swatch, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    width = if (picked) 2.5.dp else 0.dp,
                                    color = if (picked) Color.White else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable { colorHex = swatch },
                            contentAlignment = Alignment.Center
                        ) {
                            if (picked) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "Selected color",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                Text("Admin Permissions", style = MaterialTheme.typography.labelMedium)
                AdminPermission.entries.forEach { perm ->
                    val checked = perm.key in selectedPerms
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedPerms = if (checked) selectedPerms - perm.key else selectedPerms + perm.key
                            }
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selectedPerms = if (isChecked) selectedPerms + perm.key else selectedPerms - perm.key
                            }
                        )
                        Column {
                            Text(perm.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                perm.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initialRank?.resolvedId(),
                        name,
                        colorHex,
                        selectedPerms.toList(),
                        initialRank?.systemDefault == true
                    )
                },
                enabled = name.isNotBlank()
            ) {
                Text("Save Rank")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun AdminControlsTab(
    canManageAppConfig: Boolean,
    canManageBanners: Boolean,
    currentAppConfig: AppConfig,
    currentUsageLimits: UsageLimits,
    currentAnnouncement: Announcement?,
    currentBranding: AppBranding,
    isSaving: Boolean,
    onSaveAppConfig: (AppConfig) -> Unit,
    onSaveUsageLimits: (Int, Int) -> Unit,
    onSaveAnnouncement: (String, String, Boolean) -> Unit,
    onRemoveAnnouncement: () -> Unit,
    onSaveBranding: (String, String, String, String, String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var chatLimitText by remember(currentUsageLimits) { mutableStateOf(currentUsageLimits.chatLimitInt().toString()) }
    var imageLimitText by remember(currentUsageLimits) { mutableStateOf(currentUsageLimits.imageLimitInt().toString()) }

    var maintenanceMode by remember(currentAppConfig) { mutableStateOf(currentAppConfig.maintenanceMode) }
    var maintenanceMessage by remember(currentAppConfig) { mutableStateOf(currentAppConfig.maintenanceMessage) }
    var imageGenEnabled by remember(currentAppConfig) { mutableStateOf(currentAppConfig.imageGenEnabled) }
    var photoSolverEnabled by remember(currentAppConfig) { mutableStateOf(currentAppConfig.photoSolverEnabled) }
    var notesEnabled by remember(currentAppConfig) { mutableStateOf(currentAppConfig.notesEnabled) }
    var systemPrompt by remember(currentAppConfig) { mutableStateOf(currentAppConfig.effectiveSystemPrompt()) }

    var annTitle by remember(currentAnnouncement) { mutableStateOf(currentAnnouncement?.title.orEmpty().ifBlank { "Notice" }) }
    var annMessage by remember(currentAnnouncement) { mutableStateOf(currentAnnouncement?.message.orEmpty()) }
    var annActive by remember(currentAnnouncement) { mutableStateOf(currentAnnouncement?.active ?: true) }

    var appName by remember(currentBranding) { mutableStateOf(currentBranding.resolvedAppName()) }
    var logoBase64 by remember(currentBranding) { mutableStateOf(currentBranding.logoBase64) }
    var bannerBase64 by remember(currentBranding) { mutableStateOf(currentBranding.bannerBase64) }
    var bannerTitle by remember(currentBranding) { mutableStateOf(currentBranding.bannerTitle) }
    var bannerSubtitle by remember(currentBranding) { mutableStateOf(currentBranding.bannerSubtitle) }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = ImageUtils.decodeUriToBitmap(context, uri, maxDimension = 320)
                if (bmp != null) {
                    logoBase64 = withContext(Dispatchers.Default) {
                        ImageUtils.bitmapToBase64(bmp, maxDimension = 256, quality = 80)
                    }
                }
            }
        }
    }

    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = ImageUtils.decodeUriToBitmap(context, uri, maxDimension = 960)
                if (bmp != null) {
                    bannerBase64 = withContext(Dispatchers.Default) {
                        ImageUtils.bitmapToBase64(bmp, maxDimension = 840, quality = 76)
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (canManageAppConfig) {
            // Daily Usage Limits
            ControlSectionCard(title = "Daily Usage Limits") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = chatLimitText,
                        onValueChange = { chatLimitText = it.filter(Char::isDigit).take(3) },
                        label = { Text("Questions / day") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("admin_chat_limit_input")
                    )
                    OutlinedTextField(
                        value = imageLimitText,
                        onValueChange = { imageLimitText = it.filter(Char::isDigit).take(3) },
                        label = { Text("Images / day") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("admin_image_limit_input")
                    )
                }
                val qVal = chatLimitText.toIntOrNull()
                val imgVal = imageLimitText.toIntOrNull()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            chatLimitText = DEFAULT_DAILY_CHAT_LIMIT.toString()
                            imageLimitText = DEFAULT_DAILY_IMAGE_LIMIT.toString()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Defaults (20/4)")
                    }
                    Button(
                        onClick = {
                            if (qVal != null && imgVal != null) onSaveUsageLimits(qVal, imgVal)
                        },
                        enabled = !isSaving && qVal in 1..500 && imgVal in 1..100,
                        modifier = Modifier.weight(1f).testTag("admin_save_limits_button")
                    ) {
                        Text("Save Limits")
                    }
                }
            }

            // Maintenance Mode, Feature Toggles & Live AI System Prompt
            ControlSectionCard(title = "App & Feature Controls") {
                ToggleRow(
                    title = "Maintenance Mode",
                    subtitle = "Blocks non-owner users with your custom notice",
                    checked = maintenanceMode,
                    onCheckedChange = { maintenanceMode = it }
                )
                if (maintenanceMode) {
                    OutlinedTextField(
                        value = maintenanceMessage,
                        onValueChange = { maintenanceMessage = it },
                        label = { Text("Maintenance Message") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ToggleRow(
                    title = "Image Studio Tab",
                    subtitle = "Allow students to generate AI images",
                    checked = imageGenEnabled,
                    onCheckedChange = { imageGenEnabled = it }
                )
                ToggleRow(
                    title = "Homework Photo Solver",
                    subtitle = "Show camera & gallery upload inside Chat",
                    checked = photoSolverEnabled,
                    onCheckedChange = { photoSolverEnabled = it }
                )
                ToggleRow(
                    title = "Notes & Planner Tab",
                    subtitle = "Enable student notes summarizer and planner",
                    checked = notesEnabled,
                    onCheckedChange = { notesEnabled = it }
                )

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Live AI System Prompt",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = { systemPrompt = DEFAULT_ANSH_SYSTEM_PROMPT }) {
                        Text("Reset Default")
                    }
                }
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("admin_system_prompt_input")
                )

                Button(
                    onClick = {
                        onSaveAppConfig(
                            currentAppConfig.copy(
                                maintenanceMode = maintenanceMode,
                                maintenanceMessage = maintenanceMessage,
                                imageGenEnabled = imageGenEnabled,
                                photoSolverEnabled = photoSolverEnabled,
                                notesEnabled = notesEnabled,
                                systemPrompt = systemPrompt
                            )
                        )
                    },
                    enabled = !isSaving,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_save_config_button")
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Save App & AI Controls")
                    }
                }
            }
        }

        if (canManageBanners) {
            // Live Announcements
            ControlSectionCard(title = "Live Announcement Banner") {
                ToggleRow(
                    title = "Banner Active",
                    subtitle = "Display notice banner across all users' chats",
                    checked = annActive,
                    onCheckedChange = { annActive = it }
                )
                OutlinedTextField(
                    value = annTitle,
                    onValueChange = { annTitle = it },
                    label = { Text("Banner Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = annMessage,
                    onValueChange = { annMessage = it },
                    label = { Text("Banner Message") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onRemoveAnnouncement,
                        enabled = !isSaving,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Remove Banner")
                    }
                    Button(
                        onClick = { onSaveAnnouncement(annTitle, annMessage, annActive) },
                        enabled = !isSaving && annMessage.isNotBlank(),
                        modifier = Modifier.weight(1f).testTag("admin_publish_announcement_button")
                    ) {
                        Icon(Icons.Rounded.Campaign, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Publish")
                    }
                }
            }

            // App Branding
            ControlSectionCard(title = "App Branding & Media") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BrandLogoImage(
                        logoBase64 = logoBase64,
                        contentDescription = "Preview app logo",
                        size = 60.dp,
                        cornerRadius = 14.dp
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        FilledTonalButton(
                            onClick = {
                                logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Upload Logo")
                        }
                        if (logoBase64.isNotBlank()) {
                            TextButton(onClick = { logoBase64 = "" }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reset Logo")
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text("App Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (bannerBase64.isNotBlank()) {
                    PromotionalBannerCard(
                        branding = AppBranding(
                            appName = appName,
                            logoBase64 = logoBase64,
                            bannerBase64 = bannerBase64,
                            bannerTitle = bannerTitle,
                            bannerSubtitle = bannerSubtitle
                        )
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            bannerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Upload Promo Banner")
                    }
                    if (bannerBase64.isNotBlank()) {
                        OutlinedButton(onClick = { bannerBase64 = "" }) { Text("Clear") }
                    }
                }
                OutlinedTextField(
                    value = bannerTitle,
                    onValueChange = { bannerTitle = it },
                    label = { Text("Banner Headline") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bannerSubtitle,
                    onValueChange = { bannerSubtitle = it },
                    label = { Text("Banner Subtitle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onSaveBranding(appName, logoBase64, bannerBase64, bannerTitle, bannerSubtitle) },
                    enabled = !isSaving && appName.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("Save Branding Live")
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun ControlSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
