package com.aral.vpn.core

import android.util.Base64
import org.json.JSONObject
import java.net.URLDecoder
import java.util.UUID

/**
 * Unified proxy profile model produced by [ConfigParser].
 *
 * `source`:
 *  - "sub"    -> from a user-owned subscription URL (user may see own links).
 *  - "manual" -> individually added by the user (user may see own links).
 *
 * `groupName` is the subscription display name for "sub" profiles, used by
 * the Servers screen to group configs under their subscription.
 */
data class ProxyProfile(
    val id: String,
    val name: String,
    val protocol: String,          // vmess, vless, trojan, ss, hysteria2, tuic, juicity, socks, http
    val address: String,
    val port: Int,
    val uuid: String = "",         // vless/vmess/tuic uuid or socks/http user
    val password: String = "",     // trojan/ss/hysteria2 password
    val security: String = "",     // vless encryption / ss method / vmess scy
    val network: String = "tcp",   // tcp, ws, grpc, httpupgrade, http(h2), udp(raw)
    val headerType: String = "",   // e.g. "http" tcp obfs, hysteria2 obfs type
    val host: String = "",
    val path: String = "",
    val sni: String = "",
    val alpn: String = "",
    val fingerprint: String = "",
    val allowInsecure: Boolean = false,
    val serviceName: String = "",
    val flow: String = "",
    val tls: String = "none",      // none | tls | reality
    val pbk: String = "",          // reality public key
    val sid: String = "",          // reality short id
    val spiderX: String = "",
    val alterId: Int = 0,          // vmess only
    val source: String = "manual",
    val groupName: String = "",
    val rawLink: String? = null
)

object ConfigParser {

