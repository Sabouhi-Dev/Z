package com.aral.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aral.vpn.core.SettingsStore

/**
 * Starts the VPN on boot when the user enabled "auto connect".
 * Reads the plain SharedPreferences mirror kept by [SettingsStore]
 * (DataStore cannot be read synchronously inside a receiver).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences(
            SettingsStore.BOOT_PREFS, Context.MODE_PRIVATE
        )
        if (prefs.getBoolean("autoConnect", false)) {
            ZVpnService.start(context, ZVpnService.ACTION_CONNECT)
        }
    }
}
