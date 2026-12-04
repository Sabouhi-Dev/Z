package com.aral.vpn.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Where the traffic actually leaves the tunnel.
 *
 * [confirmed] is false when the independent GeoIP providers disagreed or only
 * one of them answered. The UI must present an unconfirmed result as
 * unconfirmed — it never gets painted on the globe as a fact.
 */
data class ExitInfo(
    val ip: String,
    val countryCode: String,
    val countryName: String,
    val city: String?,
    val isp: String?,
    val asn: String?,
    /** Latitude/longitude of the exit, when a provider reported one. */
    val lat: Float? = null,
    val lon: Float? = null,
    val confirmed: Boolean,
    /** True/False when the node label names a country; null when it does not. */
    val matchesNodeLabel: Boolean? = null
) {
    val place: String get() = listOfNotNull(countryName.ifBlank { null }, city?.ifBlank { null })
        .joinToString(", ")
}

/**
 * ============================================================================
 *  EXIT LOCATION — resolved from the public IP *inside* the tunnel
 * ============================================================================
 *  Deliberately independent of the VPN core: it only ever observes. Every call
 *  has a short timeout and swallows its own failures, so a GeoIP outage can
 *  never stall or tear down a working connection.
 *
 *  Two providers are queried in parallel because a single free GeoIP service is
 *  regularly wrong or rate-limited. Agreement between them is what promotes a
 *  result to [ExitInfo.confirmed].
 */
object ExitLocation {

    private val directClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * The app process is deliberately excluded from the TUN (that is how the
     * core reaches the proxy without looping), so a plain HTTP call from here
     * would report the carrier's address, not the tunnel's exit.
     *
     * The core always keeps a loopback SOCKS5 inbound open (the same one
     * v2rayNG uses), so routing the lookup through 127.0.0.1:socksPort makes
     * the request leave through the tunnel — which is exactly the address the
     * user cares about. The hostname is passed unresolved, so DNS is resolved
     * remotely and cannot leak either.
     */
    private fun clientThrough(socksPort: Int?): OkHttpClient =
        if (socksPort != null && socksPort in 1..65535) {
            directClient.newBuilder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", socksPort)))
                .build()
        } else {
            directClient
        }

    /** ISO-3166 alpha-2 → English name, for the providers that omit it. */
    private val COUNTRY_NAMES = mapOf(
        "DE" to "Germany", "NL" to "Netherlands", "FR" to "France", "GB" to "United Kingdom",
        "US" to "United States", "CA" to "Canada", "TR" to "Türkiye", "IR" to "Iran",
        "AE" to "United Arab Emirates", "FI" to "Finland", "SE" to "Sweden", "NO" to "Norway",
        "PL" to "Poland", "RU" to "Russia", "SG" to "Singapore", "JP" to "Japan",
        "KR" to "South Korea", "IN" to "India", "BR" to "Brazil", "AU" to "Australia",
        "IT" to "Italy", "ES" to "Spain", "CH" to "Switzerland", "AT" to "Austria",
        "BE" to "Belgium", "DK" to "Denmark", "IE" to "Ireland", "PT" to "Portugal",
        "CZ" to "Czechia", "RO" to "Romania", "HU" to "Hungary", "UA" to "Ukraine",
        "HK" to "Hong Kong", "TW" to "Taiwan", "MY" to "Malaysia", "TH" to "Thailand",
        "VN" to "Vietnam", "ID" to "Indonesia", "PH" to "Philippines", "CN" to "China",
        "IL" to "Israel", "SA" to "Saudi Arabia", "QA" to "Qatar", "KW" to "Kuwait",
        "OM" to "Oman", "BH" to "Bahrain", "JO" to "Jordan", "LB" to "Lebanon",
        "EG" to "Egypt", "ZA" to "South Africa", "NG" to "Nigeria", "KE" to "Kenya",
        "MX" to "Mexico", "AR" to "Argentina", "CL" to "Chile", "CO" to "Colombia",
        "PE" to "Peru", "NZ" to "New Zealand", "KZ" to "Kazakhstan", "GE" to "Georgia",
        "AM" to "Armenia", "AZ" to "Azerbaijan", "LT" to "Lithuania", "LV" to "Latvia",
        "EE" to "Estonia", "BG" to "Bulgaria", "GR" to "Greece", "HR" to "Croatia",
        "RS" to "Serbia", "SK" to "Slovakia", "SI" to "Slovenia", "IS" to "Iceland",
        "LU" to "Luxembourg", "MD" to "Moldova", "BY" to "Belarus", "CY" to "Cyprus",
        "MT" to "Malta", "PK" to "Pakistan", "BD" to "Bangladesh", "LK" to "Sri Lanka",
        "NP" to "Nepal", "IQ" to "Iraq", "SY" to "Syria", "AF" to "Afghanistan",
        "MA" to "Morocco", "TN" to "Tunisia", "DZ" to "Algeria", "LY" to "Libya",
        "SC" to "Seychelles", "MU" to "Mauritius", "PA" to "Panama", "CR" to "Costa Rica",
        "UY" to "Uruguay", "PY" to "Paraguay", "BO" to "Bolivia", "EC" to "Ecuador",
        "VE" to "Venezuela", "GT" to "Guatemala", "DO" to "Dominican Republic",
        "PR" to "Puerto Rico", "GI" to "Gibraltar", "AL" to "Albania", "MK" to "North Macedonia",
        "BA" to "Bosnia and Herzegovina", "ME" to "Montenegro", "XK" to "Kosovo",
        "MN" to "Mongolia", "KH" to "Cambodia", "LA" to "Laos", "MM" to "Myanmar",
        "BN" to "Brunei", "MV" to "Maldives", "BT" to "Bhutan", "TM" to "Turkmenistan",
        "UZ" to "Uzbekistan", "KG" to "Kyrgyzstan", "TJ" to "Tajikistan"
    )

