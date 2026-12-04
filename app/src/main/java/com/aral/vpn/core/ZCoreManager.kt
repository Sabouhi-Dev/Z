package com.aral.vpn.core

import android.content.Context
import android.util.Log
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ============================================================================
 *  Z CORE MANAGER — libv2ray (in-process Xray core), v2rayNG-style
 * ============================================================================
 *  The whole stack runs inside the app process:
 *
 *      VpnService TUN fd ──► Xray-core `tun` inbound (gVisor netstack)
 *                               └─► routing ──► proxy outbound
 *
 *  This is the exact architecture of v2rayNG 2.3.x:
 *    - Seq.setContext + Libv2ray.initCoreEnv(assetPath, deviceId) once
 *    - Libv2ray.newCoreController(handler).startLoop(configJson, tunFd)
 *    - stopLoop / queryAllOutboundTrafficStats / measureOutboundDelay
 *
 *  Loop prevention relies on addDisallowedApplication(own package) — the same
 *  mechanism v2rayNG uses, so the core's own sockets bypass the VPN.
 */
object ZCoreManager {

    private const val TAG = "ZCore"

    /** Ping sentinel values shared with the UI (was TcpingService). */
    const val PING_TESTING = -2
    const val PING_FAIL = -1

    /**
     * Multi-site real-ping targets (tested through the node, exactly like
     * v2rayNG's real delay but against several well-known endpoints).
     */
    val PING_SITES: List<Pair<String, String>> = listOf(
        "Google" to "https://www.gstatic.com/generate_204",
        "Cloudflare" to "https://www.cloudflare.com/cdn-cgi/trace",
        "YouTube" to "https://www.youtube.com/generate_204",
        "Gemini" to "https://gemini.google.com/",
        "Apple" to "https://captive.apple.com/hotspot-detect.html",
        "Samsung" to "https://www.samsung.com/"
    )

    private val initialized = AtomicBoolean(false)

    /** In-memory ring buffer shown by the in-app log viewer. */
    private val logBuffer = ArrayDeque<String>()
    private const val LOG_MAX = 200

    @Volatile
    var lastError: String? = null
        private set

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long {
            appendLog("core: started")
            return 0
        }

        override fun shutdown(): Long {
            appendLog("core: stopped")
            return 0
        }

