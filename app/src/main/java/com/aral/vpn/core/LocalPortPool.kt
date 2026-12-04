package com.aral.vpn.core

import java.net.InetAddress
import java.net.ServerSocket

/**
 * Hands out loopback SOCKS ports for the short-lived Xray instances used by
 * real-delay tests.
 *
 * Why this exists: a delay test builds a speed-test config with a local SOCKS
 * inbound and starts it for a second or two. If two tests ask the kernel for a
 * free port at the same moment they can be handed the same number, and the
 * second instance then dies with "address already in use" — the exact symptom
 * behind "the first tests are fine, later ones fail". Ports are therefore
 * reserved here until the test that owns them is finished, so no two live
 * instances ever share one.
 */
object LocalPortPool {

    private val inUse = HashSet<Int>()

    /** Reserves an unused loopback port. */
    @Synchronized
    fun acquire(): Int {
        repeat(64) {
            val port = runCatching {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            }.getOrNull() ?: return@repeat
            if (inUse.add(port)) return port
        }
        // Fall back to a deterministic range above the common SOCKS default.
        var port = 20800
        synchronized(this) {
            while (port in inUse && port < 30000) port++
            inUse.add(port)
        }
        return port
    }

    /** Releases a port once its test instance is down. */
    @Synchronized
    fun release(port: Int) {
        inUse.remove(port)
    }
}
