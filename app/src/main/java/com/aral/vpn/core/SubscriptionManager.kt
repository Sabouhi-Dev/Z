package com.aral.vpn.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class UserSubscription(
    val name: String,
    val url: String,
    val lastSync: Long = 0L,
    val pinned: Boolean = false,
    /** Parsed from the `subscription-userinfo` response header (bytes). */
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    /** Unix time in seconds; 0 = unlimited / unknown. */
    val expire: Long = 0L
) {
    val used: Long get() = upload + download
}

data class SubSyncResult(
    val subscription: UserSubscription,
    val profiles: List<ProxyProfile>,
    val error: String?,
    val usage: UserSubscription? = null
)

/**
 * Fetches a user-owned subscription URL (v2rayNG-compatible):
 *  - Sends UA "v2rayNG/..." so subscription backends return the raw list.
 *  - If the body is not a link list, tries base64 decoding, then splits lines.
 */
object SubscriptionManager {

    /**
     * Built-in "public subscription": a plain-text list of share links kept in
     * the upstream public GitHub repo. It is refreshed like a normal subscription but is
     * not stored in the user's list, so it can never be edited or deleted by
     * accident. The name is the stored group key and stays stable across
     * language changes; the UI localises what it shows.
     */
    const val PUBLIC_SUB_NAME = "ساب عمومی"
    const val PUBLIC_SUB_URL =
        "https://raw.githubusercontent.com/Aral-Dev/Aral-config-free/main/Free%20Config"

    fun isPublicGroup(groupName: String): Boolean = groupName == PUBLIC_SUB_NAME

    /**
     * Re-brands a config name coming from the shared public list.
     *
     * The upstream list is still the Aral-hosted one, but every node it serves
     * has to present itself as Z: the old vendor word is stripped out of the
     * display name and the node is prefixed with the Z mark.
     */
    fun brandPublicName(raw: String): String {
        val stripped = raw
            .replace(Regex("(?i)aral\\s*[-_|/]?\\s*vpn"), "Z")
            .replace(Regex("(?i)\\baral\\b"), "Z")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .trim('-', '_', '|', '/')
            .trim()
        val safe = stripped.ifBlank { "Z" }
        return if (safe.startsWith("Z")) safe else "Z $safe"
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(name: String, url: String, source: String = "sub"): SubSyncResult =
        withContext(Dispatchers.IO) {
            val sub = UserSubscription(name, url, System.currentTimeMillis())
            if (url.isBlank() || !url.startsWith("http")) {
                return@withContext SubSyncResult(sub, emptyList(), "آدرس سابسکریپشن نامعتبر است")
            }
            try {
                val request = Request.Builder()
                    .url(url.trim())
                    .header("User-Agent", "v2rayNG/1.8.23")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext SubSyncResult(
                            sub, emptyList(), "خطای سرور: HTTP ${response.code}"
                        )
                    }
                    // Traffic / expiry published by the subscription panel.
                    val usage = parseUserInfo(
                        response.header("subscription-userinfo"), sub
                    )
                    val body = response.body?.string()
                    if (body.isNullOrBlank()) {
                        return@withContext SubSyncResult(sub, emptyList(), "پاسخ خالی از سرور")
                    }
                    val text = decodeIfNeeded(body)
                    val isPublic = isPublicGroup(name)
                    val profiles = text.lines().mapNotNull { line ->
                        val parsed = ConfigParser.parseShareLink(line, source) ?: return@mapNotNull null
                        parsed.copy(
                            groupName = name,
                            name = if (isPublic) brandPublicName(parsed.name) else parsed.name
                        )
                    }
                    if (profiles.isEmpty()) {
                        SubSyncResult(sub, emptyList(), "هیچ کانفیگ معتبری در پاسخ نبود", usage)
                    } else {
                        SubSyncResult(sub, profiles, null, usage)
                    }
                }
            } catch (e: Exception) {
                SubSyncResult(sub, emptyList(), e.message ?: "خطای شبکه")
            }
        }

    /**
     * Parses `upload=1; download=2; total=3; expire=1700000000` (v2rayNG /
     * Marzban / x-ui convention). Returns null when the header is absent.
     */
    fun parseUserInfo(header: String?, base: UserSubscription): UserSubscription? {
        if (header.isNullOrBlank()) return null
        var up = 0L
        var down = 0L
        var total = 0L
        var expire = 0L
        var found = false
        header.split(';', ',').forEach { part ->
            val key = part.substringBefore('=').trim().lowercase()
            val value = part.substringAfter('=', "").trim().toLongOrNull() ?: return@forEach
            when (key) {
                "upload" -> { up = value; found = true }
                "download" -> { down = value; found = true }
                "total" -> { total = value; found = true }
                "expire" -> { expire = value; found = true }
            }
        }
        if (!found) return null
        return base.copy(upload = up, download = down, total = total, expire = expire)
    }

    /** If the payload looks like base64 (no "://"), decode it. */
    fun decodeIfNeeded(body: String): String {
        val trimmed = body.trim()
        return if (!trimmed.contains("://") && trimmed.length > 16) {
            ConfigParser.b64Decode(trimmed) ?: body
        } else {
            body
        }
    }
}