    /** Parse a single share link into a [ProxyProfile], or null if unsupported/invalid. */
    fun parseShareLink(link: String, source: String): ProxyProfile? {
        val trimmed = link.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) return null
        val scheme = trimmed.substringBefore("://", "").lowercase()
        return try {
            when (scheme) {
                "vmess" -> parseVmess(trimmed, source)
                "vless" -> parseVlessLike(trimmed, "vless", source)
                "trojan" -> parseVlessLike(trimmed, "trojan", source)
                "ss" -> parseShadowsocks(trimmed, source)
                "hysteria2", "hy2" -> parseHysteria2(trimmed, source)
                "tuic" -> parseTuic(trimmed, "tuic", source)
                "juicity" -> parseTuic(trimmed, "juicity", source)
                "socks", "socks5", "socks4" -> parseSocksHttp(trimmed, "socks", source)
                "http", "https" -> parseSocksHttp(trimmed, "http", source)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Tolerant base64 decoder (std/url-safe, missing padding). Returns null on failure. */
    fun b64Decode(data: String): String? {
        val cleaned = data.trim().replace("\n", "").replace("\r", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        val variants = linkedSetOf(
            cleaned,
            cleaned.replace('-', '+').replace('_', '/'),
            cleaned.replace('+', '-').replace('/', '_')
        )
        for (variant in variants) {
            val padded = variant + "=".repeat((4 - (variant.length % 4)) % 4)
            try {
                return String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
            } catch (_: Exception) {
                // try next variant
            }
        }
        return null
    }

    // ---------------------------------------------------------------- vmess

    private fun parseVmess(link: String, source: String): ProxyProfile? {
        val payload = b64Decode(link.substringAfter("://")) ?: return null
        val json = JSONObject(payload)
        val address = json.optString("add", "")
        val port = (json.opt("port") as? Number)?.toInt()
            ?: json.optString("port").toIntOrNull()
            ?: return null
        if (address.isEmpty()) return null
        val net = json.optString("net", "tcp").lowercase()
        val tlsFlag = json.optString("tls", "").lowercase()
        return ProxyProfile(
            id = newId(),
            name = json.optString("ps", "").ifEmpty { "VMess" },
            protocol = "vmess",
            address = address,
            port = port,
            uuid = json.optString("id", ""),
            security = json.optString("scy", "auto").ifEmpty { "auto" },
            network = if (net == "h2") "http" else net,
            headerType = json.optString("type", ""),
            host = json.optString("host", ""),
            path = json.optString("path", ""),
            sni = json.optString("sni", ""),
            alpn = json.optString("alpn", ""),
            fingerprint = json.optString("fp", ""),
            serviceName = if (net == "grpc") json.optString("path", "") else "",
            tls = if (tlsFlag == "tls") "tls" else "none",
            alterId = (json.opt("aid") as? Number)?.toInt()
                ?: json.optString("aid", "0").toIntOrNull() ?: 0,
            source = source,
            rawLink = link
        )
    }

    // ---------------------------------------------------------- vless/trojan

    private fun parseVlessLike(link: String, protocol: String, source: String): ProxyProfile? {
        val parsed = splitUri(link)
        if (parsed.host.isEmpty()) return null
        val p = parsed.params
        val security = (p["security"] ?: "").lowercase()
        val network = (p["type"] ?: "tcp").lowercase().let { if (it == "h2") "http" else it }
        return ProxyProfile(
            id = newId(),
            name = parsed.fragment.ifEmpty { "$protocol-${parsed.host}" },
            protocol = protocol,
            address = parsed.host,
            port = parsed.port,
            uuid = if (protocol == "vless") parsed.userInfo else "",
            password = if (protocol == "trojan") parsed.userInfo else "",
            // VLESS encryption is always "none" in Xray; a missing field used to
            // fall back to "auto", which the core rejects on connect.
            security = p["encryption"] ?: if (protocol == "vless") "none" else "",
            network = network,
            headerType = p["headertype"] ?: "",
            host = p["host"] ?: "",
            path = p["path"] ?: "",
            sni = p["sni"] ?: p["host"] ?: "",
            alpn = p["alpn"] ?: "",
            fingerprint = p["fp"] ?: "",
            allowInsecure = (p["allowinsecure"] ?: p["insecure"] ?: "0") in listOf("1", "true"),
            serviceName = p["servicename"] ?: "",
            flow = p["flow"] ?: "",
            tls = when (security) {
                "tls" -> "tls"
                "reality" -> "reality"
                else -> "none"
            },
            pbk = p["pbk"] ?: "",
            sid = p["sid"] ?: "",
            spiderX = p["spx"] ?: p["spiderx"] ?: "",
            source = source,
            rawLink = link
        )
    }

    // ------------------------------------------------------------------ ss

    private fun parseShadowsocks(link: String, source: String): ProxyProfile? {
        val body = link.substringAfter("ss://")
        val fragment = if (body.contains('#')) urlDecode(body.substringAfter('#')) else "SS"
        val main = body.substringBefore('#').substringBefore('?')
        val creds: Pair<String, String>
        val hostPort: String
        if (main.contains('@')) {
            // SIP002: ss://base64(method:pass)@host:port   (or plain method:pass)
            creds = decodeSsUserInfo(main.substringBefore('@')) ?: return null
            hostPort = main.substringAfter('@').substringBefore('/')
        } else {
            // Full base64: ss://base64(method:pass@host:port)
            val decoded = b64Decode(main.substringBefore('/')) ?: return null
            val at = decoded.indexOf('@')
            if (at <= 0) return null
            creds = decodeSsUserInfo(decoded.substring(0, at)) ?: return null
            hostPort = decoded.substring(at + 1)
        }
        val (host, port) = parseHostPort(hostPort)
        if (host.isEmpty()) return null
        return ProxyProfile(
            id = newId(),
            name = fragment,
            protocol = "ss",
            address = host,
            port = port,
            security = creds.first,   // method
            password = creds.second,
            network = "tcp",
            source = source,
            rawLink = link
        )
    }

    private fun decodeSsUserInfo(userInfo: String): Pair<String, String>? {
        val decoded = b64Decode(userInfo)
        val raw = if (decoded != null && decoded.contains(':')) decoded else userInfo
        val idx = raw.indexOf(':')
        if (idx <= 0) return null
        return raw.substring(0, idx) to raw.substring(idx + 1)
    }

    // ------------------------------------------------------------ hysteria2

    private fun parseHysteria2(link: String, source: String): ProxyProfile? {
        val parsed = splitUri(link)
        if (parsed.host.isEmpty()) return null
        val p = parsed.params
        return ProxyProfile(
            id = newId(),
            name = parsed.fragment.ifEmpty { "Hysteria2-${parsed.host}" },
            protocol = "hysteria2",
            address = parsed.host,
            port = parsed.port,
            password = parsed.userInfo,
            network = "udp",
            headerType = p["obfs"] ?: "",
            path = p["obfs-password"] ?: "",   // obfs password stored in path for transport
            sni = p["sni"] ?: "",
            allowInsecure = (p["insecure"] ?: "0") == "1",
            tls = "tls",
            source = source,
            rawLink = link
        )
    }

    // --------------------------------------------------------- tuic/juicity

    private fun parseTuic(link: String, protocol: String, source: String): ProxyProfile? {
        val parsed = splitUri(link)
        if (parsed.host.isEmpty()) return null
        val p = parsed.params
        val uuid: String
        val pass: String
        if (protocol == "tuic") {
            uuid = parsed.userInfo.substringBefore(':')
            pass = parsed.userInfo.substringAfter(':', "")
        } else {
            uuid = p["uuid"] ?: ""
            pass = parsed.userInfo
        }
        return ProxyProfile(
            id = newId(),
            name = parsed.fragment.ifEmpty { "$protocol-${parsed.host}" },
            protocol = protocol,
            address = parsed.host,
            port = parsed.port,
            uuid = uuid,
            password = pass,
            network = "udp",
            sni = p["sni"] ?: "",
            alpn = p["alpn"] ?: "",
            allowInsecure = (p["allow_insecure"] ?: p["allowinsecure"] ?: p["insecure"] ?: "0") == "1",
            tls = "tls",
            source = source,
            rawLink = link
        )
    }

    // ------------------------------------------------------------ socks/http

    private fun parseSocksHttp(link: String, protocol: String, source: String): ProxyProfile? {
        val parsed = splitUri(link)
        if (parsed.host.isEmpty()) return null
        return ProxyProfile(
            id = newId(),
            name = parsed.fragment.ifEmpty { "$protocol-${parsed.host}" },
            protocol = protocol,
            address = parsed.host,
            port = parsed.port,
            uuid = parsed.userInfo.substringBefore(':'),
            password = parsed.userInfo.substringAfter(':', ""),
            network = "tcp",
            source = source,
            rawLink = link
        )
    }

    // ------------------------------------------------------------ share links

    /**
     * Rebuilds a v2rayNG-compatible share link from a stored profile, so QR
     * export and "download subscription file" also work for configs imported
     * from a panel (where the raw link was never stored).
     */
    fun toShareLink(p: ProxyProfile): String? {
        val host = p.address
        if (host.isBlank() || p.port !in 1..65535) return null
        return try {
            val name = enc(p.name.ifEmpty { p.address })
            when (p.protocol.lowercase()) {
                "vmess" -> buildVmessLink(p)
                "vless", "trojan" -> buildStandardLink(p, name)
                "ss" -> buildSsLink(p, name)
                "hysteria2", "hy2" -> buildHysteriaLink(p, name)
                "tuic", "juicity" -> buildTuicLink(p, name)
                "socks", "http" -> buildSocksLink(p, name)
                else -> p.rawLink
            }
        } catch (_: Throwable) {
            p.rawLink
        }
    }

    private fun enc(s: String): String =
        try { java.net.URLEncoder.encode(s, "UTF-8") } catch (_: Exception) { s }

    private fun queryOf(params: List<Pair<String, String?>>): String =
        params.mapNotNull { (k, v) -> v?.takeIf { it.isNotEmpty() }?.let { "$k=${enc(it)}" } }
            .joinToString("&")

    private fun buildStandardLink(p: ProxyProfile, name: String): String {
        val scheme = p.protocol.lowercase()
        val user = if (scheme == "vless") p.uuid else p.password
        val params = mutableListOf<Pair<String, String?>>()
        params += "type" to p.network.ifEmpty { "tcp" }
        params += "security" to when (p.tls.lowercase()) {
            "tls" -> "tls"
            "reality" -> "reality"
            else -> "none"
        }
        if (p.headerType.isNotEmpty()) params += "headerType" to p.headerType
        if (p.host.isNotEmpty()) params += "host" to p.host
        if (p.path.isNotEmpty()) params += "path" to p.path
        if (p.serviceName.isNotEmpty()) params += "serviceName" to p.serviceName
        if (p.sni.isNotEmpty()) params += "sni" to p.sni
        if (p.alpn.isNotEmpty()) params += "alpn" to p.alpn
        if (p.fingerprint.isNotEmpty()) params += "fp" to p.fingerprint
        if (p.flow.isNotEmpty()) params += "flow" to p.flow
        if (p.allowInsecure) params += "allowInsecure" to "1"
        if (scheme == "vless" && p.security.isNotEmpty()) params += "encryption" to p.security
        if (p.tls.equals("reality", ignoreCase = true)) {
            if (p.pbk.isNotEmpty()) params += "pbk" to p.pbk
            if (p.sid.isNotEmpty()) params += "sid" to p.sid
            if (p.spiderX.isNotEmpty()) params += "spx" to p.spiderX
        }
        return "$scheme://${enc(user)}@${p.address}:${p.port}?${queryOf(params)}#$name"
    }

    private fun buildVmessLink(p: ProxyProfile): String {
        val json = JSONObject()
            .put("v", "2")
            .put("ps", p.name)
            .put("add", p.address)
            .put("port", p.port.toString())
            .put("id", p.uuid)
            .put("aid", p.alterId.toString())
            .put("scy", p.security.ifEmpty { "auto" })
            .put("net", p.network.ifEmpty { "tcp" })
            .put("type", p.headerType.ifEmpty { "none" })
            .put("host", p.host)
            .put("path", p.path)
            .put("tls", if (p.tls.equals("tls", true)) "tls" else "")
            .put("sni", p.sni)
            .put("alpn", p.alpn)
            .put("fp", p.fingerprint)
        val encoded = Base64.encodeToString(
            json.toString().toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        return "vmess://$encoded"
    }

    private fun buildSsLink(p: ProxyProfile, name: String): String {
        val userInfo = Base64.encodeToString(
            "${p.security}:${p.password}".toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP or Base64.URL_SAFE
        )
        return "ss://$userInfo@${p.address}:${p.port}#$name"
    }

    private fun buildHysteriaLink(p: ProxyProfile, name: String): String {
        val params = mutableListOf<Pair<String, String?>>()
        if (p.sni.isNotEmpty()) params += "sni" to p.sni
        if (p.allowInsecure) params += "insecure" to "1"
        if (p.headerType.isNotEmpty()) params += "obfs" to p.headerType
        if (p.path.isNotEmpty() && p.headerType.isNotEmpty()) params += "obfs-password" to p.path
        val q = queryOf(params)
        val suffix = if (q.isEmpty()) "" else "?$q"
        return "hysteria2://${enc(p.password)}@${p.address}:${p.port}$suffix#$name"
    }

    private fun buildTuicLink(p: ProxyProfile, name: String): String {
        val params = mutableListOf<Pair<String, String?>>()
        if (p.sni.isNotEmpty()) params += "sni" to p.sni
        if (p.alpn.isNotEmpty()) params += "alpn" to p.alpn
        if (p.allowInsecure) params += "allow_insecure" to "1"
        val q = queryOf(params)
        val suffix = if (q.isEmpty()) "" else "?$q"
        val scheme = p.protocol.lowercase()
        return if (scheme == "tuic") {
            "tuic://${enc(p.uuid)}:${enc(p.password)}@${p.address}:${p.port}$suffix#$name"
        } else {
            "juicity://${enc(p.password)}@${p.address}:${p.port}$suffix&uuid=${enc(p.uuid)}#$name"
        }
    }

    private fun buildSocksLink(p: ProxyProfile, name: String): String {
        val scheme = p.protocol.lowercase()
        val user = p.uuid
        return if (user.isNotEmpty()) {
            val creds = Base64.encodeToString(
                "$user:${p.password}".toByteArray(Charsets.UTF_8),
                Base64.NO_WRAP
            )
            "$scheme://$creds@${p.address}:${p.port}#$name"
        } else {
            "$scheme://${p.address}:${p.port}#$name"
        }
    }

    // ---------------------------------------------------------------- utils

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "")

    private fun urlDecode(s: String): String =
        try { URLDecoder.decode(s, "UTF-8") } catch (_: Exception) { s }

    private data class ParsedUri(
        val fragment: String,
        val params: Map<String, String>,
        val userInfo: String,
        val host: String,
        val port: Int,
        val path: String
    )

    /** Manual URI splitter — tolerant of unencoded characters that break java.net.URI. */
    private fun splitUri(link: String): ParsedUri {
        val body = link.substringAfter("://")
        val fragment = if (body.contains('#')) urlDecode(body.substringAfter('#')) else ""
        val mainAll = body.substringBefore('#')
        val queryRaw = if (mainAll.contains('?')) mainAll.substringAfter('?') else ""
        val params = HashMap<String, String>()
        if (queryRaw.isNotEmpty()) {
            queryRaw.split('&').forEach { pair ->
                val k = urlDecode(pair.substringBefore('='))
                val v = urlDecode(pair.substringAfter('=', ""))
                if (k.isNotEmpty()) params[k.lowercase()] = v
            }
        }
        val main = mainAll.substringBefore('?')
        val authority = main.substringBefore('/')
        val path = if (main.contains('/')) "/" + main.substringAfter('/') else ""
        val userInfo = if (authority.contains('@')) authority.substringBefore('@') else ""
        val hostPort = if (authority.contains('@')) authority.substringAfter('@') else authority
        val (host, port) = parseHostPort(hostPort)
        return ParsedUri(fragment, params, userInfo, host, port, path)
    }

    private fun parseHostPort(hp: String): Pair<String, Int> {
        if (hp.startsWith("[")) {
            val end = hp.indexOf(']')
            if (end > 0) {
                val host = hp.substring(1, end)
                val rest = hp.substring(end + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: 443 else 443
                return host to port
            }
        }
        val idx = hp.lastIndexOf(':')
        return if (idx > 0) {
            hp.substring(0, idx) to (hp.substring(idx + 1).toIntOrNull() ?: 443)
        } else {
            hp to 443
        }
    }
}

// ------------------------------------------------------- storage JSON helpers

/** Serialize to JSON for persistence (SharedPreferences). */
fun ProxyProfile.toStorageJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("protocol", protocol)
    put("address", address)
    put("port", port)
    put("uuid", uuid)
    put("password", password)
    put("security", security)
    put("network", network)
    put("headerType", headerType)
    put("host", host)
    put("path", path)
    put("sni", sni)
    put("alpn", alpn)
    put("fingerprint", fingerprint)
    put("allowInsecure", allowInsecure)
    put("serviceName", serviceName)
    put("flow", flow)
    put("tls", tls)
    put("pbk", pbk)
    put("sid", sid)
    put("spiderX", spiderX)
    put("alterId", alterId)
    put("source", source)
    put("group", groupName)
    if (rawLink != null) put("rawLink", rawLink)
}

/** Deserialize from persisted JSON. */
fun proxyProfileFromJson(o: JSONObject): ProxyProfile = ProxyProfile(
    id = o.optString("id"),
    name = o.optString("name"),
    protocol = o.optString("protocol", "vless"),
    address = o.optString("address"),
    port = o.optInt("port", 443),
    uuid = o.optString("uuid"),
    password = o.optString("password"),
    security = o.optString("security"),
    network = o.optString("network", "tcp"),
    headerType = o.optString("headerType"),
    host = o.optString("host"),
    path = o.optString("path"),
    sni = o.optString("sni"),
    alpn = o.optString("alpn"),
    fingerprint = o.optString("fingerprint"),
    allowInsecure = o.optBoolean("allowInsecure", false),
    serviceName = o.optString("serviceName"),
    flow = o.optString("flow"),
    tls = o.optString("tls", "none"),
    pbk = o.optString("pbk"),
    sid = o.optString("sid"),
    spiderX = o.optString("spiderX"),
    alterId = o.optInt("alterId", 0),
    source = o.optString("source", "manual"),
    groupName = o.optString("group"),
    rawLink = if (o.has("rawLink")) o.optString("rawLink") else null
)
