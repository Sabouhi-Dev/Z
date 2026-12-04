package com.aral.vpn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class ZApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_VPN,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_VPN = "z_vpn_channel"
    }
}
