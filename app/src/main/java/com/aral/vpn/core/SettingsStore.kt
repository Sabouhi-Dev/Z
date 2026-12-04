package com.aral.vpn.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class AppSettings(
    val customSubs: List<UserSubscription> = emptyList(),
    val socksPort: Int = 10808,
    val testUrl: String = "https://www.gstatic.com/generate_204",
    val autoConnect: Boolean = false,
    val remoteDns: String = "1.1.1.1",
    val bypassLan: Boolean = true,
    val darkTheme: Boolean = true,
    /** 0 = whole device, 1 = only listed apps, 2 = all apps except listed. */
    val splitMode: Int = 0,
    val splitApps: Set<String> = emptySet(),
    /** Refresh subscriptions once per day when the app opens. */
    val autoSyncSubs: Boolean = true
)

private val Context.zDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "z_settings"
)

/**
 * DataStore-backed settings + persisted profile lists.
 *
 * A plain SharedPreferences mirror ("z_boot") keeps autoConnect so
 * BootReceiver can read it synchronously at boot time.
 */
class SettingsStore(private val context: Context) {

    companion object {
        const val BOOT_PREFS = "z_boot"

        val KEY_SUBS = stringPreferencesKey("custom_subs")
        val KEY_SOCKS_PORT = intPreferencesKey("socks_port")
        val KEY_TEST_URL = stringPreferencesKey("test_url")
        val KEY_AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val KEY_REMOTE_DNS = stringPreferencesKey("remote_dns")
        val KEY_BYPASS_LAN = booleanPreferencesKey("bypass_lan")
        val KEY_DARK_THEME = booleanPreferencesKey("dark_theme")
        val KEY_SELECTED_ID = stringPreferencesKey("selected_profile_id")
        val KEY_SPLIT_MODE = intPreferencesKey("split_mode")
        val KEY_SPLIT_APPS = stringPreferencesKey("split_apps")
        val KEY_AUTO_SYNC_SUBS = booleanPreferencesKey("auto_sync_subs")

        val KEY_SUB_PROFILES = stringPreferencesKey("sub_profiles")
        val KEY_MANUAL_PROFILES = stringPreferencesKey("manual_profiles")
    }

    val settings: Flow<AppSettings> = context.zDataStore.data.map { p ->
        AppSettings(
            customSubs = parseSubs(p[KEY_SUBS] ?: "[]"),
            socksPort = p[KEY_SOCKS_PORT] ?: 10808,
            testUrl = p[KEY_TEST_URL] ?: "https://www.gstatic.com/generate_204",
            autoConnect = p[KEY_AUTO_CONNECT] ?: false,
            remoteDns = p[KEY_REMOTE_DNS] ?: "1.1.1.1",
            bypassLan = p[KEY_BYPASS_LAN] ?: true,
            darkTheme = p[KEY_DARK_THEME] ?: true,
            splitMode = (p[KEY_SPLIT_MODE] ?: 0).coerceIn(0, 2),
            splitApps = (p[KEY_SPLIT_APPS] ?: "")
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
            autoSyncSubs = p[KEY_AUTO_SYNC_SUBS] ?: true
        )
    }

    // ------------------------------------------------------------ settings

    suspend fun saveConnectionSettings(socksPort: Int, testUrl: String, remoteDns: String) {
        context.zDataStore.edit {
            it[KEY_SOCKS_PORT] = socksPort.coerceIn(1024, 65535)
            it[KEY_TEST_URL] = testUrl.trim()
            it[KEY_REMOTE_DNS] = remoteDns.trim()
        }
    }

    suspend fun setAutoConnect(value: Boolean) {
        context.zDataStore.edit { it[KEY_AUTO_CONNECT] = value }
        context.getSharedPreferences(BOOT_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("autoConnect", value).apply()
    }

    suspend fun setBypassLan(value: Boolean) {
        context.zDataStore.edit { it[KEY_BYPASS_LAN] = value }
    }

    suspend fun setDarkTheme(value: Boolean) {
        context.zDataStore.edit { it[KEY_DARK_THEME] = value }
    }

    suspend fun setSplitTunnel(mode: Int, apps: Set<String>) {
        context.zDataStore.edit {
            it[KEY_SPLIT_MODE] = mode.coerceIn(0, 2)
            it[KEY_SPLIT_APPS] = apps.sorted().joinToString("\n")
        }
    }

    suspend fun setAutoSyncSubs(value: Boolean) {
        context.zDataStore.edit { it[KEY_AUTO_SYNC_SUBS] = value }
    }

    // -------------------------------------------------------- subscriptions

    suspend fun saveSubs(subs: List<UserSubscription>) {
        context.zDataStore.edit {
            it[KEY_SUBS] = JSONArray().apply {
                subs.forEach { s ->
                    put(
                        JSONObject()
                            .put("name", s.name)
                            .put("url", s.url)
                            .put("lastSync", s.lastSync)
                            .put("pinned", s.pinned)
                            .put("upload", s.upload)
                            .put("download", s.download)
                            .put("total", s.total)
                            .put("expire", s.expire)
                    )
                }
            }.toString()
        }
    }

    // -------------------------------------------------------------- profiles

    suspend fun saveProfiles(key: Preferences.Key<String>, profiles: List<ProxyProfile>) {
        context.zDataStore.edit {
            it[key] = JSONArray().apply {
                profiles.forEach { profile -> put(profile.toStorageJson()) }
            }.toString()
        }
    }

    suspend fun readProfiles(key: Preferences.Key<String>): List<ProxyProfile> =
        try {
            val json = context.zDataStore.data.first()[key] ?: "[]"
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { proxyProfileFromJson(it) }
            }
        } catch (_: Exception) {
            emptyList()
        }

    // ---------------------------------------------------------- selected id

    suspend fun saveSelectedId(id: String?) {
        context.zDataStore.edit {
            if (id == null) it.remove(KEY_SELECTED_ID) else it[KEY_SELECTED_ID] = id
        }
    }

    suspend fun readSelectedId(): String? = context.zDataStore.data.first()[KEY_SELECTED_ID]

    // ---------------------------------------------------------------- utils

    private fun parseSubs(json: String): List<UserSubscription> = try {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let {
                UserSubscription(
                    it.optString("name", ""),
                    it.optString("url", ""),
                    it.optLong("lastSync", 0L),
                    it.optBoolean("pinned", false),
                    it.optLong("upload", 0L),
                    it.optLong("download", 0L),
                    it.optLong("total", 0L),
                    it.optLong("expire", 0L)
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}
