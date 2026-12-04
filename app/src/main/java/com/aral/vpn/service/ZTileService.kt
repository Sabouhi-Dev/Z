package com.aral.vpn.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.aral.vpn.MainActivity
import com.aral.vpn.R

/**
 * One-tap Quick Settings tile (Android 7+).
 *
 * Tapping it while disconnected starts the VPN service; tapping it while
 * connected disconnects. When the VPN permission was never granted the app is
 * opened so the user can approve it once.
 */
@RequiresApi(Build.VERSION_CODES.N)
class ZTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isConnected()) {
            ZVpnService.start(this, ZVpnService.ACTION_DISCONNECT)
            updateTile()
            return
        }
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            openApp()
        } else {
            ZVpnService.start(this, ZVpnService.ACTION_CONNECT)
        }
    }

    private fun openApp() {
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(Intent(this, MainActivity::class.java))
        }
    }

    private fun updateTile() {
        val tile: Tile = qsTile ?: return
        val connected = isConnected()
        tile.state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.contentDescription = getString(
            if (connected) R.string.status_connected else R.string.status_disconnected
        )
        tile.updateTile()
    }

    private fun isConnected(): Boolean = getSharedPreferences(
        ZVpnService.BOOT_PREFS, MODE_PRIVATE
    ).getBoolean(ZVpnService.PREF_TILE_CONNECTED, false)

    companion object {
        /** Asks the system to redraw the tile after a state change. */
        fun refreshState(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, ZTileService::class.java)
                )
            }
        }
    }
}
