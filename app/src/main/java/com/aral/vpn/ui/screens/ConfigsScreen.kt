package com.aral.vpn.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aral.vpn.R
import com.aral.vpn.core.ZCoreManager
import com.aral.vpn.core.ProxyProfile
import com.aral.vpn.core.SubscriptionManager
import com.aral.vpn.ui.components.ConfigCard
import com.aral.vpn.ui.components.ZActionRow
import com.aral.vpn.ui.components.ZCard
import com.aral.vpn.ui.components.ZDivider
import com.aral.vpn.ui.components.ZEmptyState
import com.aral.vpn.ui.components.ZPingDot
import com.aral.vpn.ui.components.ZScreenHeader
import com.aral.vpn.ui.components.ZSectionLabel
import com.aral.vpn.ui.components.ZTinyAction
import com.aral.vpn.viewmodel.ZViewModel

private data class ServerGroup(
    val id: String,
    val name: String,
    val profiles: List<ProxyProfile>,
    val syncable: Boolean,
    val emptyText: String,
    val groupKey: String = name
)

private const val PUBLIC_GROUP_ID = "public"

/**
 * Ordering rule used everywhere a server list appears: fastest first.
 * Untested/unreachable nodes sink to the bottom instead of pretending to be
 * fast, so a running ping test visibly re-sorts the whole list as results land.
 */
