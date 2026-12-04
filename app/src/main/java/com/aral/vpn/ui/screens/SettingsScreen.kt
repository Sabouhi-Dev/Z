package com.aral.vpn.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aral.vpn.BuildConfig
import com.aral.vpn.R
import com.aral.vpn.core.ZCoreManager
import com.aral.vpn.core.ReleaseInfo
import com.aral.vpn.core.UpdateChecker
import com.aral.vpn.core.UpdateResult
import com.aral.vpn.core.formatPing
import com.aral.vpn.ui.components.ZActionRow
import com.aral.vpn.ui.components.ZCard
import com.aral.vpn.ui.components.ZDivider
import com.aral.vpn.ui.components.ZPingDot
import com.aral.vpn.ui.components.ZScreenHeader
import com.aral.vpn.ui.components.ZSectionLabel
import com.aral.vpn.ui.components.ZTinyAction
import com.aral.vpn.viewmodel.ZViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ============================================================================
 *  SETTINGS — grouped, not stacked
 * ============================================================================
 *  Same settings as before, regrouped so each card answers one question:
 *  appearance, connection, behaviour, diagnostics, update, about. Switches and
 *  fields are the real existing options — nothing here is decorative.
 */
@Composable
fun SettingsScreen(viewModel: ZViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsState()
    val sitePings by viewModel.sitePings.collectAsState()
    val sitePingRunning by viewModel.sitePingRunning.collectAsState()
    val updateResult by viewModel.updateResult.collectAsState()
    val updateChecking by viewModel.updateChecking.collectAsState()

    var showLogDialog by remember { mutableStateOf(false) }
    var showSplitDialog by remember { mutableStateOf(false) }
    var showConnectionEditor by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        ZScreenHeader(
            title = stringResource(R.string.tab_settings),
            subtitle = stringResource(R.string.version_label, BuildConfig.VERSION_NAME)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 22.dp)
        ) {
            // ------------------------------------------------------ appearance
            ZSectionLabel(stringResource(R.string.appearance_section))
            ZCard {
                ZActionRow(
                    icon = Icons.Filled.DarkMode,
                    label = stringResource(R.string.dark_mode),
                    onClick = { viewModel.toggleTheme() },
                    trailing = {
                        Switch(
                            checked = settings.darkTheme,
                            onCheckedChange = { viewModel.toggleTheme() }
                        )
                    }
                )
            }

            // ------------------------------------------------------ connection
            ZSectionLabel(stringResource(R.string.connection_section))
            ZCard {
                ZActionRow(
                    icon = Icons.Filled.Tune,
                    label = stringResource(R.string.advanced_connection),
                    subtitle = "${settings.socksPort} · ${settings.remoteDns}",
                    onClick = { showConnectionEditor = true }
                )
            }

            // -------------------------------------------------------- behaviour
            ZSectionLabel(stringResource(R.string.behaviour_section))
            ZCard {
                SwitchRow(
                    label = stringResource(R.string.auto_connect),
                    checked = settings.autoConnect,
                    onChange = { viewModel.setAutoConnect(it) }
                )
                ZDivider()
                SwitchRow(
                    label = stringResource(R.string.bypass_lan),
                    checked = settings.bypassLan,
                    onChange = { viewModel.setBypassLan(it) }
                )
                ZDivider()
                SwitchRow(
                    label = stringResource(R.string.auto_sync_subs),
                    checked = settings.autoSyncSubs,
                    onChange = { viewModel.setAutoSyncSubs(it) }
                )
                ZDivider()
                ZActionRow(
                    icon = Icons.Filled.Tune,
                    label = stringResource(R.string.split_tunnel),
                    subtitle = splitSummary(settings.splitMode, settings.splitApps.size),
                    onClick = { showSplitDialog = true }
                )
            }

            // ------------------------------------------------------ diagnostics
            ZSectionLabel(stringResource(R.string.diagnostics_section))
            ZCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.site_ping_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.weight(1f))
                        ZTinyAction(
                            label = stringResource(
                                if (sitePingRunning) R.string.stop_ping else R.string.site_ping_start
                            ),
                            icon = Icons.Filled.Public,
                            onClick = {
                                if (sitePingRunning) viewModel.cancelPing() else viewModel.pingSites()
                            }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    ZCoreManager.PING_SITES.chunked(2).forEach { rowSites ->
                        Row(Modifier.fillMaxWidth()) {
                            rowSites.forEach { (name, _) ->
                                SitePingCell(
                                    name = name,
                                    ms = sitePings[name],
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowSites.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                ZDivider()
                ZActionRow(
                    icon = Icons.Filled.Terminal,
                    label = stringResource(R.string.log_viewer),
                    onClick = { showLogDialog = true }
                )
            }

            // ----------------------------------------------------------- update
            ZSectionLabel(stringResource(R.string.update_section))
            UpdateCard(
                result = updateResult,
                checking = updateChecking,
                onCheck = { viewModel.checkForUpdates() },
                onOpen = { url -> openUrl(context, url) }
            )

            // ------------------------------------------------------------ about
            ZSectionLabel(stringResource(R.string.about_section))
            ZCard {
                ZActionRow(
                    icon = Icons.Filled.Code,
                    label = stringResource(R.string.github_label),
                    subtitle = UpdateChecker.OWNER,
                    onClick = { openUrl(context, "https://github.com/${UpdateChecker.OWNER}") },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                )
                ZDivider()
                ZActionRow(
                    icon = Icons.Filled.SystemUpdate,
                    label = stringResource(R.string.releases_label),
                    subtitle = UpdateChecker.RELEASES_PAGE.removePrefix("https://"),
                    onClick = { openUrl(context, UpdateChecker.RELEASES_PAGE) },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                )
            }

            Text(
                text = stringResource(R.string.about_tagline),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }

    if (showConnectionEditor) {
        ConnectionSettingsDialog(
            socksPort = settings.socksPort,
            testUrl = settings.testUrl,
            remoteDns = settings.remoteDns,
            onDismiss = { showConnectionEditor = false },
            onSave = { port, url, dns ->
                viewModel.saveConnectionSettings(port, url, dns)
                showConnectionEditor = false
            }
        )
    }

    if (showSplitDialog) {
        SplitTunnelDialog(
            mode = settings.splitMode,
            selected = settings.splitApps,
            onDismiss = { showSplitDialog = false },
            onSave = { mode, apps ->
                viewModel.setSplitTunnel(mode, apps)
                showSplitDialog = false
            }
        )
    }

    if (showLogDialog) {
        AlertDialog(
            onDismissRequest = { showLogDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(stringResource(R.string.log_viewer)) },
            text = {
                val logs = ZCoreManager.logSnapshot()
                Column(
                    Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = if (logs.isEmpty()) stringResource(R.string.log_empty)
                        else logs.takeLast(80).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            textDirection = TextDirection.Ltr
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showLogDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/** The update channel, with every state spelled out honestly. */
@Composable
private fun UpdateCard(
    result: UpdateResult?,
    checking: Boolean,
    onCheck: () -> Unit,
    onOpen: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    ZCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.update_section),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurface
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when (result) {
                            null -> stringResource(R.string.update_idle)
                            UpdateResult.UpToDate -> stringResource(R.string.update_uptodate)
                            UpdateResult.NoReleases -> stringResource(R.string.update_no_releases)
                            is UpdateResult.Available ->
                                stringResource(R.string.update_available, result.release.version)
                            is UpdateResult.Failure ->
                                stringResource(R.string.update_failed, result.reason)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                ZTinyAction(
                    label = null,
                    icon = Icons.Filled.SystemUpdate,
                    onClick = onCheck,
                    busy = checking,
                    enabled = !checking
                )
            }

            if (result is UpdateResult.Available) {
                val release: ReleaseInfo = result.release
                if (release.notes.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = release.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(12.dp))
                ZTinyAction(
                    label = stringResource(R.string.update_download),
                    icon = Icons.Filled.SystemUpdate,
                    onClick = { onOpen(release.apkUrl ?: release.pageUrl) }
                )
            }
        }
    }
}

@Composable
private fun SitePingCell(name: String, ms: Int?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(vertical = 5.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ZPingDot(ms)
        Spacer(Modifier.width(7.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = formatPing(ms),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun splitSummary(mode: Int, count: Int): String {
    val modeText = stringResource(
        when (mode) {
            1 -> R.string.split_mode_only
            2 -> R.string.split_mode_except
            else -> R.string.split_mode_off
        }
    )
    return if (mode == 0) modeText
    else "$modeText · " + stringResource(R.string.split_apps_count, count)
}

@Composable
private fun ConnectionSettingsDialog(
    socksPort: Int,
    testUrl: String,
    remoteDns: String,
    onDismiss: () -> Unit,
    onSave: (Int, String, String) -> Unit
) {
    var port by remember { mutableStateOf(socksPort.toString()) }
    var url by remember { mutableStateOf(testUrl) }
    var dns by remember { mutableStateOf(remoteDns) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.advanced_connection)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text(stringResource(R.string.socks_port)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.test_url)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dns,
                    onValueChange = { dns = it },
                    label = { Text(stringResource(R.string.remote_dns)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(port.toIntOrNull() ?: 10808, url, dns) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/** Per-app split tunnelling picker (only some apps / all except some apps). */
@Composable
private fun SplitTunnelDialog(
    mode: Int,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Int, Set<String>) -> Unit
) {
    val context = LocalContext.current
    var newMode by remember { mutableStateOf(mode) }
    var apps by remember { mutableStateOf(selected) }
    var installed by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    LaunchedEffect(Unit) {
        installed = withContext(Dispatchers.IO) { loadInstalledApps(context) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.split_tunnel)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0 to R.string.split_mode_off,
                        1 to R.string.split_mode_only,
                        2 to R.string.split_mode_except
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = newMode == value,
                            onClick = { newMode = value },
                            label = {
                                Text(
                                    stringResource(label),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (newMode != 0) {
                    if (installed.isEmpty()) {
                        Text(
                            stringResource(R.string.no_apps),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(installed, key = { it.first }) { (pkg, label) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            apps = if (pkg in apps) apps - pkg else apps + pkg
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = pkg in apps,
                                        onCheckedChange = { checked ->
                                            apps = if (checked) apps + pkg else apps - pkg
                                        }
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(newMode, apps) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

private fun loadInstalledApps(context: Context): List<Pair<String, String>> = runCatching {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    pm.queryIntentActivities(intent, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .sortedBy { it.second.lowercase() }
}.getOrDefault(emptyList())

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
