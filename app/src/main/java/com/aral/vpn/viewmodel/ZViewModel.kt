package com.aral.vpn.viewmodel

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aral.vpn.BuildConfig
import com.aral.vpn.R
import com.aral.vpn.core.ConfigParser
import com.aral.vpn.core.AppSettings
import com.aral.vpn.core.ExitInfo
import com.aral.vpn.core.ExitLocation
import com.aral.vpn.core.UpdateChecker
import com.aral.vpn.core.UpdateResult
import com.aral.vpn.core.ProfileRepository
import com.aral.vpn.core.ProxyProfile
import com.aral.vpn.core.SettingsStore
import com.aral.vpn.core.SubSyncResult
import com.aral.vpn.core.SubscriptionManager
import com.aral.vpn.core.ZCoreManager
import com.aral.vpn.core.UserSubscription
import com.aral.vpn.service.ZVpnService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED, STOPPING }

/** One tick of live traffic, used by the home-screen connection graph. */
data class SpeedSample(val down: Long, val up: Long)

/**
 * Single source of truth for the UI. StateFlow-based.
 *
 * Connection state machine:
 *   Disconnected --connect--> Connecting(timeout 15s) --service ok--> Connected
 *   Connected/Connecting --disconnect--> Stopping --service--> Disconnected
 */
class ZViewModel(app: Application) : AndroidViewModel(app) {

    private companion object {
        /**
         * Parallel delay tests. Every test spins its own Xray instance, so a
         * handful at a time keeps the phone responsive and the ports healthy;
         * a larger number made the tail of long lists fail.
         */
        const val PING_CONCURRENCY = 3

        /** Breathing room between waves so the native core can tear down. */
        const val PING_WAVE_PAUSE_MS = 90L

        /** Points kept for the home-screen connection graph. */
        const val SPEED_SAMPLES = 48
    }

    private val appContext: Application = getApplication()
    private val store = SettingsStore(appContext)

    // ------------------------------------------------------------- state

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _profiles = MutableStateFlow<List<ProxyProfile>>(emptyList())
    val profiles: StateFlow<List<ProxyProfile>> = _profiles.asStateFlow()

    private val _selectedId = MutableStateFlow<String?>(null)
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    private val _selectedProfile = MutableStateFlow<ProxyProfile?>(null)
    val selectedProfileFlow: StateFlow<ProxyProfile?> = _selectedProfile.asStateFlow()

    private val _connState = MutableStateFlow(ConnState.DISCONNECTED)
    val connState: StateFlow<ConnState> = _connState.asStateFlow()

    private val _pings = MutableStateFlow<Map<String, Int>>(emptyMap())
    val pings: StateFlow<Map<String, Int>> = _pings.asStateFlow()

    private val _pingAllRunning = MutableStateFlow(false)
    val pingAllRunning: StateFlow<Boolean> = _pingAllRunning.asStateFlow()

    private val _pingingSubName = MutableStateFlow<String?>(null)
    val pingingSubName: StateFlow<String?> = _pingingSubName.asStateFlow()

    /** Multi-site real-ping results: site name → ms (ZCoreManager.PING_* sentinels). */
    private val _sitePings = MutableStateFlow<Map<String, Int>>(emptyMap())
    val sitePings: StateFlow<Map<String, Int>> = _sitePings.asStateFlow()

    private val _sitePingRunning = MutableStateFlow(false)
    val sitePingRunning: StateFlow<Boolean> = _sitePingRunning.asStateFlow()

    /** Rolling window of live traffic samples for the connection graph. */
    private val _speedHistory = MutableStateFlow<List<SpeedSample>>(emptyList())
    val speedHistory: StateFlow<List<SpeedSample>> = _speedHistory.asStateFlow()

    private val _syncingPublic = MutableStateFlow(false)
    val syncingPublic: StateFlow<Boolean> = _syncingPublic.asStateFlow()

    /** Tested / total configs of the running delay test (0/0 when idle). */
    private val _pingProgress = MutableStateFlow(0 to 0)
    val pingProgress: StateFlow<Pair<Int, Int>> = _pingProgress.asStateFlow()