internal fun List<ProxyProfile>.sortedByPing(pings: Map<String, Int>): List<ProxyProfile> =
    sortedWith(
        compareBy(
            {
                val p = pings[it.id]
                if (p == null || p == ZCoreManager.PING_TESTING || p < 0) Int.MAX_VALUE else p
            },
            { pings[it.id] == null || pings[it.id]!! < 0 },
            { it.name.lowercase() }
        )
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigsScreen(viewModel: ZViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val profiles by viewModel.profiles.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val pings by viewModel.pings.collectAsState()
    val selectedId by viewModel.selectedId.collectAsState()
    val syncingSubName by viewModel.syncingSubName.collectAsState()
    val syncingSubs by viewModel.syncingSubs.collectAsState()
    val pingingSubName by viewModel.pingingSubName.collectAsState()
    val pingingAll by viewModel.pingAllRunning.collectAsState()
    val syncingPublic by viewModel.syncingPublic.collectAsState()
    val pingProgress by viewModel.pingProgress.collectAsState()

    var showAddSheet by remember { mutableStateOf(false) }
    var showAddSubDialog by remember { mutableStateOf(false) }
    var showManualForm by remember { mutableStateOf(false) }
    var shareProfile by remember { mutableStateOf<ProxyProfile?>(null) }
    // A raw Set is not reliably bundle-saveable; losing expansion on rotation
    // is far better than a crash while saving state.
    var expandedGroups by remember { mutableStateOf(emptySet<String>()) }

    val qrLauncher = rememberLauncherForActivityResult(
        com.journeyapps.barcodescanner.ScanContract()
    ) { result -> result.contents?.let { viewModel.addManualLinks(it) } }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val text = runCatching {
                context.contentResolver.openInputStream(it)
                    ?.bufferedReader()?.use { reader -> reader.readText() }
            }.getOrNull() ?: ""
            if (text.isNotBlank()) viewModel.addManualLinks(text)
        }
    }

    val subs = settings.customSubs.sortedByDescending { it.pinned }
    val subProfiles = profiles.filter { it.source == "sub" }
    val manualProfiles = profiles.filter { it.source == "manual" }
    val publicProfiles = subProfiles.filter { SubscriptionManager.isPublicGroup(it.groupName) }
    val bestProfiles = profiles
        .filter { (pings[it.id] ?: -1) >= 0 }
        .sortedByPing(pings)

    val groups = buildList {
        add(
            ServerGroup(
                id = "best",
                name = stringResource(R.string.best_ping),
                profiles = bestProfiles,
                syncable = false,
                emptyText = stringResource(R.string.best_ping_empty)
            )
        )
        add(
            ServerGroup(
                id = PUBLIC_GROUP_ID,
                name = stringResource(R.string.public_sub),
                profiles = publicProfiles.sortedByPing(pings),
                syncable = true,
                emptyText = if (syncingPublic) stringResource(R.string.public_sub_loading)
                else stringResource(R.string.public_sub_empty),
                groupKey = SubscriptionManager.PUBLIC_SUB_NAME
            )
        )
        subs.forEach { sub ->
            add(
                ServerGroup(
                    id = "sub:${sub.name}",
                    name = sub.name,
                    profiles = subProfiles.filter { it.groupName == sub.name }.sortedByPing(pings),
                    syncable = true,
                    emptyText = stringResource(R.string.group_empty)
                )
            )
        }
        if (manualProfiles.isNotEmpty()) {
            add(
                ServerGroup(
                    id = "manual",
                    name = stringResource(R.string.group_manual),
                    profiles = manualProfiles.sortedByPing(pings),
                    syncable = false,
                    emptyText = stringResource(R.string.group_empty)
                )
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        ZScreenHeader(
            title = stringResource(R.string.tab_configs),
            subtitle = when {
                pingingAll && pingProgress.second > 0 ->
                    stringResource(R.string.ping_progress, pingProgress.first, pingProgress.second)
                profiles.isNotEmpty() -> stringResource(R.string.servers_count, profiles.size)
                else -> stringResource(R.string.sorted_by_ping)
            },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pingingAll || pingingSubName != null) {
                        ZTinyAction(
                            label = null,
                            icon = Icons.Filled.Close,
                            onClick = { viewModel.cancelPing() },
                            danger = true
                        )
                    } else {
                        ZTinyAction(
                            label = null,
                            icon = Icons.Filled.NetworkCheck,
                            onClick = { viewModel.pingAll() },
                            enabled = profiles.isNotEmpty()
                        )
                    }
                    ZTinyAction(
                        label = null,
                        icon = Icons.Filled.Add,
                        onClick = { showAddSheet = true }
                    )
                }
            }
        )

        if (profiles.isEmpty() && subs.isEmpty()) {
            ZEmptyState(
                title = stringResource(R.string.empty_configs),
                action = {
                    ZTinyAction(
                        label = stringResource(R.string.public_sub),
                        icon = Icons.Filled.Refresh,
                        onClick = { viewModel.syncPublicSub() },
                        busy = syncingPublic,
                        enabled = !syncingPublic
                    )
                }
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(groups, key = { it.id }) { group ->
                    val expanded = group.id in expandedGroups
                    GroupBlock(
                        group = group,
                        expanded = expanded,
                        syncing = if (group.id == PUBLIC_GROUP_ID) syncingPublic
                        else syncingSubName == group.groupKey,
                        syncEnabled = syncingSubName == null && !syncingSubs && !syncingPublic,
                        pinging = pingingSubName == group.groupKey,
                        pingEnabled = pingingSubName == null && !pingingAll,
                        selectedId = selectedId,
                        pings = pings,
                        onToggle = {
                            expandedGroups = if (expanded) expandedGroups - group.id
                            else expandedGroups + group.id
                        },
                        onSync = {
                            if (group.id == PUBLIC_GROUP_ID) viewModel.syncPublicSub()
                            else viewModel.syncSubscription(group.groupKey)
                        },
                        onPingGroup = { viewModel.pingSubscription(group.groupKey) },
                        onCancelPing = { viewModel.cancelPing() },
                        onSelect = { viewModel.selectProfile(it) },
                        onPing = { viewModel.pingProfile(it) },
                        onDelete = { viewModel.deleteProfile(it) },
                        onShare = { shareProfile = it }
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 26.dp)) {
                Text(
                    text = stringResource(R.string.add_options).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                )
                SheetOption(Icons.Filled.Refresh, stringResource(R.string.add_sub)) {
                    showAddSheet = false
                    showAddSubDialog = true
                }
                SheetOption(Icons.Filled.ContentPaste, stringResource(R.string.add_from_clipboard)) {
                    showAddSheet = false
                    val text = clipboard.getText()?.text.orEmpty()
                    if (text.isBlank()) viewModel.postMessage(context.getString(R.string.clipboard_empty))
                    else viewModel.addManualLinks(text)
                }
                SheetOption(Icons.Filled.QrCodeScanner, stringResource(R.string.add_from_qr)) {
                    showAddSheet = false
                    qrLauncher.launch(
                        com.journeyapps.barcodescanner.ScanOptions()
                            .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                            .setPrompt(context.getString(R.string.qr_prompt))
                            .setBeepEnabled(false)
                    )
                }
                SheetOption(Icons.Filled.Description, stringResource(R.string.add_from_file)) {
                    showAddSheet = false
                    filePicker.launch(arrayOf("text/plain", "text/*", "*/*"))
                }
                SheetOption(Icons.Filled.Edit, stringResource(R.string.add_manual)) {
                    showAddSheet = false
                    showManualForm = true
                }
            }
        }
    }

    if (showAddSubDialog) {
        AddSubscriptionDialog(
            onDismiss = { showAddSubDialog = false },
            onConfirm = { name, url ->
                viewModel.addSubscription(name, url)
                showAddSubDialog = false
            }
        )
    }

    if (showManualForm) {
        ManualConfigDialog(
            onDismiss = { showManualForm = false },
            onConfirm = { profile ->
                viewModel.addManualProfile(profile)
                showManualForm = false
            }
        )
    }

    shareProfile?.let { profile ->
        ShareProfileDialog(profile = profile, onDismiss = { shareProfile = null })
    }
}

