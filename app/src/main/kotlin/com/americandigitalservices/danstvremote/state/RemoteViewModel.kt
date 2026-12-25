package com.americandigitalservices.danstvremote.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.americandigitalservices.danstvremote.discovery.DeviceDiscovery
import com.americandigitalservices.danstvremote.discovery.DiscoveredEndpoint
import com.americandigitalservices.danstvremote.model.CachedTVDevice
import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.StoredDeviceCredentials
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.model.TVCapability
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.model.TVDeviceGroup
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.protocol.androidtv.AndroidTvClient
import com.americandigitalservices.danstvremote.protocol.common.AdbAuthorizationPendingException
import com.americandigitalservices.danstvremote.protocol.common.WakeOnLan
import com.americandigitalservices.danstvremote.protocol.firetv.FireTvClient
import com.americandigitalservices.danstvremote.protocol.lg.LgTvClient
import com.americandigitalservices.danstvremote.protocol.roku.RokuTvClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungLegacyClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungTvClient
import com.americandigitalservices.danstvremote.storage.CredentialStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

enum class PairingTarget(
    val title: String,
    val subtitle: String,
    val requiresPinInput: Boolean,
    val pinPlaceholder: String = "0000",
) {
    SAMSUNG_ALLOW(
        title = "Allow on Samsung TV",
        subtitle = "Select \"Allow\" on your Samsung TV screen using the TV remote. Your token saves automatically.",
        requiresPinInput = false,
    ),
    LG_ACCEPT(
        title = "Accept on LG webOS TV",
        subtitle = "Select \"Yes\" / \"Accept\" on your LG TV screen to authorize this remote.",
        requiresPinInput = false,
    ),
    FIRE_TV_PIN(
        title = "Pair Amazon Fire TV",
        subtitle = "Enter the 4-digit PIN displayed on your Fire TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    FIRE_TV_ADB(
        title = "Authorize Fire TV (ADB)",
        subtitle = "Check \"Always allow\" and select OK on your Fire TV screen.",
        requiresPinInput = false,
    ),
    ANDROID_TV_ADB(
        title = "Authorize Google TV (ADB)",
        subtitle = "Check \"Always allow\" and select OK on your Google TV screen.",
        requiresPinInput = false,
    ),
}

data class RemoteUiState(
    val isScanning: Boolean = false,
    val isConnecting: Boolean = false,
    val devices: List<TVDevice> = emptyList(),
    val deviceGroups: List<TVDeviceGroup> = emptyList(),
    val hiddenDeviceCount: Int = 0,
    val connectedDevice: TVDevice? = null,
    val nowPlaying: NowPlayingInfo? = null,
    val apps: List<TVApp> = emptyList(),
    val isDemoMode: Boolean = false,
    val pairingDevice: TVDevice? = null,
    val pairingTarget: PairingTarget? = null,
    val isSubmittingPin: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val currentCapabilities: Set<TVCapability>
        get() = if (isDemoMode) {
            setOf(
                TVCapability.NOW_PLAYING,
                TVCapability.SCRUBBING,
                TVCapability.APPS,
                TVCapability.LIVE_KEYBOARD,
                TVCapability.INPUT_SOURCE,
                TVCapability.EXTENDED_CONTROLS,
                TVCapability.NUMBER_PAD,
                TVCapability.COLOR_BUTTONS,
                TVCapability.HDMI_INPUTS,
                TVCapability.CHANNEL_CONTROLS,
            )
        } else {
            connectedDevice?.capabilities ?: emptySet()
        }
}

class RemoteViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        const val DEMO_DEVICE_ID = "demo-virtual-tv"
        private const val PREFS_NAME = "danstvremote_prefs"
        private const val KEY_LAST_DEVICE_ID = "lastConnectedDeviceId"

        val demoAppsList = listOf(
            TVApp(id = "com.netflix.Netflix", name = "Netflix"),
            TVApp(id = "com.google.ios.youtube", name = "YouTube"),
            TVApp(id = "com.apple.TVWatchList", name = "Apple TV"),
            TVApp(id = "com.disney.disneyplus", name = "Disney+"),
            TVApp(id = "com.amazon.aiv.AIVApp", name = "Prime Video"),
            TVApp(id = "com.hulu.plus", name = "Hulu"),
            TVApp(id = "com.spotify.client", name = "Spotify"),
            TVApp(id = "com.plexapp.plex", name = "Plex"),
        )
    }

    private val configDir = File(application.filesDir, "danstvremote")
    private val store = CredentialStore(configDir)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)

    private var activeSubnets: Set<String> = DeviceDiscovery.localPrivateSubnetPrefixes(application)
    private var demoVolume = 42
    private var demoMuted = false

    // Active platform clients
    private var rokuClient: RokuTvClient? = null
    private var samsungClient: SamsungTvClient? = null
    private var samsungLegacyClient: SamsungLegacyClient? = null
    private var lgClient: LgTvClient? = null
    private var fireTvClient: FireTvClient? = null
    private var androidTvClient: AndroidTvClient? = null

    // Pairing client
    private var pairingFireClient: FireTvClient? = null
    private var pairingJob: Job? = null
    private var nowPlayingJob: Job? = null

    private val _uiState = MutableStateFlow(
        RemoteUiState(hiddenDeviceCount = store.hiddenDeviceIds.size)
    )
    val uiState: StateFlow<RemoteUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            scanDevices()
            autoConnectLastDevice()
        }
    }

    override fun onCleared() {
        super.onCleared()
        disconnectClients()
    }

    // MARK: - Discovery

    fun scanDevices(manualHost: String? = null) {
        viewModelScope.launch {
            scanDevicesSuspend(manualHost)
        }
    }

    private suspend fun scanDevicesSuspend(manualHost: String? = null) {
        _uiState.update { it.copy(isScanning = true, errorMessage = null) }
        val app = getApplication<Application>()
        activeSubnets = DeviceDiscovery.localPrivateSubnetPrefixes(app)

        val trimmed = manualHost?.trim().orEmpty()
        val explicit = if (trimmed.isEmpty()) emptyList() else listOf(trimmed)

        // Show cached paired TVs immediately while scanning
        if (explicit.isEmpty() && _uiState.value.devices.isEmpty()) {
            val cachedInitial = store.cachedPairedDevices().map { it.toEndpoint() }
            if (cachedInitial.isNotEmpty()) {
                mergeEndpoints(cachedInitial, replaceAll = false)
            }
        }

        val foundRaw = DeviceDiscovery.scan(
            context = app,
            knownHosts = store.knownHosts,
            explicitHosts = explicit,
        )

        val found = if (explicit.isNotEmpty()) {
            foundRaw.forEach { ep ->
                if (store.isDeviceHidden(ep.deviceId)) store.unhideDevice(ep.deviceId)
            }
            _uiState.update { it.copy(hiddenDeviceCount = store.hiddenDeviceIds.size) }
            foundRaw
        } else {
            foundRaw.filterNot { store.isDeviceHidden(it.deviceId) }
        }

        for (ep in found) {
            val existingMac = store.cachedDevicesById[ep.deviceId]?.macAddress
            store.rememberDevice(
                CachedTVDevice(
                    deviceId = ep.deviceId,
                    name = ep.name,
                    host = ep.host,
                    platform = ep.platform,
                    model = ep.model,
                    os = ep.os,
                    companionPort = ep.companionPort,
                    airplayPort = ep.airplayPort,
                    servicePort = ep.servicePort,
                    macAddress = ep.macAddress ?: existingMac,
                    adbAvailable = ep.adbAvailable,
                )
            )
        }

        val combined = found.toMutableList()
        if (explicit.isEmpty()) {
            val liveIds = combined.map { it.deviceId }.toSet()
            // Auto-clean stale unverified port-5555 cache entries on the active subnet
            for (cached in store.cachedDevicesById.values.toList()) {
                if (cached.deviceId !in liveIds && cached.deviceId.startsWith("firetv-adb-")) {
                    val subnet = TVDeviceGroup.subnetKey(cached.host)
                    if (store.credentials(cached.deviceId) == null || subnet in activeSubnets) {
                        store.forgetCachedDevice(cached.deviceId)
                        store.removeCredentials(cached.deviceId)
                    }
                }
            }
            for (cached in store.cachedPairedDevices()) {
                if (cached.deviceId !in liveIds) {
                    combined.add(cached.toEndpoint())
                }
            }
        }

        mergeEndpoints(combined, replaceAll = explicit.isEmpty())

        val count = _uiState.value.devices.size
        _uiState.update {
            it.copy(
                isScanning = false,
                statusMessage = when {
                    count == 0 && trimmed.isNotEmpty() -> "Could not reach $trimmed"
                    count == 0 -> "No TVs found on Wi-Fi"
                    else -> "Found $count TV${if (count == 1) "" else "s"}"
                },
            )
        }
    }

    private fun mergeEndpoints(endpoints: List<DiscoveredEndpoint>, replaceAll: Boolean) {
        val map = if (replaceAll) linkedMapOf()
        else _uiState.value.devices.associateBy { it.id }.toMutableMap()

        val activeId = _uiState.value.connectedDevice?.id
        for (ep in endpoints) {
            val stored = store.credentials(ep.deviceId)
            val customName = store.customDeviceName(ep.deviceId)
            val defaultFireAdb = stored?.fireTVUseADB
                ?: (ep.platform == TVPlatform.FIRE_TV && ep.adbAvailable && stored?.fireTVClientToken == null && ep.model.contains("ADB"))
            val dev = TVDevice(
                id = ep.deviceId,
                name = customName ?: ep.name,
                discoveredName = ep.name,
                isCustomName = customName != null,
                address = ep.host,
                platform = ep.platform,
                model = ep.model,
                os = ep.os,
                companionPort = ep.companionPort,
                airplayPort = ep.airplayPort,
                servicePort = ep.servicePort,
                macAddress = ep.macAddress ?: stored?.samsungMac ?: stored?.fireTVMac ?: stored?.lgMac,
                samsungTokenSaved = stored?.samsungToken != null,
                fireTVTokenSaved = stored?.fireTVClientToken != null,
                lgClientKeySaved = stored?.lgClientKey != null,
                androidTVPaired = stored?.androidTVPaired == true,
                adbAvailable = ep.adbAvailable,
                fireTVUseADB = defaultFireAdb || ep.platform == TVPlatform.ANDROID_TV,
                connected = activeId == ep.deviceId,
            )
            map[dev.id] = dev
        }
        val sorted = map.values.sortedBy { it.name.lowercase() }
        val groups = TVDeviceGroup.groupDevices(
            devices = sorted,
            activeSubnets = activeSubnets,
            customNames = store.groupMetadata.customNames,
            detectedNetworkNames = store.groupMetadata.detectedNetworkNames,
        )
        _uiState.update {
            it.copy(
                devices = sorted,
                deviceGroups = groups,
                connectedDevice = sorted.firstOrNull { d -> d.id == activeId } ?: it.connectedDevice,
            )
        }
    }

    private suspend fun autoConnectLastDevice() {
        if (_uiState.value.connectedDevice != null) return
        val lastId = prefs.getString(KEY_LAST_DEVICE_ID, null) ?: return
        val device = _uiState.value.devices.firstOrNull { it.id == lastId && it.paired } ?: return
        connect(device)
    }

    // MARK: - Connect & Pairing

    fun connect(device: TVDevice) {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null) }
            when (device.platform) {
                TVPlatform.ROKU -> connectRoku(device)
                TVPlatform.SAMSUNG -> connectSamsung(device)
                TVPlatform.LG -> connectLg(device)
                TVPlatform.FIRE_TV -> connectFireTv(device)
                TVPlatform.ANDROID_TV -> connectAndroidTv(device)
                else -> _uiState.update {
                    it.copy(statusMessage = "${device.platform.displayName} support arrives in Milestone 2/3")
                }
            }
        }
    }

    fun startPairing(device: TVDevice) {
        when (device.platform) {
            TVPlatform.ROKU -> connect(device)
            TVPlatform.SAMSUNG -> startSamsungAllowPairing(device)
            TVPlatform.LG -> startLgAcceptPairing(device)
            TVPlatform.FIRE_TV -> {
                if (device.fireTVUseADB) connect(device) else startFireTvPinPairing(device)
            }
            TVPlatform.ANDROID_TV -> connect(device)
            else -> _uiState.update {
                it.copy(statusMessage = "${device.platform.displayName} pairing arrives in Milestone 2/3")
            }
        }
    }

    private suspend fun connectRoku(device: TVDevice) {
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = RokuTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 8060)
        runCatching { client.connect() }
        rokuClient = client

        val stored = store.credentials(device.id) ?: StoredDeviceCredentials()
        if (stored.platform != TVPlatform.ROKU) {
            store.setCredentials(stored.copy(platform = TVPlatform.ROKU), device.id)
        }
        finalizeConnection(device, "Connected to ${device.name}")
        refreshApps(device)
        startNowPlayingPolling { client.fetchNowPlaying() }
    }

    private suspend fun connectSamsung(device: TVDevice) {
        val stored = store.credentials(device.id)
        if (device.servicePort == 55000) {
            disconnectInternal()
            samsungLegacyClient = SamsungLegacyClient(device.address, 55000)
            finalizeConnection(device, "Connected to ${device.name}")
            return
        }
        val token = stored?.samsungToken
        if (token == null) {
            startSamsungAllowPairing(device)
            return
        }
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = SamsungTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 8002)
        try {
            val newTok = client.connect(token = token.takeIf { it != "approved" }, timeoutMs = 12_000)
            if (newTok != token) {
                store.setCredentials(
                    (stored ?: StoredDeviceCredentials()).copy(
                        platform = TVPlatform.SAMSUNG,
                        samsungToken = newTok,
                        samsungMac = device.macAddress ?: stored?.samsungMac,
                    ),
                    device.id,
                )
            }
            samsungClient = client
            finalizeConnection(device, "Connected to ${device.name}")
            _uiState.update { it.copy(apps = SamsungTvClient.curatedApps) }
        } catch (e: Exception) {
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Samsung connect failed") }
        }
    }

    private fun startSamsungAllowPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.SAMSUNG_ALLOW, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = SamsungTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 8002)
            try {
                val tok = client.connect(token = null, timeoutMs = 45_000)
                val updated = (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                    platform = TVPlatform.SAMSUNG,
                    samsungToken = tok,
                    samsungMac = device.macAddress,
                )
                store.setCredentials(updated, device.id)
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null) }
                disconnectInternal()
                samsungClient = client
                finalizeConnection(device, "Connected to ${device.name}")
                _uiState.update { it.copy(apps = SamsungTvClient.curatedApps) }
            } catch (e: Exception) {
                client.disconnect()
                _uiState.update {
                    it.copy(
                        pairingDevice = null,
                        pairingTarget = null,
                        errorMessage = e.message ?: "Samsung pairing failed",
                    )
                }
            }
        }
    }

    private suspend fun connectLg(device: TVDevice) {
        val stored = store.credentials(device.id)
        val key = stored?.lgClientKey
        if (key == null) {
            startLgAcceptPairing(device)
            return
        }
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = LgTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 3001)
        try {
            val newKey = client.connect(clientKey = key, timeoutMs = 15_000)
            if (newKey != key) {
                store.setCredentials(
                    (stored ?: StoredDeviceCredentials()).copy(
                        platform = TVPlatform.LG,
                        lgClientKey = newKey,
                        lgMac = device.macAddress ?: stored?.lgMac,
                    ),
                    device.id,
                )
            }
            lgClient = client
            finalizeConnection(device, "Connected to ${device.name}")
            refreshApps(device)
        } catch (e: Exception) {
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "LG connect failed") }
        }
    }

    private fun startLgAcceptPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.LG_ACCEPT, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = LgTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 3001)
            try {
                val key = client.connect(clientKey = null, timeoutMs = 45_000)
                store.setCredentials(
                    (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                        platform = TVPlatform.LG,
                        lgClientKey = key,
                        lgMac = device.macAddress,
                    ),
                    device.id,
                )
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null) }
                disconnectInternal()
                lgClient = client
                finalizeConnection(device, "Connected to ${device.name}")
                refreshApps(device)
            } catch (e: Exception) {
                client.disconnect()
                _uiState.update {
                    it.copy(
                        pairingDevice = null,
                        pairingTarget = null,
                        errorMessage = e.message ?: "LG pairing failed",
                    )
                }
            }
        }
    }

    private suspend fun connectFireTv(device: TVDevice) {
        val stored = store.credentials(device.id)
        val useAdb = stored?.fireTVUseADB ?: device.fireTVUseADB
        if (useAdb) {
            disconnectInternal()
            _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name} (ADB)...") }
            val client = FireTvClient(device.address, keyDir = configDir)
            try {
                client.connectAdb()
                fireTvClient = client
                finalizeConnection(device.copy(fireTVUseADB = true), "Connected to ${device.name} (ADB)")
                refreshApps(device)
                startNowPlayingPolling { client.fetchNowPlaying() }
            } catch (_: AdbAuthorizationPendingException) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        pairingDevice = device,
                        pairingTarget = PairingTarget.FIRE_TV_ADB,
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Fire TV ADB failed") }
            }
            return
        }
        val token = stored?.fireTVClientToken
        if (token == null) {
            startFireTvPinPairing(device)
            return
        }
        disconnectInternal()
        val client = FireTvClient(device.address, nativePort = device.servicePort.takeIf { it > 0 } ?: 8080, keyDir = configDir)
        client.connectNative(token)
        fireTvClient = client
        finalizeConnection(device, "Connected to ${device.name}")
        viewModelScope.launch { FireTvClient.wakeNativeRemoteService(device.address) }
        refreshApps(device)
    }

    private fun startFireTvPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.FIRE_TV_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = FireTvClient(device.address, nativePort = device.servicePort.takeIf { it > 0 } ?: 8080, keyDir = configDir)
            pairingFireClient = client
            try {
                client.startNativePairing()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        pairingDevice = null,
                        pairingTarget = null,
                        errorMessage = e.message ?: "Could not start Fire TV PIN pairing",
                    )
                }
            }
        }
    }

    fun submitPairingPin(pin: String) {
        val device = _uiState.value.pairingDevice ?: return
        val target = _uiState.value.pairingTarget ?: return
        val cleaned = pin.trim()
        if (cleaned.length < 4) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingPin = true, errorMessage = null) }
            try {
                when (target) {
                    PairingTarget.FIRE_TV_PIN -> {
                        val client = pairingFireClient ?: FireTvClient(device.address, keyDir = configDir)
                        val token = client.finishNativePairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.FIRE_TV,
                                fireTVClientToken = token,
                                fireTVUseADB = false,
                                fireTVMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingFireClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        fireTvClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                        refreshApps(device)
                    }
                    else -> _uiState.update { it.copy(isSubmittingPin = false) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isSubmittingPin = false, errorMessage = e.message ?: "PIN rejected") }
            }
        }
    }

    fun cancelPairing() {
        pairingJob?.cancel()
        pairingJob = null
        pairingFireClient?.disconnect()
        pairingFireClient = null
        _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, isSubmittingPin = false) }
    }

    private suspend fun connectAndroidTv(device: TVDevice) {
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name} (ADB)...") }
        val client = AndroidTvClient(device.address, keyDir = configDir)
        try {
            client.connectAdb()
            androidTvClient = client
            finalizeConnection(device.copy(fireTVUseADB = true), "Connected to ${device.name} (ADB)")
            refreshApps(device)
            startNowPlayingPolling { client.fetchNowPlaying() }
        } catch (_: AdbAuthorizationPendingException) {
            _uiState.update {
                it.copy(
                    isConnecting = false,
                    pairingDevice = device,
                    pairingTarget = PairingTarget.ANDROID_TV_ADB,
                )
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Google TV connect failed") }
        }
    }

    fun toggleFireTvAdbMode(device: TVDevice) {
        val current = store.credentials(device.id) ?: StoredDeviceCredentials(platform = device.platform)
        val nextAdb = !(current.fireTVUseADB ?: device.fireTVUseADB)
        store.setCredentials(current.copy(platform = device.platform, fireTVUseADB = nextAdb), device.id)
        refreshDeviceFlags()
        _uiState.update {
            it.copy(statusMessage = if (nextAdb) "Switched ${device.name} to ADB mode" else "Switched ${device.name} to Native PIN mode")
        }
    }

    fun unpair(device: TVDevice) {
        if (_uiState.value.connectedDevice?.id == device.id) {
            disconnect()
        }
        store.removeCredentials(device.id)
        refreshDeviceFlags()
        _uiState.update { it.copy(statusMessage = "Unpaired ${device.name}") }
    }

    private fun finalizeConnection(device: TVDevice, message: String) {
        prefs.edit().putString(KEY_LAST_DEVICE_ID, device.id).apply()
        _uiState.update {
            it.copy(
                isConnecting = false,
                isDemoMode = false,
                connectedDevice = device.copy(connected = true),
                statusMessage = message,
                errorMessage = null,
            )
        }
        refreshDeviceFlags()
    }

    private fun refreshApps(device: TVDevice) {
        viewModelScope.launch {
            val list = when (device.platform) {
                TVPlatform.ROKU -> rokuClient?.fetchApps().orEmpty()
                TVPlatform.LG -> lgClient?.fetchApps().orEmpty()
                TVPlatform.FIRE_TV -> fireTvClient?.fetchApps().orEmpty()
                TVPlatform.ANDROID_TV -> androidTvClient?.fetchApps().orEmpty()
                TVPlatform.SAMSUNG -> SamsungTvClient.curatedApps
                else -> emptyList()
            }
            _uiState.update { it.copy(apps = list) }
        }
    }

    private fun startNowPlayingPolling(fetcher: suspend () -> NowPlayingInfo) {
        nowPlayingJob?.cancel()
        nowPlayingJob = viewModelScope.launch {
            while (isActive) {
                val snap = runCatching { fetcher() }.getOrNull()
                if (snap != null) {
                    _uiState.update { it.copy(nowPlaying = snap) }
                }
                delay(2_500)
            }
        }
    }

    // MARK: - Demo TV Mode & Disconnect

    fun connectDemoTV() {
        disconnectInternal()
        demoVolume = 42
        demoMuted = false
        val demoDevice = TVDevice(
            id = DEMO_DEVICE_ID,
            name = "Demo Living Room TV",
            discoveredName = "Demo Living Room TV",
            address = "127.0.0.1",
            platform = TVPlatform.SAMSUNG,
            model = "Universal Demo TV",
            os = "Demo Mode",
            samsungTokenSaved = true,
            connected = true,
        )
        _uiState.update {
            it.copy(
                isDemoMode = true,
                connectedDevice = demoDevice,
                errorMessage = null,
                nowPlaying = NowPlayingInfo(
                    connected = true,
                    title = "Sample 4K Stream",
                    artist = "Demo Living Room TV",
                    mediaType = "Video",
                    deviceState = "Playing",
                    position = 420,
                    totalTime = 2880,
                    appName = "Apple TV",
                    appId = "com.apple.TVWatchList",
                ),
                apps = demoAppsList,
                statusMessage = "Demo Mode — simulated TV active",
            )
        }
    }

    fun disconnect() {
        disconnectInternal()
        _uiState.update {
            it.copy(
                connectedDevice = null,
                isDemoMode = false,
                nowPlaying = null,
                apps = emptyList(),
                statusMessage = "Disconnected",
            )
        }
        refreshDeviceFlags()
    }

    private fun disconnectInternal() {
        nowPlayingJob?.cancel()
        nowPlayingJob = null
        disconnectClients()
    }

    private fun disconnectClients() {
        rokuClient?.disconnect(); rokuClient = null
        samsungClient?.disconnect(); samsungClient = null
        samsungLegacyClient = null
        lgClient?.disconnect(); lgClient = null
        fireTvClient?.disconnect(); fireTvClient = null
        androidTvClient?.disconnect(); androidTvClient = null
    }

    // MARK: - Commands

    fun sendCommand(action: String) {
        val state = _uiState.value
        if (state.isDemoMode) {
            handleDemoCommand(action)
            return
        }
        val dev = state.connectedDevice ?: run {
            _uiState.update { it.copy(statusMessage = "Select a TV or try Demo TV") }
            return
        }
        viewModelScope.launch {
            try {
                if (action == "turn_on" && dev.macAddress != null) {
                    WakeOnLan.send(dev.macAddress, dev.address)
                    _uiState.update { it.copy(statusMessage = "Sent Wake-on-LAN to ${dev.name}") }
                }
                when (dev.platform) {
                    TVPlatform.ROKU -> rokuClient?.sendCommand(action)
                    TVPlatform.SAMSUNG -> {
                        if (dev.servicePort == 55000) samsungLegacyClient?.sendCommand(action)
                        else samsungClient?.sendCommand(action)
                    }
                    TVPlatform.LG -> lgClient?.sendCommand(action)
                    TVPlatform.FIRE_TV -> fireTvClient?.sendCommand(action)
                    TVPlatform.ANDROID_TV -> androidTvClient?.sendCommand(action)
                    else -> Unit
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Command failed") }
            }
        }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        val state = _uiState.value
        if (state.isDemoMode) {
            _uiState.update { it.copy(statusMessage = "Demo TV: Typed \"$text\"") }
            return
        }
        val dev = state.connectedDevice ?: return
        viewModelScope.launch {
            runCatching {
                when (dev.platform) {
                    TVPlatform.ROKU -> rokuClient?.sendText(text)
                    TVPlatform.SAMSUNG -> samsungClient?.sendText(text)
                    TVPlatform.LG -> lgClient?.sendText(text)
                    TVPlatform.FIRE_TV -> fireTvClient?.sendText(text)
                    TVPlatform.ANDROID_TV -> androidTvClient?.sendText(text)
                    else -> Unit
                }
            }.onFailure { e -> _uiState.update { it.copy(errorMessage = e.message) } }
        }
    }

    fun sendBackspace() {
        val state = _uiState.value
        if (state.isDemoMode) {
            _uiState.update { it.copy(statusMessage = "Demo TV: Backspace") }
            return
        }
        val dev = state.connectedDevice ?: return
        viewModelScope.launch {
            runCatching {
                when (dev.platform) {
                    TVPlatform.ROKU -> rokuClient?.sendBackspace()
                    TVPlatform.LG -> lgClient?.sendBackspace()
                    TVPlatform.FIRE_TV -> fireTvClient?.sendBackspace()
                    TVPlatform.ANDROID_TV -> androidTvClient?.sendBackspace()
                    else -> Unit
                }
            }
        }
    }

    fun seek(seconds: Int) {
        val state = _uiState.value
        val np = state.nowPlaying ?: return
        if (state.isDemoMode) {
            val clamped = seconds.coerceIn(0, np.totalTime ?: seconds)
            _uiState.update { it.copy(nowPlaying = np.copy(position = clamped)) }
        }
    }

    fun launchApp(app: TVApp) {
        val state = _uiState.value
        if (state.isDemoMode) {
            _uiState.update {
                it.copy(
                    nowPlaying = NowPlayingInfo(
                        connected = true,
                        title = "Watching on ${app.name}",
                        artist = "Demo Living Room TV",
                        mediaType = "Video",
                        deviceState = "Playing",
                        position = 0,
                        totalTime = 2400,
                        appName = app.name,
                        appId = app.id,
                    ),
                    statusMessage = "Demo TV: Launched ${app.name}",
                )
            }
            return
        }
        val dev = state.connectedDevice ?: return
        viewModelScope.launch {
            try {
                when (dev.platform) {
                    TVPlatform.ROKU -> rokuClient?.launchApp(app.id)
                    TVPlatform.SAMSUNG -> samsungClient?.launchApp(app.id)
                    TVPlatform.LG -> lgClient?.launchApp(app.id)
                    TVPlatform.FIRE_TV -> fireTvClient?.launchApp(app.id)
                    TVPlatform.ANDROID_TV -> androidTvClient?.launchApp(app.id)
                    else -> Unit
                }
                _uiState.update { it.copy(statusMessage = "Launched ${app.name}") }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Failed to launch ${app.name}: ${e.message}") }
            }
        }
    }

    // MARK: - Device Groups, Custom Names & Hide/Show Hidden

    fun renameDeviceGroup(subnetKey: String, customName: String) {
        val trimmed = customName.trim()
        store.setCustomGroupName(trimmed.ifEmpty { null }, subnetKey)
        rebuildGroups()
        _uiState.update {
            it.copy(statusMessage = if (trimmed.isEmpty()) "Reset group name to default" else "Renamed group to $trimmed")
        }
    }

    fun renameDevice(device: TVDevice, customName: String) {
        val trimmed = customName.trim()
        store.setCustomDeviceName(trimmed.ifEmpty { null }, device.id)
        refreshDeviceFlags()
        _uiState.update {
            it.copy(statusMessage = if (trimmed.isEmpty()) "Reset TV name to ${device.originalName}" else "Renamed TV to $trimmed")
        }
    }

    fun hideDevice(device: TVDevice) {
        if (_uiState.value.connectedDevice?.id == device.id) {
            disconnect()
        }
        store.hideDevice(device.id)
        store.forgetCachedDevice(device.id)
        _uiState.update {
            it.copy(
                devices = it.devices.filterNot { d -> d.id == device.id },
                hiddenDeviceCount = store.hiddenDeviceIds.size,
                statusMessage = "Hidden ${device.name}",
            )
        }
        rebuildGroups()
    }

    fun unhideAllDevices() {
        store.unhideAllDevices()
        _uiState.update {
            it.copy(hiddenDeviceCount = 0, statusMessage = "Restored hidden devices — rescanning...")
        }
        scanDevices()
    }

    private fun refreshDeviceFlags() {
        val activeId = _uiState.value.connectedDevice?.id
        val refreshed = _uiState.value.devices.map { dev ->
            val stored = store.credentials(dev.id)
            val custom = store.customDeviceName(dev.id)
            dev.copy(
                name = custom ?: dev.originalName,
                isCustomName = custom != null,
                samsungTokenSaved = stored?.samsungToken != null,
                fireTVTokenSaved = stored?.fireTVClientToken != null,
                lgClientKeySaved = stored?.lgClientKey != null,
                androidTVPaired = stored?.androidTVPaired == true,
                fireTVUseADB = stored?.fireTVUseADB ?: dev.fireTVUseADB,
                connected = activeId == dev.id,
            )
        }.sortedBy { it.name.lowercase() }
        _uiState.update {
            it.copy(
                devices = refreshed,
                connectedDevice = refreshed.firstOrNull { d -> d.id == activeId } ?: it.connectedDevice,
            )
        }
        rebuildGroups()
    }

    private fun rebuildGroups() {
        val groups = TVDeviceGroup.groupDevices(
            devices = _uiState.value.devices,
            activeSubnets = activeSubnets,
            customNames = store.groupMetadata.customNames,
            detectedNetworkNames = store.groupMetadata.detectedNetworkNames,
        )
        _uiState.update { it.copy(deviceGroups = groups) }
    }

    private fun handleDemoCommand(action: String) {
        val np = _uiState.value.nowPlaying
        when (action) {
            "play_pause", "play", "pause" -> {
                val nextState = if (np?.deviceState == "Playing") "Paused" else "Playing"
                _uiState.update {
                    it.copy(nowPlaying = np?.copy(deviceState = nextState), statusMessage = "Demo TV: $nextState")
                }
            }
            "volume_up" -> {
                demoMuted = false
                demoVolume = (demoVolume + 4).coerceAtMost(100)
                _uiState.update { it.copy(statusMessage = "Demo TV: Volume $demoVolume%") }
            }
            "volume_down" -> {
                demoMuted = false
                demoVolume = (demoVolume - 4).coerceAtLeast(0)
                _uiState.update { it.copy(statusMessage = "Demo TV: Volume $demoVolume%") }
            }
            "mute" -> {
                demoMuted = !demoMuted
                _uiState.update { it.copy(statusMessage = if (demoMuted) "Demo TV: Muted" else "Demo TV: Unmuted ($demoVolume%)") }
            }
            "skip_forward" -> {
                seek((np?.position ?: 0) + 15)
                _uiState.update { it.copy(statusMessage = "Demo TV: Skip +15s") }
            }
            "skip_backward" -> {
                seek((np?.position ?: 0) - 15)
                _uiState.update { it.copy(statusMessage = "Demo TV: Skip −15s") }
            }
            "turn_off" -> _uiState.update { it.copy(statusMessage = "Demo TV: Sleep sent") }
            "turn_on" -> _uiState.update { it.copy(statusMessage = "Demo TV: Wake sent") }
            else -> _uiState.update { it.copy(statusMessage = "Demo TV: ${action.replace('_', ' ')}") }
        }
    }

    private fun CachedTVDevice.toEndpoint() = DiscoveredEndpoint(
        name = name,
        host = host,
        platform = platform,
        model = model,
        os = os,
        deviceId = deviceId,
        companionPort = companionPort,
        airplayPort = airplayPort,
        servicePort = servicePort,
        macAddress = macAddress,
        adbAvailable = adbAvailable,
    )
}