        override fun onEmitStatus(l: Long, s: String?): Long {
            if (!s.isNullOrEmpty()) appendLog("core: ${s.take(300)}")
            return 0
        }
    }

    private val controller: CoreController by lazy { Libv2ray.newCoreController(callback) }

    val isRunning: Boolean
        get() = runCatching { controller.isRunning }.getOrDefault(false)

    fun libVersion(): String = runCatching { Libv2ray.checkVersionX() }.getOrDefault("unknown")

    // ------------------------------------------------------------------ init

    /** One-time core environment init (asset path for geoip/geosite, XUDP key). */
    @Synchronized
    fun initEnv(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        try {
            Seq.setContext(context.applicationContext)
            val assetPath = userAssetPath(context)
            // EXACT v2rayNG derivation (Utils.getDeviceIdForXUDPBaseKey()):
            // ANDROID_ID bytes zero-padded to 32 bytes, then Base64 (URL_SAFE,
            // NO_PADDING). Xray-core's xudp base64-decodes this value and
            // requires exactly 32 bytes — a raw ANDROID_ID (16 chars → 12
            // decoded bytes) crashes the core with "BaseKey must be 32 bytes".
            val androidId = (android.provider.Settings.Secure.getString(
                context.contentResolver, android.provider.Settings.Secure.ANDROID_ID
            ) ?: "z-default-device-key").toByteArray(Charsets.UTF_8)
            val deviceId = android.util.Base64.encodeToString(
                androidId.copyOf(32),
                android.util.Base64.NO_PADDING or android.util.Base64.URL_SAFE
            )
            Libv2ray.initCoreEnv(assetPath, deviceId)
            appendLog("core env ready (${libVersion()})")
        } catch (t: Throwable) {
            initialized.set(false)
            lastError = t.message ?: t.javaClass.simpleName
            appendLog("core env init FAILED: $lastError")
            Log.e(TAG, "initCoreEnv failed", t)
        }
    }

    private fun userAssetPath(context: Context): String {
        val dir = java.io.File(context.filesDir, "xray-assets")
        if (!dir.exists()) dir.mkdirs()
        // Copy geo databases from APK assets once (v2rayNG SettingsManager.initAssets).
        listOf("geoip.dat", "geosite.dat").forEach { name ->
            val dst = java.io.File(dir, name)
            if (!dst.exists() || dst.length() == 0L) {
                runCatching {
                    context.assets.open(name).use { input ->
                        dst.outputStream().use { input.copyTo(it) }
                    }
                }
            }
        }
        return dir.absolutePath
    }

    // ------------------------------------------------------------- lifecycle

    /** Starts the core with the VPN TUN fd (0 = no TUN, used for delay tests). */
    @Synchronized
    fun startCoreLoop(profile: ProxyProfile, settings: AppSettings, tunFd: Int): Boolean {
        if (isRunning) {
            appendLog("core already running")
            return true
        }
        lastError = null
        val config = try {
            if (tunFd != 0) {
                ZConfigManager.buildVpnConfig(profile, settings)
            } else {
                ZConfigManager.buildSpeedtestConfig(profile, settings, settings.socksPort)
            }
        } catch (t: Throwable) {
            lastError = "config: ${t.message}"
            appendLog("config build FAILED: $lastError")
            return false
        }
        return try {
            controller.startLoop(config, tunFd)
            if (!isRunning) {
                lastError = "core failed to start"
                appendLog("core start FAILED: $lastError")
                return false
            }
            appendLog("core running: ${profile.name}")
            true
        } catch (t: Throwable) {
            lastError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            appendLog("core start FAILED: $lastError")
            Log.e(TAG, "startLoop failed", t)
            false
        }
    }

    @Synchronized
    fun stopCoreLoop() {
        try {
            if (isRunning) controller.stopLoop()
        } catch (t: Throwable) {
            appendLog("core stop error: ${t.message}")
        }
    }

    // ----------------------------------------------------------------- stats

    /**
     * One call returns and resets all outbound counters.
     * Go format: "tag,direction,value;tag,direction,value;..." (v2rayNG).
     *
     * The direction names come from Xray's stat names and are "uplink" /
     * "downlink" (older builds used "up" / "down"), so match both. This is
     * what the home screen and the notification display as ↓ / ↑ speed.
     */
    fun queryTraffic(): Pair<Long, Long> {
        if (!isRunning) return 0L to 0L
        return try {
            var up = 0L
            var down = 0L
            controller.queryAllOutboundTrafficStats().split(';').forEach { entry ->
                if (entry.isBlank()) return@forEach
                val parts = entry.split(',', limit = 3)
                if (parts.size != 3) return@forEach
                val tag = parts[0].trim()
                val direction = parts[1].trim().lowercase()
                val value = parts[2].trim().toLongOrNull() ?: return@forEach
                if (value <= 0L) return@forEach
                // Direct/blocked traffic is not tunnel traffic.
                if (tag == "direct" || tag == "block" || tag == "blocked") return@forEach
                when (direction) {
                    "up", "uplink" -> up += value
                    "down", "downlink" -> down += value
                }
            }
            up to down
        } catch (t: Throwable) {
            0L to 0L
        }
    }

    // ------------------------------------------------------------ real delay

    /**
     * Real ping through the node itself (v2rayNG measureOutboundDelay):
     * builds a minimal config and asks the core to time an HTTP request.
     */
    fun measureDelay(profile: ProxyProfile, settings: AppSettings, testUrl: String): Long {
        val url = testUrl.ifBlank { "https://www.gstatic.com/generate_204" }
        // The SOCKS port is reserved for the whole test: two parallel tests must
        // never be handed the same loopback port, or the later one dies with
        // "address already in use" — that was why long lists failed near the end.
        val port = LocalPortPool.acquire()
        try {
            // Three attempts with growing backoff: a node that is fine but had a
            // cold handshake or a torn-down previous instance still gets a fair
            // second chance instead of being reported as dead.
            repeat(3) { attempt ->
                val ms = try {
                    val config = ZConfigManager.buildSpeedtestConfig(profile, settings, port)
                    Libv2ray.measureOutboundDelay(config, url)
                } catch (t: Throwable) {
                    appendLog("delay test error (${profile.name}): ${t.message}")
                    -1L
                }
                if (ms > 0) return ms
                if (attempt < 2) runCatching { Thread.sleep(150L + attempt * 350L) }
            }
            return -1L
        } finally {
            LocalPortPool.release(port)
        }
    }

    // ------------------------------------------------------------------- log

    @Synchronized
    fun appendLog(line: String) {
        val ts = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
        logBuffer.addLast("[$ts] $line")
        while (logBuffer.size > LOG_MAX) logBuffer.removeFirst()
        Log.d(TAG, line)
    }

    @Synchronized
    fun logSnapshot(): List<String> = logBuffer.toList()
}