@Composable
private fun SheetOption(icon: ImageVector, label: String, onClick: () -> Unit) {
    ZActionRow(
        icon = icon,
        label = label,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 6.dp)
    )
}

@Composable
private fun GroupBlock(
    group: ServerGroup,
    expanded: Boolean,
    syncing: Boolean,
    syncEnabled: Boolean,
    pinging: Boolean,
    pingEnabled: Boolean,
    selectedId: String?,
    pings: Map<String, Int>,
    onToggle: () -> Unit,
    onSync: () -> Unit,
    onPingGroup: () -> Unit,
    onCancelPing: () -> Unit,
    onSelect: (String) -> Unit,
    onPing: (String) -> Unit,
    onDelete: (String) -> Unit,
    onShare: (ProxyProfile) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        ZCard(onClick = onToggle) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = group.profiles.size.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (group.profiles.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZPingDot(group.profiles.firstOrNull()?.let { pings[it.id] })
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = group.profiles.firstOrNull()?.name.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (group.syncable) {
                    Box(Modifier.padding(end = 2.dp)) {
                        ZTinyAction(
                            label = null,
                            icon = if (pinging) Icons.Filled.Close else Icons.Filled.NetworkCheck,
                            onClick = { if (pinging) onCancelPing() else onPingGroup() },
                            enabled = pingEnabled || pinging,
                            danger = pinging
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    ZTinyAction(
                        label = null,
                        icon = Icons.Filled.Refresh,
                        onClick = onSync,
                        enabled = syncEnabled || syncing,
                        busy = syncing
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.collapse_group else R.string.expand_group
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(18.dp)
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (group.profiles.isEmpty()) {
                    Text(
                        text = group.emptyText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 26.dp, vertical = 12.dp)
                    )
                } else {
                    group.profiles.forEach { profile ->
                        ConfigCard(
                            profile = profile,
                            ping = pings[profile.id],
                            selected = selectedId == profile.id,
                            onSelect = { onSelect(profile.id) },
                            onPing = { onPing(profile.id) },
                            onDelete = { onDelete(profile.id) },
                            onShare = { onShare(profile) }
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}
