package com.aral.vpn.core

/**
 * Unified read-only view over all stored profile sources.
 *
 * Order: subscription configs first, then manually added configs.
 */
object ProfileRepository {

    suspend fun loadAll(store: SettingsStore): List<ProxyProfile> {
        val subs = store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
        val manual = store.readProfiles(SettingsStore.KEY_MANUAL_PROFILES)

        val seenIds = HashSet<String>()
        val result = ArrayList<ProxyProfile>(subs.size + manual.size)
        for (profile in subs + manual) {
            if (profile.source == "panel") continue
            if (profile.address.isEmpty() || profile.port !in 1..65535) continue
            if (!seenIds.add(profile.id)) continue
            result.add(profile)
        }
        return result
    }
}
