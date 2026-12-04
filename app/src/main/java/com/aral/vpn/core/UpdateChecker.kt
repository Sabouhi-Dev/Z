package com.aral.vpn.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** A published release of the Z repository. */
data class ReleaseInfo(
    val tag: String,
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val pageUrl: String,
    val publishedAt: String?
)

/** Outcome of an update check — every branch is a normal, expected state. */
sealed interface UpdateResult {
    /** The installed build is the newest published one. */
    data object UpToDate : UpdateResult

    /** A newer release exists. */
    data class Available(val release: ReleaseInfo) : UpdateResult

    /** The repository exists but has no published release yet. */
    data object NoReleases : UpdateResult

    /** Network / GitHub failure — never fatal, always explainable. */
    data class Failure(val reason: String) : UpdateResult
}

/**
 * ============================================================================
 *  UPDATE CHANNEL — Sabouhi-Dev/Z releases
 * ============================================================================
 *  Only the public GitHub REST API is used, read-only, no token. The app never
 *  presents a fabricated "up to date": when the repository has no releases yet
 *  it says so, and when GitHub cannot be reached it says that instead.
 */
object UpdateChecker {

    const val OWNER = "Sabouhi-Dev"
    const val REPO = "Z"
    const val RELEASES_PAGE = "https://github.com/$OWNER/$REPO/releases"
    private const val API_LATEST = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    private const val API_LIST = "https://api.github.com/repos/$OWNER/$REPO/releases?per_page=5"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun check(installedVersion: String): UpdateResult = withContext(Dispatchers.IO) {
        val latest = try {
            fetchLatest()
        } catch (e: Throwable) {
            return@withContext UpdateResult.Failure(e.message ?: "network")
        }
        when (latest) {
            null -> UpdateResult.NoReleases
            else -> if (isNewer(latest.version, installedVersion)) {
                UpdateResult.Available(latest)
            } else {
                UpdateResult.UpToDate
            }
        }
    }

    /**
     * Returns the newest release, or null when the repository has none.
     * A 404 on /latest is exactly what an empty release list looks like.
     */
    private fun fetchLatest(): ReleaseInfo? {
        val response = get(API_LATEST)
        if (response.status == 404) {
            // Distinguish "no releases yet" from "repository/network problem".
            val list = get(API_LIST)
            if (list.status == 200 && list.body != null) {
                val array = runCatching { org.json.JSONArray(list.body) }.getOrNull()
                if (array != null && array.length() > 0) {
                    return parse(array.getJSONObject(0))
                }
                return null
            }
            if (list.status == 404) throw IllegalStateException("repository not found")
            throw IllegalStateException("GitHub HTTP ${list.status}")
        }
        if (response.status != 200 || response.body == null) {
            throw IllegalStateException(
                when (response.status) {
                    403 -> "rate limited"
                    0 -> "offline"
                    else -> "GitHub HTTP ${response.status}"
                }
            )
        }
        return parse(JSONObject(response.body))
    }

    private fun parse(json: JSONObject): ReleaseInfo {
        val tag = json.optString("tag_name")
        val assets = json.optJSONArray("assets")
        var apk: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apk = asset.optString("browser_download_url")
                    break
                }
            }
        }
        return ReleaseInfo(
            tag = tag,
            version = tag.removePrefix("v").removePrefix("V").trim(),
            notes = json.optString("body").trim(),
            apkUrl = apk,
            pageUrl = json.optString("html_url", RELEASES_PAGE),
            publishedAt = json.optString("published_at").ifBlank { null }
        )
    }

    private data class Raw(val status: Int, val body: String?)

    private fun get(url: String): Raw = try {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Z-Android")
            .build()
        client.newCall(request).execute().use { Raw(it.code, it.body?.string()) }
    } catch (e: Throwable) {
        Raw(0, null)
    }

    /**
     * True when [candidate] is a strictly newer dotted version than [installed].
     * Numeric comparison per segment, so 1.10 > 1.9 (string compare fails there).
     */
    fun isNewer(candidate: String, installed: String): Boolean {
        val a = numbers(candidate)
        val b = numbers(installed)
        if (a.isEmpty()) return false
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun numbers(version: String): List<Int> =
        version.split('.', '-', '+')
            .mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }
}
