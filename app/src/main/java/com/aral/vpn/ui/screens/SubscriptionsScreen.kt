package com.aral.vpn.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aral.vpn.R
import com.aral.vpn.core.ConfigParser
import com.aral.vpn.core.ProxyProfile
import com.aral.vpn.core.UserSubscription
import com.aral.vpn.core.formatSize
import com.aral.vpn.ui.components.ConfigCard
import com.aral.vpn.ui.components.ZActionRow
import com.aral.vpn.ui.components.ZCard
import com.aral.vpn.ui.components.ZDivider
import com.aral.vpn.ui.components.ZEmptyState
import com.aral.vpn.ui.components.ZScreenHeader
import com.aral.vpn.ui.components.ZSectionLabel
import com.aral.vpn.ui.components.ZTinyAction
import com.aral.vpn.viewmodel.ZViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ============================================================================
 *  SUBSCRIPTIONS — the sources
 * ============================================================================
 *  One card per subscription with its real state: node count, last successful
 *  refresh, the panel's traffic/expiry header, and the nodes it produced (sorted
 *  by measured delay). The built-in public list is shown here as a read-only
 *  source so it is never mistaken for something the user owns.
 */
@Composable
fun SubscriptionsScreen(viewModel: ZViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val profiles by viewModel.profiles.collectAsState()
    val syncPublic by viewModel.syncingPublic.collectAsState()
    val pings by viewModel.pings.collectAsState()

    var showAddSubDialog by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<String?>(null) }
    var editSub by remember { mutableStateOf<UserSubscription?>(null) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }

    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val name = pendingDownload
        if (uri != null && name != null) writeSubConfigs(context, uri, name, profiles)
        pendingDownload = null
    }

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

    val orderedSubs = settings.customSubs.sortedByDescending { it.pinned }
    val publicCount = profiles.count {
        it.source == "sub" && com.aral.vpn.core.SubscriptionManager.isPublicGroup(it.groupName)
    }

    Column(modifier = modifier.fillMaxSize()) {
        ZScreenHeader(
            title = stringResource(R.string.subscriptions),
            subtitle = stringResource(R.string.subs_count, orderedSubs.size),
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZTinyAction(
                        label = null,
                        icon = Icons.Filled.Refresh,
                        onClick = { viewModel.syncSubscriptions() },
                        enabled = orderedSubs.isNotEmpty()
                    )
                    ZTinyAction(
                        label = null,
                        icon = Icons.Filled.Add,
                        onClick = { showAddSubDialog = true }
                    )
                }
            }
        )

        LazyColumn(
            contentPadding = PaddingValues(bottom = 20.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (orderedSubs.isEmpty()) {
                item {
                    ZEmptyState(
                        title = stringResource(R.string.no_subscriptions),
                        hint = stringResource(R.string.no_subscriptions_hint)
                    )
                }
            }

            items(orderedSubs, key = { it.name }) { sub ->
                val nodes = profiles
                    .filter { it.source == "sub" && it.groupName == sub.name }
                    .sortedByPing(pings)
                SubscriptionCard(
                    sub = sub,
                    nodeCount = nodes.size,
                    expanded = sub.name in expanded,
                    onToggle = {
                        expanded = if (sub.name in expanded) expanded - sub.name
                        else expanded + sub.name
                    },
                    onSync = { viewModel.syncSubscription(sub.name) },
                    onShare = { shareSubscription(context, sub) },
                    onDownload = {
                        pendingDownload = sub.name
                        createDocLauncher.launch(sanitizeFileName(sub.name) + ".txt")
                    },
                    onEdit = { editSub = sub },
                    onPin = { viewModel.togglePinSubscription(sub.name) },
                    onDelete = { viewModel.deleteSubscription(sub.name) },
                    pings = pings,
                    selectedId = null,
                    onSelectNode = { viewModel.selectProfile(it) }
                )
                if (sub.name in expanded && nodes.isNotEmpty()) {
                    nodes.forEach { node ->
                        ConfigCard(
                            profile = node,
                            ping = pings[node.id],
                            selected = false,
                            onSelect = { viewModel.selectProfile(node.id) },
                            onPing = { viewModel.pingProfile(node.id) },
                            onDelete = { viewModel.deleteProfile(node.id) },
                            onShare = { }
                        )
                    }
                }
            }

            // ------------------------------------------------ built-in public
            item {
                ZSectionLabel(stringResource(R.string.built_in_source))
                ZCard {
                    ZActionRow(
                        icon = Icons.Filled.Refresh,
                        label = stringResource(R.string.public_sub),
                        subtitle = stringResource(R.string.public_sub_desc, publicCount),
                        onClick = { viewModel.syncPublicSub() },
                        trailing = {
                            if (syncPublic) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    strokeWidth = 1.5.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    )
                }
            }

            // ---------------------------------------------------- manual import
            item {
                ZSectionLabel(stringResource(R.string.manual_section))
                ZCard {
                    ZActionRow(
                        icon = Icons.Filled.Edit,
                        label = stringResource(R.string.paste_link),
                        onClick = { showManualDialog = true }
                    )
                    ZDivider()
                    ZActionRow(
                        icon = Icons.Filled.QrCodeScanner,
                        label = stringResource(R.string.qr_scan),
                        onClick = {
                            qrLauncher.launch(
                                com.journeyapps.barcodescanner.ScanOptions()
                                    .setDesiredBarcodeFormats(
                                        com.journeyapps.barcodescanner.ScanOptions.QR_CODE
                                    )
                                    .setPrompt(context.getString(R.string.qr_prompt))
                                    .setBeepEnabled(false)
                            )
                        }
                    )
                    ZDivider()
                    ZActionRow(
                        icon = Icons.Filled.Description,
                        label = stringResource(R.string.from_file),
                        onClick = { filePicker.launch(arrayOf("text/plain", "text/*", "*/*")) }
                    )
                }
            }

            item {
                ZCard {
                    ZActionRow(
                        icon = Icons.Filled.Add,
                        label = stringResource(R.string.add_sub),
                        onClick = { showAddSubDialog = true }
                    )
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

    if (showManualDialog) {
        ManualImportDialog(
            onDismiss = { showManualDialog = false },
            onConfirm = { text ->
                viewModel.addManualLinks(text)
                showManualDialog = false
            }
        )
    }

    editSub?.let { sub ->
        EditSubscriptionDialog(
            subscription = sub,
            onDismiss = { editSub = null },
            onConfirm = { name, url ->
                viewModel.updateSubscription(sub.name, name, url)
                editSub = null
            }
        )
    }
}

@Composable
private fun SubscriptionCard(
    sub: UserSubscription,
    nodeCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSync: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onEdit: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    pings: Map<String, Int>,
    selectedId: String?,
    onSelectNode: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val refreshText = if (sub.lastSync > 0) {
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(sub.lastSync))
    } else {
        stringResource(R.string.never_synced)
    }

    ZCard(onClick = onToggle) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (sub.pinned) {
                            Icon(
                                imageVector = Icons.Filled.PushPin,
                                contentDescription = null,
                                tint = scheme.onSurface,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = sub.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "$nodeCount · $refreshText",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                ZTinyAction(
                    label = null,
                    icon = Icons.Filled.Refresh,
                    onClick = onSync
                )
                Box {
                    androidx.compose.material3.IconButton(
                        onClick = { menu = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.more_options),
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.share_sub)) },
                            onClick = {
                                menu = false
                                onShare()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.download_sub_file)) },
                            onClick = {
                                menu = false
                                onDownload()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.edit_sub)) },
                            onClick = {
                                menu = false
                                onEdit()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (sub.pinned) R.string.unpin_sub else R.string.pin_sub
                                    )
                                )
                            },
                            onClick = {
                                menu = false
                                onPin()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.delete),
                                    color = MaterialTheme.colorScheme.error
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(17.dp)
                                )
                            },
                            onClick = {
                                menu = false
                                onDelete()
                            }
                        )
                    }
                }
            }

            SubscriptionUsage(sub)
        }
    }
}

