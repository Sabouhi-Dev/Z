package com.aral.vpn.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * ============================================================================
 *  Z CONFIG MANAGER — ported from v2rayNG CoreConfigManager / CoreOutboundBuilder
 * ============================================================================
 *  Builds the full Xray-core runtime configuration consumed by libv2ray's
 *  CoreController.startLoop(config, tunFd). The shape matches v2rayNG 2.3.x:
 *
 *  - stats + policy level 8 (traffic counters used by the notification)
 *  - inbounds: local SOCKS5 (loopback) + the in-process `tun` inbound —
 *    Xray-core runs its own gVisor netstack on the VPN fd (env xray.tun.fd)
 *  - outbounds: proxy (simplified flat settings) + direct (freedom with
 *    happyEyeballs) + block (blackhole) + dns-out
 *  - dns: remote resolver through the proxy (tag dns-module), with the same
 *    hardcoded hosts fixes for Android Private DNS as v2rayNG
 *  - routing: port 53 from the tun inbound hijacked to dns-out, DNS module
 *    routed via proxy, domainStrategy AsIs
 */
object ZConfigManager {

    const val TUN_MTU = 1500
    private const val LEVEL = 8
    private const val TAG_PROXY = "proxy"
    private const val TAG_DIRECT = "direct"
    private const val TAG_BLOCK = "block"
    private const val TAG_DNS_OUT = "dns-out"
    private const val TAG_DNS = "dns-module"