    /** Country names recognised inside a node's display name. */
    private val LABEL_HINTS: List<Pair<String, String>> = COUNTRY_NAMES.entries
        .map { it.value.lowercase() to it.key }
        .sortedByDescending { it.first.length }

    /**
     * Resolves the exit node. Returns null when every provider failed — the
     * caller simply keeps its previous state; the tunnel is never affected.
     */
    suspend fun resolve(nodeName: String? = null, socksPort: Int? = null): ExitInfo? =
        withContext(Dispatchers.IO) {
        val client = clientThrough(socksPort)
        val primary = runCatching {
            coroutineScope {
                val a = async { ipWhoIs(client) }
                val b = async { ipApiCo(client) }
                a.await() to b.await()
            }
        }.getOrNull() ?: return@withContext null

        val (first, second) = primary
        val chosen = first ?: second ?: return@withContext null
        if (chosen.ip.isBlank()) return@withContext null

        val confirmed = first != null && second != null &&
            first.countryCode.isNotBlank() && second.countryCode.isNotBlank() &&
            first.countryCode.equals(second.countryCode, ignoreCase = true)

        val countryName = chosen.countryName.ifBlank {
            COUNTRY_NAMES[chosen.countryCode.uppercase()] ?: chosen.countryCode
        }
        val city = chosen.city?.takeIf { it.isNotBlank() }

        chosen.copy(
            countryName = countryName,
            city = city,
            confirmed = confirmed,
            matchesNodeLabel = matchLabel(nodeName, chosen.countryCode, countryName)
        )
    }

    /** Compares the node's own name with the detected exit country, if it names one. */
    private fun matchLabel(nodeName: String?, code: String, countryName: String): Boolean? {
        if (nodeName.isNullOrBlank()) return null
        val haystack = nodeName.lowercase()
        val named = LABEL_HINTS.firstOrNull { haystack.contains(it.first) }?.second
            ?: if (code.isNotBlank() && haystack.contains(code.lowercase())) code else null
        return when {
            named == null -> null
            else -> named.equals(code, ignoreCase = true)
        }
    }

    // ------------------------------------------------------------- providers

    private fun get(url: String, client: OkHttpClient): JSONObject? = try {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Z/1.0 (Android)")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null
            else response.body?.string()?.let { JSONObject(it) }
        }
    } catch (_: Throwable) {
        null
    }

    /** https://ipwho.is — no key, gives country + city + ASN in one call. */
    private fun ipWhoIs(client: OkHttpClient): ExitInfo? {
        val json = get("https://ipwho.is/", client) ?: return null
        if (json.optBoolean("success", false).not()) return null
        val connection = json.optJSONObject("connection")
        return ExitInfo(
            ip = json.optString("ip"),
            countryCode = json.optString("country_code"),
            countryName = json.optString("country"),
            city = json.optString("city").ifBlank { null },
            isp = connection?.optString("isp")?.ifBlank { null },
            asn = connection?.opt("asn")?.let { if (it == JSONObject.NULL) null else "AS$it" },
            lat = json.optDouble("latitude", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
            lon = json.optDouble("longitude", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
            confirmed = false
        )
    }

    /** https://ipapi.co/json — independent second opinion. */
    private fun ipApiCo(client: OkHttpClient): ExitInfo? {
        val json = get("https://ipapi.co/json/", client) ?: return null
        if (json.has("error")) return null
        return ExitInfo(
            ip = json.optString("ip"),
            countryCode = json.optString("country_code"),
            countryName = json.optString("country_name"),
            city = json.optString("city").ifBlank { null },
            isp = json.optString("org").ifBlank { null },
            asn = json.optString("asn").ifBlank { null },
            lat = json.optDouble("latitude", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
            lon = json.optDouble("longitude", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
            confirmed = false
        )
    }
}