/** Traffic bar + remaining days published by the panel, when available. */
@Composable
private fun SubscriptionUsage(sub: UserSubscription) {
    val daysLeft = if (sub.expire > 0) {
        ((sub.expire * 1000L - System.currentTimeMillis()) / 86_400_000L).toInt()
    } else {
        0
    }
    val expiryText = when {
        sub.expire <= 0L -> ""
        daysLeft < 0 -> stringResource(R.string.sub_expired)
        else -> stringResource(R.string.sub_expire_days, daysLeft)
    }
    if (sub.total <= 0L && expiryText.isEmpty()) return

    Spacer(Modifier.height(8.dp))
    if (sub.total > 0L) {
        val fraction = (sub.used.toDouble() / sub.total.toDouble()).coerceIn(0.0, 1.0).toFloat()
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 12.dp)
                .height(2.dp),
            color = MaterialTheme.colorScheme.onSurface,
            trackColor = MaterialTheme.colorScheme.outline
        )
        Spacer(Modifier.height(5.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.sub_usage, formatSize(sub.used), formatSize(sub.total)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            if (expiryText.isNotEmpty()) {
                Text(
                    text = expiryText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else {
        Text(
            text = expiryText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun shareSubscription(context: Context, sub: UserSubscription) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "${sub.name}\n${sub.url}")
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_sub)))
}

private fun writeSubConfigs(
    context: Context,
    uri: Uri,
    name: String,
    profiles: List<ProxyProfile>
) {
    val lines = profiles
        .filter { it.source == "sub" && it.groupName == name }
        .mapNotNull { ConfigParser.toShareLink(it) }
    runCatching {
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
            writer.write(lines.joinToString("\n"))
        }
    }
}

private fun sanitizeFileName(name: String): String {
    val cleaned = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
    return cleaned.ifEmpty { "subscription" }
}

@Composable
fun AddSubscriptionDialog(onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.add_sub)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.sub_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.sub_url)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, url) }) { Text(stringResource(R.string.add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
private fun EditSubscriptionDialog(
    subscription: UserSubscription,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var name by remember(subscription.name) { mutableStateOf(subscription.name) }
    var url by remember(subscription.url) { mutableStateOf(subscription.url) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.edit_sub)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.sub_name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.sub_url)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, url) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

@Composable
fun ManualImportDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.manual_import)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.paste_link_hint)) },
                minLines = 4,
                maxLines = 10,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }) { Text(stringResource(R.string.add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