    private val _syncingSubName = MutableStateFlow<String?>(null)
    val syncingSubName: StateFlow<String?> = _syncingSubName.asStateFlow()

    private val _syncingSubs = MutableStateFlow(false)
    val syncingSubs: StateFlow<Boolean> = _syncingSubs.asStateFlow()

    private val _timerSeconds = MutableStateFlow(0L)
    val timerSeconds: StateFlow<Long> = _timerSeconds.asStateFlow()

    private val _upSpeed = MutableStateFlow(0L)
    val upSpeed: StateFlow<Long> = _upSpeed.asStateFlow()

    private val _downSpeed = MutableStateFlow(0L)
    val downSpeed: StateFlow<Long> = _downSpeed.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _fastestRunning = MutableStateFlow(false)
    val fastestRunning: StateFlow<Boolean> = _fastestRunning.asStateFlow()

    /** Real exit node, resolved from the public IP inside the tunnel. */
    private val _exitInfo = MutableStateFlow<ExitInfo?>(null)
    val exitInfo: StateFlow<ExitInfo?> = _exitInfo.asStateFlow()

    private val _exitLoading = MutableStateFlow(false)
    val exitLoading: StateFlow<Boolean> = _exitLoading.asStateFlow()

    /** Set when the last connection attempt failed, cleared on the next try. */
    private val _connectError = MutableStateFlow(false)
    val connectError: StateFlow<Boolean> = _connectError.asStateFlow()

    private val _updateResult = MutableStateFlow<UpdateResult?>(null)
    val updateResult: StateFlow<UpdateResult?> = _updateResult.asStateFlow()

    private val _updateChecking = MutableStateFlow(false)
    val updateChecking: StateFlow<Boolean> = _updateChecking.asStateFlow()

    /** Ping work is tracked so the UI can cancel a long test at any moment. */
    private var pingJob: Job? = null
    private var fastestJob: Job? = null
    private var sitePingJob: Job? = null
    private var exitJob: Job? = null

    /** One GeoIP lookup per tunnel session, not one per service tick. */
    private var exitResolved = false

