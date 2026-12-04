package com.aral.vpn.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.aral.vpn.MainActivity
import com.aral.vpn.R
import com.aral.vpn.ZApp
import com.aral.vpn.core.ZConfigManager
import com.aral.vpn.core.ZCoreManager
import com.aral.vpn.core.AppSettings
import com.aral.vpn.core.ProxyProfile
import com.aral.vpn.core.ProfileRepository
import com.aral.vpn.core.SettingsStore
import com.aral.vpn.core.formatBytes
import com.aral.vpn.core.formatDuration
import com.aral.vpn.viewmodel.ConnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * ============================================================================
 *  Z VPN SERVICE — ported from v2rayNG CoreVpnService
 * ============================================================================
 *  1. establishes the TUN interface (same defaults as v2rayNG: /30 private
 *     VLAN, full route or the minimum bypass-LAN routed list, own UID
 *     disallowed so the core's sockets never loop into the tunnel),
 *  2. hands the fd to libv2ray: the Xray core runs IN-PROCESS and its `tun`
 *     inbound (gVisor netstack) reads the VPN interface directly,
 *  3. keeps the live foreground notification updated from the core's own
 *     traffic counters (queryAllOutboundTrafficStats),
 *  4. broadcasts state changes to the UI via [ACTION_STATE].
 */
class ZVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var tun: ParcelFileDescriptor? = null
    private var ticker: Job? = null

    private var startedAt = 0L
    private var totalUp = 0L
    private var totalDown = 0L
    private var profileName = ""
    private var notificationShown = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> scope.launch { stopAllService() }
            else -> scope.launch { connect() } // ACTION_CONNECT or system relaunch (null)
        }
        return START_STICKY
    }

    // ------------------------------------------------------------- connect

    private suspend fun connect() {
        if (tun != null) {
            broadcastState(ConnState.CONNECTED)
            return
        }

        val store = SettingsStore(applicationContext)
        val settings: AppSettings = store.settings.first()
        val selectedId = store.readSelectedId()
        val profiles = ProfileRepository.loadAll(store)
        val profile: ProxyProfile? =
            profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()

        if (profile == null) {
            fail(getString(R.string.error_no_configs))
            return
        }
        if (!ZConfigManager.isProtocolSupported(profile)) {
            fail(getString(R.string.unsupported_protocol, profile.protocol))
            return
        }

        // VPN permission may have been revoked since the last grant.
        if (prepare(this) != null) {
            fail(getString(R.string.vpn_permission_denied))
            return
        }

        broadcastState(ConnState.CONNECTING)
        ZCoreManager.initEnv(applicationContext)

        val vpn = establishTun(settings)
        if (vpn == null) {
            fail(getString(R.string.tun_failed))
            return
        }
        tun = vpn

        // Hand the TUN fd to the in-process core (v2rayNG startCoreLoop).
        if (!ZCoreManager.startCoreLoop(profile, settings, vpn.fd)) {
            val msg = getString(R.string.engine_failed) +
                    (ZCoreManager.lastError?.let { ": $it" } ?: "")
            try { vpn.close() } catch (_: Exception) { }
            tun = null
            fail(msg)
            return
        }

        startedAt = System.currentTimeMillis()
        totalUp = 0
        totalDown = 0
        profileName = profile.name

        startForeground(NOTIFICATION_ID, buildNotification(0, 0, 0))
        notificationShown = true
        setTileConnected(true)
        broadcastState(ConnState.CONNECTED)

        ticker = scope.launch {
            while (isActive) {
                delay(1000)
                tick()
            }
        }
    }

    /** v2rayNG notification speed update comes from the core's own counters. */
    private fun tick() {
        val (up, down) = ZCoreManager.queryTraffic()
        totalUp += up
        totalDown += down
        val seconds = (System.currentTimeMillis() - startedAt) / 1000
        // Updating an existing notification never needs another
        // startForeground(), so the FGS binding is not re-created every second.
        if (notificationShown) {
            getSystemService(android.app.NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(seconds, up, down))
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(seconds, up, down))
            notificationShown = true
        }
        broadcastState(ConnState.CONNECTED, seconds, up, down)
    }

    // --------------------------------------------------------------- TUN

    private fun establishTun(settings: AppSettings): ParcelFileDescriptor? = try {
        val builder = Builder()
            .setMtu(ZConfigManager.TUN_MTU)
            .setSession("Z")
            // Same point-to-point VLAN as v2rayNG's default address config.
            .addAddress("10.10.14.1", 30)
        if (settings.bypassLan) {
            // Minimum routed list that excludes LAN — identical to v2rayNG.
            ZConfigManager.ROUTED_IP_LIST.forEach { cidr ->
                val parts = cidr.split('/')
                builder.addRoute(parts[0], parts[1].toInt())
            }
        } else {
            builder.addRoute("0.0.0.0", 0)
        }
        builder.addDnsServer(settings.remoteDns)
        // Own UID must reach the proxy server through the real network —
        // the same single anti-loop mechanism v2rayNG relies on.
        builder.addDisallowedApplication(packageName)
        // Per-app split tunnelling (v2rayNG / Hiddify style).
        if (settings.splitMode == 1) {
            var allowed = 0
            settings.splitApps.forEach { pkg ->
                if (pkg != packageName && runCatching {
                        builder.addAllowedApplication(pkg)
                    }.isSuccess
                ) allowed++
            }
            ZCoreManager.appendLog("split tunnel: $allowed app(s) only")
        } else if (settings.splitMode == 2) {
            settings.splitApps.forEach { pkg ->
                if (pkg != packageName) runCatching {
                    builder.addDisallowedApplication(pkg)
                }
            }
            ZCoreManager.appendLog("split tunnel: ${settings.splitApps.size} excluded")
        }
        if (Build.VERSION.SDK_INT >= 29) {
            builder.setMetered(false)
        }
        builder.establish()
    } catch (t: Throwable) {
        ZCoreManager.appendLog("TUN establish failed: ${t.message}")
        null
    }

    // ----------------------------------------------------------- disconnect

    private suspend fun stopAllService() {
        ticker?.cancel()
        ticker = null
        ZCoreManager.stopCoreLoop()
        try { tun?.close() } catch (_: Exception) { }
        tun = null
        notificationShown = false
        setTileConnected(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        broadcastState(ConnState.DISCONNECTED)
        stopSelf()
    }

    private fun fail(message: String) {
        ZCoreManager.appendLog("connect failed: $message")
        // startForegroundService() requires startForeground() before teardown.
        runCatching { startForeground(NOTIFICATION_ID, buildNotification(0, 0, 0)) }
        notificationShown = false
        setTileConnected(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        broadcastError(message)
        broadcastState(ConnState.DISCONNECTED)
        stopSelf()
    }

    // --------------------------------------------------------- notification

    private fun buildNotification(seconds: Long, up: Long, down: Long): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val disconnectIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ZVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (profileName.isBlank()) "Z" else "Z • $profileName"
        return NotificationCompat.Builder(this, ZApp.CHANNEL_VPN)
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setContentTitle(title)
            .setContentText(
                "${formatDuration(seconds)}  •  ↓ ${formatBytes(down)}  ↑ ${formatBytes(up)}"
            )
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.action_disconnect), disconnectIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    // ------------------------------------------------------------- broadcast

    private fun broadcastState(
        state: ConnState,
        seconds: Long = 0,
        up: Long = 0,
        down: Long = 0
    ) {
        val intent = Intent(ACTION_STATE)
            .setPackage(packageName)
            .putExtra(EXTRA_STATE, state.name)
            .putExtra(EXTRA_SECONDS, seconds)
            .putExtra(EXTRA_UP, up)
            .putExtra(EXTRA_DOWN, down)
        sendBroadcast(intent)
    }

    /** Keeps the Quick Settings tile in sync with the real service state. */
    private fun setTileConnected(connected: Boolean) {
        runCatching {
            getSharedPreferences(BOOT_PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_TILE_CONNECTED, connected).apply()
            ZTileService.refreshState(this)
        }
    }

    private fun broadcastError(message: String) {
        val intent = Intent(ACTION_STATE)
            .setPackage(packageName)
            .putExtra(EXTRA_ERROR, message)
        sendBroadcast(intent)
    }

    // ----------------------------------------------------------------- misc

    override fun onRevoke() {
        // Permission revoked from system settings — tear everything down.
        scope.launch { stopAllService() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "com.aral.vpn.action.CONNECT"
        const val ACTION_DISCONNECT = "com.aral.vpn.action.DISCONNECT"
        const val ACTION_STATE = "com.aral.vpn.action.STATE"

        const val EXTRA_STATE = "state"
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_UP = "up"
        const val EXTRA_DOWN = "down"
        const val EXTRA_ERROR = "error"

        private const val NOTIFICATION_ID = 1001

        /** SharedPreferences mirror readable synchronously (boot receiver / tile). */
        const val BOOT_PREFS = "z_boot"
        const val PREF_TILE_CONNECTED = "tile_connected"

        fun start(context: android.content.Context, action: String) {
            val intent = Intent(context, ZVpnService::class.java).setAction(action)
            context.startForegroundService(intent)
        }
    }
}
