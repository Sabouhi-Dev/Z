package com.aral.vpn.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aral.vpn.R
import com.aral.vpn.ui.components.CompassPage
import com.aral.vpn.ui.components.ZCompass
import com.aral.vpn.ui.screens.ConfigsScreen
import com.aral.vpn.ui.screens.HomeScreen
import com.aral.vpn.ui.screens.ServersScreen
import com.aral.vpn.ui.screens.SettingsScreen
import com.aral.vpn.ui.screens.SubscriptionsScreen
import com.aral.vpn.ui.theme.ZTheme
import com.aral.vpn.viewmodel.ZViewModel
import com.aral.vpn.viewmodel.ConnState

/**
 * ============================================================================
 *  Z ROOT — one dial, five pages, one switch
 * ============================================================================
 *  The old bottom bar is gone. Navigation is the compass at the base of the
 *  screen, and the VPN switch lives at the dial's centre, so the primary action
 *  is always one thumb-reach away from wherever the user is.
 */
@Composable
fun ZRoot(viewModel: ZViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    val activity = context as? ComponentActivity

    LaunchedEffect(settings.darkTheme) {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (settings.darkTheme) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
            navigationBarStyle = if (settings.darkTheme) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        )
    }

    ZTheme(darkTheme = settings.darkTheme) {
        var page by rememberSaveable { mutableIntStateOf(0) }
        val snackbarHostState = remember { SnackbarHostState() }
        val message by viewModel.message.collectAsState()
        val connState by viewModel.connState.collectAsState()
        val connectError by viewModel.connectError.collectAsState()
        val seconds by viewModel.timerSeconds.collectAsState()

        LaunchedEffect(message) {
            message?.let {
                snackbarHostState.showSnackbar(it)
                viewModel.consumeMessage()
            }
        }

        // ------------------------------------------------------------ connect
        val vpnLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) viewModel.connect()
            else viewModel.postMessage(context.getString(R.string.vpn_permission_denied))
        }
        val notifLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { /* optional */ }

        fun onConnectClick() {
            when (connState) {
                ConnState.DISCONNECTED -> {
                    val prefs = context.getSharedPreferences("z_boot", Context.MODE_PRIVATE)
                    if (!prefs.getBoolean("perms_requested", false)) {
                        prefs.edit().putBoolean("perms_requested", true).apply()
                        if (Build.VERSION.SDK_INT >= 33) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    val intent: Intent? = VpnService.prepare(context)
                    if (intent != null) vpnLauncher.launch(intent) else viewModel.connect()
                }
                else -> viewModel.disconnect()
            }
        }

        val pages = listOf(
            CompassPage(stringResource(R.string.tab_home), Icons.Filled.Home),
            CompassPage(stringResource(R.string.tab_configs), Icons.Filled.GridView),
            CompassPage(stringResource(R.string.tab_subs), Icons.Filled.CloudSync),
            CompassPage(stringResource(R.string.tab_servers), Icons.Filled.Language),
            CompassPage(stringResource(R.string.tab_settings), Icons.Filled.Settings)
        )

        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        val forward = targetState > initialState
                        (fadeIn(tween(220)) + slideInHorizontally(
                            tween(260)
                        ) { width -> if (forward) width / 12 else -width / 12 })
                            .togetherWith(
                                fadeOut(tween(150)) + slideOutHorizontally(
                                    tween(220)
                                ) { width -> if (forward) -width / 12 else width / 12 }
                            )
                    },
                    label = "pages",
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) { index ->
                    when (index) {
                        0 -> HomeScreen(viewModel)
                        1 -> ConfigsScreen(viewModel)
                        2 -> SubscriptionsScreen(viewModel)
                        3 -> ServersScreen(viewModel)
                        else -> SettingsScreen(viewModel)
                    }
                }

                ZCompass(
                    pages = pages,
                    selected = page,
                    onSelect = { page = it },
                    state = connState,
                    error = connectError,
                    seconds = seconds,
                    onConnectClick = { onConnectClick() },
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 4.dp)
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 212.dp, start = 16.dp, end = 16.dp)
            ) { data ->
                Snackbar(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) { androidx.compose.material3.Text(data.visuals.message) }
            }
        }
    }
}
