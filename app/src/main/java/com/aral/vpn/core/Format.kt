package com.aral.vpn.core

import java.util.Locale

/** Formatting helpers shared between UI and service. */

fun formatBytes(bytesPerSec: Long): String {
    if (bytesPerSec < 0) return "—"
    val b = bytesPerSec.toDouble()
    return when {
        b >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB/s", b / 1_048_576.0)
        b >= 1024.0 -> String.format(Locale.US, "%.0f KB/s", b / 1024.0)
        else -> String.format(Locale.US, "%.0f B/s", b)
    }
}

/** Human readable data amount (bytes), used by subscription usage. */
fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val b = bytes.toDouble()
    return when {
        b >= 1024.0 * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024 * 1024))
        b >= 1024.0 * 1024 -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024))
        b >= 1024.0 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
        else -> String.format(Locale.US, "%.0f B", b)
    }
}

fun formatDuration(seconds: Long): String {
    val s = seconds % 60
    val m = (seconds / 60) % 60
    val h = seconds / 3600
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}

fun formatPing(ping: Int?): String =
    if (ping == null || ping < 0) "—" else "$ping ms"

/** Protocol badge text — uppercase, safe for user subscription & manual profiles. */
fun protocolBadge(protocol: String): String = protocol.uppercase(Locale.US)