    // -------------------------------------------------------- service events

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ZVpnService.ACTION_STATE) return
            intent.getStringExtra(ZVpnService.EXTRA_ERROR)?.let {
                postMessage(it)
                _connectError.value = true
            }
            val stateStr = intent.getStringExtra(ZVpnService.EXTRA_STATE)
            val state = runCatching { ConnState.valueOf(stateStr ?: "") }.getOrNull()
            when (state) {
                ConnState.CONNECTED -> {
                    _connState.value = ConnState.CONNECTED
                    _connectError.value = false
                    _timerSeconds.value = intent.getLongExtra(ZVpnService.EXTRA_SECONDS, 0)
                    if (!exitResolved) resolveExitLocation()
                }
                ConnState.CONNECTING -> _connState.value = ConnState.CONNECTING
                ConnState.DISCONNECTED -> {
                    _connState.value = ConnState.DISCONNECTED
                    _timerSeconds.value = 0
                    _upSpeed.value = 0
                    _downSpeed.value = 0
                    _speedHistory.value = emptyList()
                    // The tunnel is gone: never keep showing a server location
                    // that the device is no longer exiting through.
                    exitJob?.cancel()
                    exitJob = null
                    exitResolved = false
                    _exitLoading.value = false
                    _exitInfo.value = null
                }
                null -> Unit
                ConnState.STOPPING -> _connState.value = ConnState.STOPPING
            }
            if (state == ConnState.CONNECTED) {
                val up = intent.getLongExtra(ZVpnService.EXTRA_UP, 0)
                val down = intent.getLongExtra(ZVpnService.EXTRA_DOWN, 0)
                _upSpeed.value = up
                _downSpeed.value = down
                // Keep a short rolling window for the animated graph.
                _speedHistory.value = (_speedHistory.value + SpeedSample(down, up))
                    .takeLast(SPEED_SAMPLES)
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            appContext,
            stateReceiver,
            IntentFilter(ZVpnService.ACTION_STATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        viewModelScope.launch {
            var firstEmission = true
            store.settings.collect { settings ->
                _settings.value = settings
                if (firstEmission) {
                    firstEmission = false
                    // 2.1.0 introduced grouped subscriptions. Configs saved by
                    // older builds have no group; refresh once so they get one.
                    val hasLegacy = store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
                        .any { it.source == "sub" && it.groupName.isBlank() }
                    if (hasLegacy && settings.customSubs.isNotEmpty()) {
                        syncSubscriptions()
                    } else {
                        maybeAutoSync(settings)
                    }
                }
            }
        }
        viewModelScope.launch {
            _selectedId.value = store.readSelectedId()
            _profiles.value = ProfileRepository.loadAll(store)
            updateSelected()
            // The public list ships with the app: fetch it once when it is missing.
            val hasPublic = _profiles.value.any {
                SubscriptionManager.isPublicGroup(it.groupName)
            }
            if (!hasPublic) syncPublicSub(silent = true)
        }
    }

    override fun onCleared() {
        runCatching { appContext.unregisterReceiver(stateReceiver) }
        super.onCleared()
    }

    // ---------------------------------------------------------------- ui api

    fun postMessage(text: String) {
        _message.value = text
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun refreshProfiles() {
        viewModelScope.launch {
            _profiles.value = ProfileRepository.loadAll(store)
            updateSelected()
        }
    }

    fun selectProfile(id: String) {
        _selectedId.value = id
        updateSelected()
        viewModelScope.launch { store.saveSelectedId(id) }
    }

    // ------------------------------------------------------------ connection

    fun connect() {
        if (_connState.value != ConnState.DISCONNECTED) return
        if (_selectedProfile.value == null) {
            postMessage(appContext.getString(R.string.error_no_configs))
            return
        }
        _connectError.value = false
        _exitInfo.value = null
        exitResolved = false
        _connState.value = ConnState.CONNECTING
        ZVpnService.start(appContext, ZVpnService.ACTION_CONNECT)
        // Connecting watchdog (15s).
        viewModelScope.launch {
            delay(15_000)
            if (_connState.value == ConnState.CONNECTING) {
                _connState.value = ConnState.DISCONNECTED
                postMessage(appContext.getString(R.string.error_connect_timeout))
                ZVpnService.start(appContext, ZVpnService.ACTION_DISCONNECT)
            }
        }
    }

    fun disconnect() {
        if (_connState.value == ConnState.DISCONNECTED) return
        _connState.value = ConnState.STOPPING
        exitJob?.cancel()
        exitJob = null
        exitResolved = false
        _exitInfo.value = null
        _exitLoading.value = false
        ZVpnService.start(appContext, ZVpnService.ACTION_DISCONNECT)
    }

    // ------------------------------------------------------- exit location

    /**
     * Asks the GeoIP providers where the tunnel actually exits.
     *
     * Fully isolated from the tunnel: a failure leaves [exitInfo] untouched and
     * only clears the spinner, so a broken GeoIP API can never look like a
     * broken connection.
     */
    private fun resolveExitLocation() {
        exitResolved = true
        exitJob?.cancel()
        _exitLoading.value = true
        exitJob = viewModelScope.launch {
            try {
                val info = ExitLocation.resolve(
                    nodeName = _selectedProfile.value?.name,
                    socksPort = _settings.value.socksPort
                )
                _exitInfo.value = info
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _exitInfo.value = null
            } finally {
                _exitLoading.value = false
            }
        }
    }

    /** Pull-to-refresh for the location chip. */
    fun refreshExitLocation() {
        if (_connState.value != ConnState.CONNECTED) return
        resolveExitLocation()
    }

    // ------------------------------------------------------------- updates

    fun checkForUpdates() {
        if (_updateChecking.value) return
        _updateChecking.value = true
        viewModelScope.launch {
            try {
                _updateResult.value = UpdateChecker.check(BuildConfig.VERSION_NAME)
            } finally {
                _updateChecking.value = false
            }
        }
    }

    // ------------------------------------------------------ subscriptions

    fun syncSubscriptions() {
        if (_syncingSubs.value || _syncingSubName.value != null) return
        viewModelScope.launch {
            _syncingSubs.value = true
            try {
                val subs = _settings.value.customSubs
                val previous = store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
                val existing = previous.filterNot { it.groupName.isBlank() }.toMutableList()
                val updated = mutableListOf<UserSubscription>()
                var errors = 0
                var fetched = 0
                for (sub in subs) {
                    val result = SubscriptionManager.fetch(sub.name, sub.url)
                    if (result.error == null && result.profiles.isNotEmpty()) {
                        existing.removeAll { it.groupName == sub.name }
                        existing += result.profiles
                        fetched += result.profiles.size
                        updated += withUsage(sub, result)
                    } else {
                        errors++
                        updated += sub
                    }
                }
                // Keep legacy ungrouped configs when at least one subscription failed,
                // so a network error never silently deletes the user's servers.
                if (errors > 0) {
                    existing += previous.filter { it.groupName.isBlank() }
                }
                // Drop configs of subscriptions that were deleted while the sync ran,
                // but never the built-in public list (it is not a user subscription).
                val names = subs.map { it.name }.toSet()
                store.saveProfiles(
                    SettingsStore.KEY_SUB_PROFILES,
                    existing.filter {
                        it.groupName in names || SubscriptionManager.isPublicGroup(it.groupName)
                    }
                )
                store.saveSubs(updated)
                refreshProfiles()
                postMessage(appContext.getString(R.string.subs_sync_done, fetched, errors))
            } catch (e: Exception) {
                postMessage(e.message ?: appContext.getString(R.string.sync_failed))
            } finally {
                _syncingSubs.value = false
            }
        }
    }

    /** Refreshes one subscription in place, keeping every other group intact. */
    fun syncSubscription(name: String) {
        if (_syncingSubName.value != null || _syncingSubs.value) return
        val sub = _settings.value.customSubs.firstOrNull { it.name == name } ?: return
        viewModelScope.launch {
            _syncingSubName.value = name
            try {
                val result = SubscriptionManager.fetch(sub.name, sub.url)
                if (result.error == null && result.profiles.isNotEmpty()) {
                    val kept = store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
                        .filterNot { it.groupName == name }
                    store.saveProfiles(SettingsStore.KEY_SUB_PROFILES, kept + result.profiles)
                    store.saveSubs(
                        _settings.value.customSubs.map {
                            if (it.name == name) withUsage(it, result) else it
                        }
                    )
                    refreshProfiles()
                    postMessage(appContext.getString(R.string.sync_sub_done, result.profiles.size, name))
                } else {
                    postMessage(
                        result.error ?: appContext.getString(R.string.sync_sub_fail, name)
                    )
                }
            } catch (e: Exception) {
                postMessage(e.message ?: appContext.getString(R.string.sync_sub_fail, name))
            } finally {
                _syncingSubName.value = null
            }
        }
    }

    /**
     * Refreshes the built-in public config list kept in the ARAL GitHub repo.
     * Its configs live under a reserved group, so they behave exactly like a
     * normal subscription (expand, ping, select) without being user-managed.
     */
    fun syncPublicSub(silent: Boolean = false) {
        if (_syncingPublic.value) return
        _syncingPublic.value = true
        viewModelScope.launch {
            try {
                val result = SubscriptionManager.fetch(
                    SubscriptionManager.PUBLIC_SUB_NAME,
                    SubscriptionManager.PUBLIC_SUB_URL
                )
                if (result.error == null && result.profiles.isNotEmpty()) {
                    val kept = store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
                        .filterNot { SubscriptionManager.isPublicGroup(it.groupName) }
                    store.saveProfiles(SettingsStore.KEY_SUB_PROFILES, kept + result.profiles)
                    refreshProfiles()
                    if (!silent) postMessage(
                        appContext.getString(
                            R.string.sync_sub_done,
                            result.profiles.size,
                            appContext.getString(R.string.public_sub)
                        )
                    )
                } else if (!silent) {
                    postMessage(
                        result.error ?: appContext.getString(R.string.public_sub_failed)
                    )
                }
            } catch (e: Exception) {
                if (!silent) {
                    postMessage(e.message ?: appContext.getString(R.string.public_sub_failed))
                }
            } finally {
                _syncingPublic.value = false
            }
        }
    }

    fun addSubscription(name: String, url: String) {
        val trimmedName = name.trim()
        val trimmedUrl = url.trim()
        if (trimmedName.isEmpty() || !trimmedUrl.startsWith("http")) {
            postMessage(appContext.getString(R.string.sub_invalid))
            return
        }
        viewModelScope.launch {
            val subs = _settings.value.customSubs
                .filterNot { it.name == trimmedName } + UserSubscription(trimmedName, trimmedUrl)
            store.saveSubs(subs)
            postMessage(appContext.getString(R.string.saved))
        }
    }

    fun deleteSubscription(name: String) {
        viewModelScope.launch {
            store.saveSubs(_settings.value.customSubs.filterNot { it.name == name })
            store.saveProfiles(
                SettingsStore.KEY_SUB_PROFILES,
                store.readProfiles(SettingsStore.KEY_SUB_PROFILES)
                    .filterNot { it.groupName == name }
            )
            if (_selectedProfile.value?.groupName == name) {
                _selectedId.value = null
                store.saveSelectedId(null)
            }
            refreshProfiles()
        }
    }

    fun updateSubscription(oldName: String, newName: String, newUrl: String) {
        val trimmedName = newName.trim()
        val trimmedUrl = newUrl.trim()
        if (trimmedName.isEmpty() || !trimmedUrl.startsWith("http")) {
            postMessage(appContext.getString(R.string.sub_invalid))
            return
        }
        if (trimmedName != oldName &&
            _settings.value.customSubs.any { it.name == trimmedName }
        ) {
            postMessage(appContext.getString(R.string.sub_name_exists))
            return
        }
        viewModelScope.launch {
            val subs = _settings.value.customSubs.map {
                if (it.name == oldName) it.copy(name = trimmedName, url = trimmedUrl) else it
            }
            store.saveSubs(subs)
            if (trimmedName != oldName) {
                store.saveProfiles(
                    SettingsStore.KEY_SUB_PROFILES,
                    store.readProfiles(SettingsStore.KEY_SUB_PROFILES).map {
                        if (it.groupName == oldName) it.copy(groupName = trimmedName) else it
                    }
                )
            }
            refreshProfiles()
            postMessage(appContext.getString(R.string.saved))
        }
    }

    /** Copies the subscription's traffic/expiry header into the stored entry. */
    private fun withUsage(sub: UserSubscription, result: SubSyncResult): UserSubscription {
        val info = result.usage
        return sub.copy(
            lastSync = System.currentTimeMillis(),
            upload = info?.upload ?: sub.upload,
            download = info?.download ?: sub.download,
            total = info?.total ?: sub.total,
            expire = info?.expire ?: sub.expire
        )
    }

    /** Once-a-day background refresh of subscriptions on app start. */
    private fun maybeAutoSync(settings: AppSettings) {
        if (!settings.autoSyncSubs || settings.customSubs.isEmpty()) return
        val dayMillis = 24L * 60L * 60L * 1000L
        val oldest = settings.customSubs.minOf { it.lastSync }
        if (oldest > 0 && System.currentTimeMillis() - oldest < dayMillis) return
        viewModelScope.launch {
            delay(1500)
            syncSubscriptions()
        }
    }

    fun togglePinSubscription(name: String) {
        viewModelScope.launch {
            store.saveSubs(
                _settings.value.customSubs.map {
                    if (it.name == name) it.copy(pinned = !it.pinned) else it
                }
            )
        }
    }

    /** Adds a manually built config (the form in the Add sheet). */
    fun addManualProfile(profile: ProxyProfile) {
        viewModelScope.launch {
            val existing = store.readProfiles(SettingsStore.KEY_MANUAL_PROFILES).toMutableList()
            existing.add(profile)
            store.saveProfiles(SettingsStore.KEY_MANUAL_PROFILES, existing)
            refreshProfiles()
            postMessage(appContext.getString(R.string.saved))
        }
    }

    // --------------------------------------------------------- manual import

    fun addManualLinks(text: String) {
        viewModelScope.launch {
            val existing = store.readProfiles(SettingsStore.KEY_MANUAL_PROFILES)
                .toMutableList()
            var added = 0
            var failed = 0
            text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                val parsed = ConfigParser.parseShareLink(line, "manual")
                if (parsed == null) {
                    if (!line.startsWith("#")) failed++
                } else {
                    existing.removeAll { it.rawLink == line }
                    existing.add(parsed)
                    added++
                }
            }
            store.saveProfiles(SettingsStore.KEY_MANUAL_PROFILES, existing)
            refreshProfiles()
            postMessage(appContext.getString(R.string.manual_import_done, added, failed))
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            val profile = _profiles.value.firstOrNull { it.id == id } ?: return@launch
            val key = if (profile.source == "manual") {
                SettingsStore.KEY_MANUAL_PROFILES
            } else {
                SettingsStore.KEY_SUB_PROFILES
            }
            store.saveProfiles(key, store.readProfiles(key).filterNot { it.id == id })
            if (_selectedId.value == id) {
                _selectedId.value = null
                store.saveSelectedId(null)
                updateSelected()
            }
            refreshProfiles()
            postMessage(appContext.getString(R.string.profile_deleted))
        }
    }

    // ------------------------------------------------------------------ ping

    /**
     * Real ping through the node itself (v2rayNG style): the core builds a
     * minimal config for the profile and times an HTTP request through it.
     */
    fun pingProfile(id: String) {
        val profile = _profiles.value.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            _pings.value = _pings.value + (id to ZCoreManager.PING_TESTING)
            val ms = withContext(Dispatchers.IO) {
                ZCoreManager.measureDelay(profile, _settings.value, _settings.value.testUrl)
            }
            _pings.value = _pings.value + (id to ms.toInt())
        }
    }

    fun pingAll() {
        if (_pingAllRunning.value || _pingingSubName.value != null) return
        pingJob = viewModelScope.launch {
            _pingAllRunning.value = true
            try {
                testInWaves(_profiles.value)
            } catch (e: CancellationException) {
                throw e
            } finally {
                _pingAllRunning.value = false
                _pingProgress.value = 0 to 0
                pingJob = null
            }
        }
    }

    private fun measureDelayMs(profile: ProxyProfile): Int =
        ZCoreManager.measureDelay(
            profile, _settings.value, _settings.value.testUrl
        ).toInt()

    /**
     * Real-delay test of [targets] in small waves.
     *
     * Each test starts its own short-lived Xray instance, so running a whole
     * list at once starves the phone: later tests then time out and look dead
     * even though the nodes are fine. Waves of [PING_CONCURRENCY] with a short
     * pause between them keep the result identical from the first config to the
     * last, stream results as they arrive and report progress.
     */
    private suspend fun testInWaves(targets: List<ProxyProfile>): List<Pair<ProxyProfile, Int>> {
        if (targets.isEmpty()) return emptyList()
        val results = ArrayList<Pair<ProxyProfile, Int>>(targets.size)
        var tested = 0
        _pingProgress.value = 0 to targets.size
        targets.chunked(PING_CONCURRENCY).forEach { batch ->
            currentCoroutineContext().ensureActive()
            batch.forEach { p ->
                _pings.value = _pings.value + (p.id to ZCoreManager.PING_TESTING)
            }
            val wave = coroutineScope {
                batch.map { p ->
                    async(Dispatchers.IO) { p to measureDelayMs(p) }
                }.awaitAll()
            }
            results += wave
            _pings.value = _pings.value + wave.associate { it.first.id to it.second }
            tested += batch.size
            _pingProgress.value = tested to targets.size
            // Let the native core tear down its sockets before the next wave.
            delay(PING_WAVE_PAUSE_MS)
        }
        return results
    }

    /**
     * Stops every running ping/fastest-server test and drops the pending dots.
     * Several native delay tests can take a while, so the user must be able to
     * abort them instead of waiting for the whole list.
     */
    fun cancelPing() {
        pingJob?.cancel()
        fastestJob?.cancel()
        sitePingJob?.cancel()
        pingJob = null
        fastestJob = null
        sitePingJob = null
        _pingAllRunning.value = false
        _pingingSubName.value = null
        _fastestRunning.value = false
        _sitePingRunning.value = false
        _pings.value = _pings.value.filterValues { it != ZCoreManager.PING_TESTING }
        _sitePings.value = _sitePings.value.filterValues { it != ZCoreManager.PING_TESTING }
        _pingProgress.value = 0 to 0
        postMessage(appContext.getString(R.string.ping_cancelled))
    }

    /** Pings only the configs that belong to one subscription group. */
    fun pingSubscription(name: String) {
        if (_pingingSubName.value != null || _pingAllRunning.value) return
        val targets = _profiles.value.filter { it.source == "sub" && it.groupName == name }
        if (targets.isEmpty()) return
        pingJob = viewModelScope.launch {
            _pingingSubName.value = name
            try {
                testInWaves(targets)
            } catch (e: CancellationException) {
                throw e
            } finally {
                _pingingSubName.value = null
                _pingProgress.value = 0 to 0
                pingJob = null
            }
        }
    }

    /**
     * Multi-site real-ping (user request): pings Cloudflare, Google, Gemini,
     * YouTube, Apple, Samsung … through the selected node using the core's own
     * HTTP timing (measureOutboundDelay), one site at a time with live updates.
     */
    /**
     * Pings every config in small parallel batches and selects the fastest one.
     * This is the one-tap "best server" flow other clients ship.
     */
    fun autoSelectFastest() {
        if (_fastestRunning.value || _pingAllRunning.value) return
        val targets = _profiles.value
        if (targets.isEmpty()) {
            postMessage(appContext.getString(R.string.error_no_configs))
            return
        }
        fastestJob = viewModelScope.launch {
            _fastestRunning.value = true
            try {
                var best: ProxyProfile? = null
                var bestMs = Int.MAX_VALUE
                testInWaves(targets).forEach { (profile, ms) ->
                    if (ms >= 0 && ms < bestMs) {
                        bestMs = ms
                        best = profile
                    }
                }
                val winner = best
                if (winner != null) {
                    selectProfile(winner.id)
                    postMessage(
                        appContext.getString(R.string.fastest_selected, winner.name, bestMs)
                    )
                } else {
                    postMessage(appContext.getString(R.string.fastest_failed))
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _fastestRunning.value = false
                _pingProgress.value = 0 to 0
                fastestJob = null
            }
        }
    }

    fun pingSites() {
        if (_sitePingRunning.value) return
        val profile = _selectedProfile.value
            ?: _profiles.value.firstOrNull()
            ?: run { postMessage(appContext.getString(R.string.error_no_configs)); return }
        sitePingJob = viewModelScope.launch {
            _sitePingRunning.value = true
            try {
                val results = mutableMapOf<String, Int>()
                ZCoreManager.PING_SITES.forEach { (name, url) ->
                    ensureActive()
                    _sitePings.value = results.toMap() + (name to ZCoreManager.PING_TESTING)
                    val ms = withContext(Dispatchers.IO) {
                        ZCoreManager.measureDelay(profile, _settings.value, url)
                    }
                    results[name] = ms.toInt()
                    _sitePings.value = results.toMap()
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                _sitePingRunning.value = false
                sitePingJob = null
            }
        }
    }

    // -------------------------------------------------------------- settings

    fun saveConnectionSettings(socksPort: Int, testUrl: String, remoteDns: String) {
        viewModelScope.launch {
            store.saveConnectionSettings(socksPort, testUrl, remoteDns)
            postMessage(appContext.getString(R.string.saved))
        }
    }

    fun setAutoConnect(value: Boolean) {
        viewModelScope.launch { store.setAutoConnect(value) }
    }

    fun setBypassLan(value: Boolean) {
        viewModelScope.launch { store.setBypassLan(value) }
    }

    fun setSplitTunnel(mode: Int, apps: Set<String>) {
        viewModelScope.launch { store.setSplitTunnel(mode, apps) }
    }

    fun setAutoSyncSubs(value: Boolean) {
        viewModelScope.launch { store.setAutoSyncSubs(value) }
    }

    fun toggleTheme() {
        viewModelScope.launch { store.setDarkTheme(!_settings.value.darkTheme) }
    }

    // ----------------------------------------------------------------- misc

    private fun updateSelected() {
        _selectedProfile.value =
            _profiles.value.firstOrNull { it.id == _selectedId.value }
                ?: _profiles.value.firstOrNull()
    }
}