    /** Same hard-coded hosts fixes v2rayNG ships for Android Private DNS. */
    private val DNS_HOST_FIXES = mapOf(
        "dns.google" to listOf("8.8.8.8", "8.8.4.4"),
        "cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1"),
        "one.one.one.one" to listOf("1.1.1.1", "1.0.0.1"),
        "dns.quad9.net" to listOf("9.9.9.9", "149.112.112.112"),
        "dns.sb" to listOf("185.222.222.222"),
        "dns.adguard.com" to listOf("94.140.14.14", "94.140.15.15"),
        "firefox.dns.nextdns.io" to listOf("45.90.28.0"),
        "chrome.dns.nextdns.io" to listOf("45.90.30.0")
    )

    /** Minimum routed list (bypass LAN), identical to v2rayNG ROUTED_IP_LIST. */
    val ROUTED_IP_LIST = listOf(
        "0.0.0.0/5", "8.0.0.0/7", "11.0.0.0/8", "12.0.0.0/6", "16.0.0.0/4",
        "32.0.0.0/3", "64.0.0.0/2", "128.0.0.0/3", "160.0.0.0/5", "168.0.0.0/6",
        "172.0.0.0/12", "172.32.0.0/11", "172.64.0.0/10", "172.128.0.0/9",
        "173.0.0.0/8", "174.0.0.0/7", "176.0.0.0/4", "192.0.0.0/9", "192.128.0.0/11",
        "192.160.0.0/13", "192.169.0.0/16", "192.170.0.0/15", "192.172.0.0/14",
        "192.176.0.0/12", "192.192.0.0/10", "193.0.0.0/8", "194.0.0.0/7", "196.0.0.0/6",
        "200.0.0.0/5", "208.0.0.0/4"
    )

    fun isProtocolSupported(profile: ProxyProfile): Boolean =
        profile.protocol.lowercase() in setOf("vless", "vmess", "trojan", "ss", "socks", "http")

    // ------------------------------------------------------------------ full

    /** Full runtime config with the `tun` inbound for VPN mode. */
    fun buildVpnConfig(profile: ProxyProfile, settings: AppSettings): String {
        val root = baseTemplate()
        configureInbounds(root, withTun = true, socksPort = settings.socksPort)
        configureDnsAndRouting(root, settings)
        root.put("outbounds", buildOutbounds(profile))
        return root.toString()
    }

    /**
     * Minimal config for real-delay tests (no tun/dns/stats — like v2rayNG
     * speedtest), bound to a port the caller already owns. Delay tests reserve
     * their port through [LocalPortPool] and keep it for the whole test, so a
     * parallel test can never be handed the same number.
     */
    fun buildSpeedtestConfig(
        profile: ProxyProfile,
        settings: AppSettings,
        socksPort: Int
    ): String {
        val root = baseTemplate()
        // Every delay test starts its own temporary Xray instance. They MUST NOT
        // share the app's SOCKS port: with a fixed port the second parallel test
        // fails to bind ("address already in use") and the whole batch errors out.
        configureInbounds(root, withTun = false, socksPort = socksPort)
        val outbounds = buildOutbounds(profile)
        for (i in 0 until outbounds.length()) outbounds.getJSONObject(i).remove("mux")
        root.put("outbounds", outbounds)
        root.put("dns", JSONObject().put("servers", JSONArray().put(settings.remoteDns)))
        return root.toString()
    }

    // -------------------------------------------------------------- template

    private fun baseTemplate(): JSONObject {
        val root = JSONObject()

        root.put("log", JSONObject().put("loglevel", "warning"))

        root.put("stats", JSONObject())

        val level8 = JSONObject()
            .put("handshake", 4)
            .put("connIdle", 300)
            .put("uplinkOnly", 1)
            .put("downlinkOnly", 1)
        val policy = JSONObject()
            .put("levels", JSONObject().put(LEVEL.toString(), level8))
            .put(
                "system",
                JSONObject()
                    .put("statsOutboundUplink", true)
                    .put("statsOutboundDownlink", true)
            )
        root.put("policy", policy)

        root.put("inbounds", JSONArray())
        root.put("outbounds", JSONArray())
        root.put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", JSONArray()))
        root.put("dns", JSONObject().put("hosts", JSONObject()).put("servers", JSONArray()))
        return root
    }

    /** A loopback port that is free right now, for one delay-test instance. */
    private fun freePort(fallback: Int): Int = runCatching {
        java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use {
            it.localPort
        }
    }.getOrDefault(fallback)

    private fun configureInbounds(
        root: JSONObject,
        withTun: Boolean,
        socksPort: Int
    ) {
        val inbounds = JSONArray()

        val sniffing = JSONObject()
            .put("enabled", true)
            .put("destOverride", JSONArray().put("http").put("tls").put("quic"))
            .put("routeOnly", false)

        val socks = JSONObject()
            .put("tag", "socks-in")
            .put("listen", "127.0.0.1")
            .put("port", socksPort)
            .put("protocol", "socks")
            .put(
                "settings",
                JSONObject().put("auth", "noauth").put("udp", true).put("userLevel", LEVEL)
            )
            .put("sniffing", sniffing)
        inbounds.put(socks)

        if (withTun) {
            val tun = JSONObject()
                .put("tag", "tun-in")
                .put("protocol", "tun")
                .put(
                    "settings",
                    JSONObject().put("name", "z0").put("MTU", TUN_MTU).put("userLevel", LEVEL)
                )
                .put("sniffing", sniffing)
            inbounds.put(tun)
        }

        root.put("inbounds", inbounds)
    }

    private fun configureDnsAndRouting(root: JSONObject, settings: AppSettings) {
        // DNS — remote resolver, queries ride the proxy (inboundTag dns-module).
        val hosts = JSONObject()
        DNS_HOST_FIXES.forEach { (domain, ips) ->
            hosts.put(domain, JSONArray().apply { ips.forEach { put(it) } })
        }
        val dns = JSONObject()
            .put("hosts", hosts)
            .put("servers", JSONArray().put(settings.remoteDns))
            .put("tag", TAG_DNS)
        root.put("dns", dns)

        // Routing.
        val rules = JSONArray()
        // 1) DNS queries coming from the tun inbound -> core DNS module (no leak)
        rules.put(
            JSONObject()
                .put("inboundTag", JSONArray().put("tun-in"))
                .put("port", "53")
                .put("outboundTag", TAG_DNS_OUT)
        )
        // 2) The core's own DNS module queries go through the proxy
        rules.put(
            JSONObject()
                .put("inboundTag", JSONArray().put(TAG_DNS))
                .put("outboundTag", TAG_PROXY)
        )
        root.getJSONObject("routing").put("rules", rules)
    }

    // ------------------------------------------------------------- outbounds

    private fun buildOutbounds(profile: ProxyProfile): JSONArray {
        val outbounds = JSONArray()
        outbounds.put(buildProxyOutbound(profile))
        outbounds.put(
            JSONObject()
                .put("tag", TAG_DIRECT)
                .put("protocol", "freedom")
                .put(
                    "streamSettings",
                    JSONObject().put(
                        "sockopt",
                        JSONObject()
                            .put("domainStrategy", "UseIP")
                            .put(
                                "happyEyeballs",
                                JSONObject().put("tryDelayMs", 250).put("interleave", 2)
                            )
                    )
                )
        )
        outbounds.put(
            JSONObject()
                .put("tag", TAG_BLOCK)
                .put("protocol", "blackhole")
                .put("settings", JSONObject().put("response", JSONObject().put("type", "http")))
        )
        outbounds.put(JSONObject().put("tag", TAG_DNS_OUT).put("protocol", "dns"))
        return outbounds
    }

    /** Simplified flat-settings outbound, exactly like v2rayNG CoreOutboundBuilder. */
    private fun buildProxyOutbound(profile: ProxyProfile): JSONObject {
        val outbound = JSONObject().put("tag", TAG_PROXY).put("mux", JSONObject().put("enabled", false))
        val settings = JSONObject()
        val stream = JSONObject().put("network", profile.network.ifEmpty { "tcp" })

        when (profile.protocol.lowercase()) {
            "vmess" -> {
                outbound.put("protocol", "vmess")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("id", profile.uuid)
                    .put("security", profile.security.ifEmpty { "auto" })
                    .put("level", LEVEL)
            }

            "vless" -> {
                outbound.put("protocol", "vless")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("id", profile.uuid)
                    .put("encryption", profile.security.ifEmpty { "none" })
                    .put("level", LEVEL)
                if (profile.flow.isNotEmpty()) settings.put("flow", profile.flow)
            }

            "trojan" -> {
                outbound.put("protocol", "trojan")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("password", profile.password)
                    .put("level", LEVEL)
                if (profile.flow.isNotEmpty()) settings.put("flow", profile.flow)
            }

            "ss" -> {
                outbound.put("protocol", "shadowsocks")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("password", profile.password)
                    .put("method", profile.security)
                    .put("level", LEVEL)
            }

            "socks" -> {
                outbound.put("protocol", "socks")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("level", LEVEL)
                if (profile.uuid.isNotEmpty()) {
                    settings.put("user", profile.uuid).put("pass", profile.password)
                }
            }

            "http" -> {
                outbound.put("protocol", "http")
                settings
                    .put("address", profile.address)
                    .put("port", profile.port)
                    .put("level", LEVEL)
                if (profile.uuid.isNotEmpty()) {
                    settings.put("user", profile.uuid).put("pass", profile.password)
                }
            }

            else -> {
                // hysteria2 / tuic / juicity are not Xray protocols; the service
                // rejects them with a clear message before reaching this point.
                outbound.put("protocol", "freedom")
            }
        }
        outbound.put("settings", settings)

        if (outbound.optString("protocol") != "freedom") {
            populateTransportSettings(stream, profile)
            populateTlsSettings(stream, profile)
            outbound.put("streamSettings", stream)
        }
        return outbound
    }

    // ------------------------------------------------------- stream settings

    /** Port of v2rayNG populateTransportSettings — returns the transport SNI hint. */
    private fun populateTransportSettings(stream: JSONObject, p: ProxyProfile): String? {
        var sni: String? = null
        val host = p.host
        val path = p.path
        when (stream.optString("network")) {
            "tcp" -> {
                val tcp = JSONObject()
                if (p.headerType == "http") {
                    val headers = JSONObject()
                    if (host.isNotEmpty()) {
                        headers.put("Host", JSONArray().apply {
                            host.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { put(it) }
                        })
                    }
                    headers.put(
                        "User-Agent",
                        JSONArray().put(
                            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
                                "(KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36"
                        )
                    )
                    headers.put("Accept-Encoding", JSONArray().put("gzip, deflate"))
                    headers.put("Connection", JSONArray().put("keep-alive"))
                    headers.put("Pragma", "no-cache")
                    val request = JSONObject()
                        .put("version", "1.1")
                        .put("method", "GET")
                        .put(
                            "path",
                            JSONArray().apply {
                                path.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                                    .ifEmpty { listOf("/") }.forEach { put(it) }
                            }
                        )
                        .put("headers", headers)
                    tcp.put("header", JSONObject().put("type", "http").put("request", request))
                    sni = host.split(",").firstOrNull { it.isNotBlank() }
                } else {
                    tcp.put("header", JSONObject().put("type", "none"))
                    sni = host.ifEmpty { null }
                }
                stream.put("tcpSettings", tcp)
            }

            "ws" -> {
                val ws = JSONObject().put("path", path.ifEmpty { "/" })
                if (host.isNotEmpty()) ws.put("host", host)
                sni = host.ifEmpty { null }
                stream.put("wsSettings", ws)
            }

            "httpupgrade" -> {
                val hu = JSONObject().put("path", path.ifEmpty { "/" })
                if (host.isNotEmpty()) hu.put("host", host)
                sni = host.ifEmpty { null }
                stream.put("httpupgradeSettings", hu)
            }

            "xhttp" -> {
                val xh = JSONObject().put("path", path.ifEmpty { "/" })
                if (host.isNotEmpty()) xh.put("host", host)
                sni = host.ifEmpty { null }
                stream.put("xhttpSettings", xh)
            }

            "h2", "http" -> {
                stream.put("network", "h2")
                val h2 = JSONObject()
                    .put("host", JSONArray().apply {
                        host.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { put(it) }
                    })
                    .put("path", path.ifEmpty { "/" })
                sni = host.split(",").map { it.trim() }.firstOrNull { it.isNotEmpty() }
                stream.put("httpSettings", h2)
            }

            "grpc" -> {
                val grpc = JSONObject()
                    .put("serviceName", p.serviceName.ifEmpty { path })
                    .put("multiMode", p.headerType == "multi")
                    .put("idle_timeout", 60)
                    .put("health_check_timeout", 20)
                if (host.isNotEmpty()) grpc.put("authority", host)
                sni = host.ifEmpty { null }
                stream.put("grpcSettings", grpc)
            }
        }
        return sni
    }

    /** Port of v2rayNG populateTlsSettings (TLS + REALITY, same SNI fallback chain). */
    private fun populateTlsSettings(stream: JSONObject, p: ProxyProfile) {
        val security = when (p.tls.lowercase()) {
            "tls" -> "tls"
            "reality" -> "reality"
            else -> return
        }
        stream.put("security", security)

        val sni = when {
            p.sni.isNotEmpty() -> p.sni
            p.host.isNotEmpty() && isDomain(p.host.substringBefore(",").trim()) ->
                p.host.substringBefore(",").trim()
            isDomain(p.address) -> p.address
            else -> p.host.substringBefore(",").trim().ifEmpty { null }
        }

        val tls = JSONObject()
        if (p.allowInsecure) tls.put("allowInsecure", true)
        if (!sni.isNullOrEmpty()) tls.put("serverName", sni)
        if (p.fingerprint.isNotEmpty()) tls.put("fingerprint", p.fingerprint)
        if (p.alpn.isNotEmpty()) {
            tls.put("alpn", JSONArray().apply {
                p.alpn.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { put(it) }
            })
        }
        if (security == "reality") {
            if (p.pbk.isNotEmpty()) tls.put("publicKey", p.pbk)
            if (p.sid.isNotEmpty()) tls.put("shortId", p.sid)
            tls.put("spiderX", p.spiderX.ifEmpty { "/" })
            // REALITY servers reject clients without a uTLS fingerprint.
            if (p.fingerprint.isEmpty()) tls.put("fingerprint", "chrome")
            stream.put("realitySettings", tls)
        } else {
            stream.put("tlsSettings", tls)
        }
    }

    private fun isDomain(host: String): Boolean =
        host.isNotEmpty() &&
            !host.matches(Regex("(\\d{1,3}\\.){3}\\d{1,3}")) &&
            !host.contains(":") &&
            host.contains(".")
}
