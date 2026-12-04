package com.aral.vpn.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aral.vpn.R
import com.aral.vpn.core.ProxyProfile
import com.aral.vpn.ui.components.ConfigCard
import com.aral.vpn.ui.components.ZEmptyState
import com.aral.vpn.ui.components.ZScreenHeader
import com.aral.vpn.ui.components.ZTinyAction
import com.aral.vpn.viewmodel.ZViewModel

/**
 * ============================================================================
 *  SERVERS — the fast picker
 * ============================================================================
 *  A flat, always-sorted view of every node the app knows, independent of which
 *  subscription or group it came from. It is ordered by measured delay, so the
 *  best node available right now is the first row on screen, and one action can
 *  test everything and switch to the winner.
 */
@Composable
fun ServersScreen(viewModel: ZViewModel, modifier: Modifier = Modifier) {
    val profiles by viewModel.profiles.collectAsState()
    val pings by viewModel.pings.collectAsState()
    val selectedId by viewModel.selectedId.collectAsState()
    val pingingAll by viewModel.pingAllRunning.collectAsState()
    val fastestRunning by viewModel.fastestRunning.collectAsState()
    val pingProgress by viewModel.pingProgress.collectAsState()
    var shareProfile by remember { mutableStateOf<ProxyProfile?>(null) }

    val sorted = profiles.sortedByPing(pings)
    val reachable = profiles.count { (pings[it.id] ?: -1) >= 0 }

    Column(modifier = modifier.fillMaxSize()) {
        ZScreenHeader(
            title = stringResource(R.string.tab_servers),
            subtitle = when {
                pingingAll && pingProgress.second > 0 ->
                    stringResource(R.string.ping_progress, pingProgress.first, pingProgress.second)
                profiles.isEmpty() -> stringResource(R.string.sorted_by_ping)
                else -> stringResource(R.string.servers_reachable, reachable, profiles.size)
            },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pingingAll || fastestRunning) {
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
                        icon = Icons.Filled.Bolt,
                        onClick = {
                            if (fastestRunning) viewModel.cancelPing() else viewModel.autoSelectFastest()
                        },
                        enabled = profiles.isNotEmpty(),
                        busy = fastestRunning
                    )
                }
            }
        )

        if (profiles.isEmpty()) {
            ZEmptyState(
                title = stringResource(R.string.empty_servers),
                hint = stringResource(R.string.empty_servers_hint)
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(sorted, key = { it.id }) { profile ->
                    ConfigCard(
                        profile = profile,
                        ping = pings[profile.id],
                        selected = selectedId == profile.id,
                        onSelect = { viewModel.selectProfile(profile.id) },
                        onPing = { viewModel.pingProfile(profile.id) },
                        onDelete = null,
                        onShare = { shareProfile = profile }
                    )
                }
                item {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.sorted_by_ping_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 26.dp)
                    )
                }
            }
        }
    }

    shareProfile?.let { profile ->
        ShareProfileDialog(profile = profile, onDismiss = { shareProfile = null })
    }
}
