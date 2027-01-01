package com.americandigitalservices.danstvremote.state

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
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
import com.americandigitalservices.danstvremote.protocol.apple.AirPlayMrpClient
import com.americandigitalservices.danstvremote.protocol.apple.CompanionClient
import com.americandigitalservices.danstvremote.protocol.audio.AudioDeviceDispatcher
import com.americandigitalservices.danstvremote.protocol.audio.SonosClient
import com.americandigitalservices.danstvremote.protocol.brands.HisenseVidaaClient
import com.americandigitalservices.danstvremote.protocol.brands.PanasonicVieraClient
import com.americandigitalservices.danstvremote.protocol.brands.PhilipsTvClient
import com.americandigitalservices.danstvremote.protocol.brands.SharpAquosClient
import com.americandigitalservices.danstvremote.protocol.brands.SonyBraviaClient
import com.americandigitalservices.danstvremote.protocol.brands.VestelTvClient
import com.americandigitalservices.danstvremote.protocol.brands.VizioTvClient
import com.americandigitalservices.danstvremote.protocol.common.AdbAuthorizationPendingException
import com.americandigitalservices.danstvremote.protocol.common.WakeOnLan
import com.americandigitalservices.danstvremote.protocol.firetv.FireTvClient
import com.americandigitalservices.danstvremote.protocol.lg.LgNetCastClient
import com.americandigitalservices.danstvremote.protocol.lg.LgTvClient
import com.americandigitalservices.danstvremote.protocol.roku.RokuTvClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungEncryptedClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungLegacyClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungTvClient
import com.americandigitalservices.danstvremote.storage.AppIconRepository
import com.americandigitalservices.danstvremote.storage.AppUpdateChecker
import com.americandigitalservices.danstvremote.storage.CredentialStore
import com.americandigitalservices.danstvremote.storage.UpdateCheckState
import com.americandigitalservices.danstvremote.storage.WatchSyncBundle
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
    APPLE_TV_PIN(
        title = "Pair Apple TV",
        subtitle = "Enter the 4-digit PIN displayed on your Apple TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    APPLE_TV_AIRPLAY_PIN(
        title = "Enable Apple TV Now Playing",
        subtitle = "Enter the 4-digit AirPlay PIN on your Apple TV for live Now Playing, artwork & scrubbing.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    SAMSUNG_ALLOW(
        title = "Allow on Samsung TV",
        subtitle = "Select \"Allow\" on your Samsung TV screen using the TV remote. Your token saves automatically.",
        requiresPinInput = false,
    ),
    SAMSUNG_PIN(
        title = "Pair Samsung Smart TV",
        subtitle = "Enter the 4-digit SmartView PIN displayed on your Samsung TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    LG_ACCEPT(
        title = "Accept on LG webOS TV",
        subtitle = "Select \"Yes\" / \"Accept\" on your LG TV screen to authorize this remote.",
        requiresPinInput = false,
    ),
    LG_NETCAST_PIN(
        title = "Pair LG NetCast TV",
        subtitle = "Enter the 6-digit pairing key displayed on your LG NetCast TV.",
        requiresPinInput = true,
        pinPlaceholder = "000000",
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
    ANDROID_TV_PIN(
        title = "Pair Google TV / Android TV",
        subtitle = "Enter the 6-character hex code displayed on your TV screen (0–9, A–F).",
        requiresPinInput = true,
        pinPlaceholder = "A1B2C3",
    ),
    ANDROID_TV_ADB(
        title = "Authorize Google TV (ADB)",
        subtitle = "Check \"Always allow\" and select OK on your Google TV screen.",
        requiresPinInput = false,
    ),
    VIZIO_PIN(
        title = "Pair Vizio SmartCast TV",
        subtitle = "Enter the 4-digit PIN shown at the top of your Vizio TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    SONY_PSK(
        title = "Pair Sony Bravia TV",
        subtitle = "Enter the 4-digit PIN shown on your TV, or your IP Control Pre-Shared Key (PSK).",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    HISENSE_PIN(
        title = "Pair Hisense VIDAA TV",
        subtitle = "Enter the 4-digit PIN displayed on your Hisense TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    PHILIPS_PIN(
        title = "Pair Philips JointSpace TV",
        subtitle = "Enter the 4-digit PIN displayed on your Philips TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    PANASONIC_PIN(
        title = "Pair Panasonic VIERA TV",
        subtitle = "Enter the 4-digit PIN displayed on your Panasonic TV screen.",
        requiresPinInput = true,
        pinPlaceholder = "0000",
    ),
    SHARP_LOGIN(
        title = "Sharp Aquos Login",
        subtitle = "Enter your TV's IP Control credentials as username:password (from AQUOS Remote settings).",
        requiresPinInput = true,
        pinPlaceholder = "admin:password",
    ),
}

enum class TouchSensitivity(val label: String, val multiplier: Float) {
    SLOW("Slow", 0.65f),
    MEDIUM("Medium", 1.0f),
    FAST("Fast", 1.5f),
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
    val appIconPaths: Map<String, String> = emptyMap(),
    val isDemoMode: Boolean = false,
    val hardwareVolumeKeysEnabled: Boolean = true,
    val touchSensitivity: TouchSensitivity = TouchSensitivity.MEDIUM,
    val appleTvKeyboardFocused: Boolean = false,
    val updateCheckState: UpdateCheckState = UpdateCheckState.Idle,
    val linkedAudioByTvId: Map<String, String> = emptyMap(),
    val pairingDevice: TVDevice? = null,
    val pairingTarget: PairingTarget? = null,
    val isSubmittingPin: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val availableAudioDevices: List<TVDevice>
        get() = devices.filter { it.platform.isAudioDevice }

    val linkedAudioDeviceForConnectedTV: TVDevice?
        get() {
            val tv = connectedDevice ?: return null
            if (tv.platform.isAudioDevice) return null
            val audioId = linkedAudioByTvId[tv.id] ?: return null
            return devices.firstOrNull { it.id == audioId && it.platform.isAudioDevice }
        }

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
        private const val KEY_HARDWARE_VOLUME_KEYS = "hardwareVolumeKeysEnabled"
        private const val KEY_TOUCH_SENSITIVITY = "touchSensitivity"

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
    private val iconRepo = AppIconRepository(application.cacheDir)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Application.MODE_PRIVATE)

    private var activeSubnets: Set<String> = DeviceDiscovery.localPrivateSubnetPrefixes(application)
    private var demoVolume = 42
    private var demoMuted = false

    // Active platform clients
    private var companionClient: CompanionClient? = null
    private var airPlayMrpClient: AirPlayMrpClient? = null
    private var rokuClient: RokuTvClient? = null
    private var samsungClient: SamsungTvClient? = null
    private var samsungEncryptedClient: SamsungEncryptedClient? = null
    private var samsungLegacyClient: SamsungLegacyClient? = null
    private var lgClient: LgTvClient? = null
    private var lgNetCastClient: LgNetCastClient? = null
    private var fireTvClient: FireTvClient? = null
    private var androidTvClient: AndroidTvClient? = null
    private var vizioClient: VizioTvClient? = null
    private var sonyClient: SonyBraviaClient? = null
    private var hisenseClient: HisenseVidaaClient? = null
    private var philipsClient: PhilipsTvClient? = null
    private var panasonicClient: PanasonicVieraClient? = null
    private var vestelClient: VestelTvClient? = null
    private var sharpClient: SharpAquosClient? = null

    // Pairing clients
    private var pairingAppleClient: CompanionClient? = null
    private var pairingAirPlayClient: AirPlayMrpClient? = null
    private var pairingSamsungEncryptedClient: SamsungEncryptedClient? = null
    private var pairingLgNetCastClient: LgNetCastClient? = null
    private var pairingFireClient: FireTvClient? = null
    private var pairingAndroidTvClient: AndroidTvClient? = null
    private var pairingVizioClient: VizioTvClient? = null
    private var pairingSonyClient: SonyBraviaClient? = null
    private var pairingHisenseClient: HisenseVidaaClient? = null
    private var pairingPhilipsClient: PhilipsTvClient? = null
    private var pairingPanasonicClient: PanasonicVieraClient? = null
    private var pairingSharpClient: SharpAquosClient? = null
    private var pairingJob: Job? = null
    private var nowPlayingJob: Job? = null
    private var appleTvTickerJob: Job? = null
    private var iconLoadJob: Job? = null
    private var lastTouchSendMs: Long = 0L
    private var touchX: Int = 500
    private var touchY: Int = 500
    private var discreteAccumX: Float = 0f
    private var discreteAccumY: Float = 0f

    private val _uiState = MutableStateFlow(
        RemoteUiState(
            hiddenDeviceCount = store.hiddenDeviceIds.size,
            linkedAudioByTvId = store.linkedAudioByTvId,
            hardwareVolumeKeysEnabled = prefs.getBoolean(KEY_HARDWARE_VOLUME_KEYS, true),
            touchSensitivity = TouchSensitivity.entries.firstOrNull {
                it.name == prefs.getString(KEY_TOUCH_SENSITIVITY, TouchSensitivity.MEDIUM.name)
            } ?: TouchSensitivity.MEDIUM,
        )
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
                macAddress = ep.macAddress
                    ?: stored?.samsungMac ?: stored?.fireTVMac ?: stored?.lgMac
                    ?: stored?.sonyMac ?: stored?.philipsMac ?: stored?.panasonicMac
                    ?: stored?.vestelMac ?: stored?.hisenseMac,
                companionPaired = stored?.companion != null,
                airplayPaired = stored?.airplay != null,
                samsungTokenSaved = stored?.samsungToken != null,
                fireTVTokenSaved = stored?.fireTVClientToken != null,
                lgClientKeySaved = stored?.lgClientKey != null,
                androidTVPaired = stored?.androidTVPaired == true,
                vizioTokenSaved = stored?.vizioAuthToken != null,
                sonyPaired = stored?.sonyPSK != null || stored?.sonyCookie != null,
                hisensePaired = stored?.hisenseClientId != null,
                philipsPaired = stored?.philipsUsername != null,
                panasonicPaired = stored?.panasonicAppId != null,
                sharpPaired = stored?.sharpUsername != null,
                adbAvailable = ep.adbAvailable,
                fireTVUseADB = stored?.fireTVUseADB ?: defaultFireAdb,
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

    fun setHardwareVolumeKeysEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HARDWARE_VOLUME_KEYS, enabled).apply()
        _uiState.update { it.copy(hardwareVolumeKeysEnabled = enabled) }
    }

    fun setTouchSensitivity(sensitivity: TouchSensitivity) {
        prefs.edit().putString(KEY_TOUCH_SENSITIVITY, sensitivity.name).apply()
        _uiState.update { it.copy(touchSensitivity = sensitivity) }
    }

    private fun currentAppVersionName(): String = runCatching {
        val app = getApplication<Application>()
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, 0)
        }
        info.versionName ?: "1.16.1"
    }.getOrDefault("1.16.1")

    fun checkForUpdates() {
        viewModelScope.launch {
            _uiState.update { it.copy(updateCheckState = UpdateCheckState.Checking) }
            val result = AppUpdateChecker.checkLatestRelease(currentAppVersionName())
            _uiState.update { it.copy(updateCheckState = result) }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun exportWatchSyncBundle(): WatchSyncBundle {
        val lastId = _uiState.value.connectedDevice?.id?.takeIf { it != DEMO_DEVICE_ID }
            ?: prefs.getString(KEY_LAST_DEVICE_ID, null)
        return store.exportSyncBundle(lastConnectedDeviceId = lastId)
    }

    fun importWatchSyncBundle(bundle: WatchSyncBundle): Int {
        val imported = store.importSyncBundle(bundle)
        bundle.lastConnectedDeviceId?.let { lastId ->
            prefs.edit().putString(KEY_LAST_DEVICE_ID, lastId).apply()
        }
        _uiState.update {
            it.copy(
                linkedAudioByTvId = store.linkedAudioByTvId,
                hiddenDeviceCount = store.hiddenDeviceIds.size,
                statusMessage = if (imported == 1) "Synced 1 TV from phone" else "Synced $imported TVs from phone",
            )
        }
        viewModelScope.launch {
            scanDevicesSuspend()
            val targetId = bundle.lastConnectedDeviceId
            val target = _uiState.value.devices.firstOrNull { it.id == targetId && it.paired }
                ?: _uiState.value.devices.firstOrNull { it.paired }
            if (target != null) {
                connect(target)
            }
        }
        return imported
    }

    /** Called on Activity.onResume() to transparently restore dropped sockets after tablet sleep. */
    fun reconnectIfNeeded() {
        val state = _uiState.value
        if (state.isDemoMode || state.isConnecting) return
        val dev = state.connectedDevice ?: return
        val needsReconnect = when (dev.platform) {
            TVPlatform.APPLE_TV -> companionClient?.isConnected != true ||
                (dev.airplayPaired && airPlayMrpClient?.isConnected != true)
            TVPlatform.SAMSUNG -> when {
                dev.servicePort == 55000 -> false
                dev.servicePort == 8000 -> samsungEncryptedClient?.isConnected != true
                else -> samsungClient?.isConnected != true
            }
            TVPlatform.LG -> dev.servicePort != 8080 && lgClient?.isConnected != true
            TVPlatform.ANDROID_TV -> !dev.fireTVUseADB && androidTvClient?.isConnected != true
            TVPlatform.HISENSE -> hisenseClient?.isConnected != true
            else -> false
        }
        if (needsReconnect) {
            viewModelScope.launch {
                reconnectSilently(dev)
            }
        }
    }

    private suspend fun reconnectSilently(dev: TVDevice): Boolean = runCatching {
        val stored = store.credentials(dev.id)
        when (dev.platform) {
            TVPlatform.APPLE_TV -> {
                if (companionClient?.isConnected != true) {
                    val creds = stored?.companion ?: return false
                    val c = CompanionClient(dev.address, dev.companionPort.takeIf { it > 0 } ?: 49153)
                    c.connect(creds)
                    companionClient?.disconnect()
                    companionClient = c
                }
                if (dev.airplayPaired && airPlayMrpClient?.isConnected != true) {
                    stored?.airplay?.let { connectAppleTvAirPlayMrp(dev, it) }
                }
                true
            }
            TVPlatform.SAMSUNG -> {
                val tok = stored?.samsungToken ?: return false
                if (dev.servicePort == 8000 || SamsungEncryptedClient.isEncryptedToken(tok)) {
                    val dec = SamsungEncryptedClient.decodeStoredCredential(tok) ?: return false
                    val c = SamsungEncryptedClient(dev.address)
                    c.connect(dec.first, dec.second)
                    samsungEncryptedClient?.disconnect()
                    samsungEncryptedClient = c
                } else {
                    val c = SamsungTvClient(dev.address, dev.servicePort.takeIf { it > 0 } ?: 8002)
                    c.connect(tok.takeIf { it != "approved" }, timeoutMs = 8_000)
                    samsungClient?.disconnect()
                    samsungClient = c
                }
                true
            }
            TVPlatform.LG -> {
                val key = stored?.lgClientKey ?: return false
                val c = LgTvClient(dev.address, dev.servicePort.takeIf { it > 0 } ?: 3001)
                c.connect(key, timeoutMs = 8_000)
                lgClient?.disconnect()
                lgClient = c
                true
            }
            TVPlatform.ANDROID_TV -> {
                if (dev.fireTVUseADB) return false
                val c = AndroidTvClient(dev.address, remotePort = dev.servicePort.takeIf { it > 0 } ?: 6466, keyDir = configDir)
                c.connectNative()
                androidTvClient?.disconnect()
                androidTvClient = c
                true
            }
            TVPlatform.HISENSE -> {
                val cid = stored?.hisenseClientId ?: return false
                val c = HisenseVidaaClient(dev.address, dev.servicePort.takeIf { it > 0 } ?: 36669, cid)
                c.connect()
                hisenseClient?.disconnect()
                hisenseClient = c
                true
            }
            else -> false
        }
    }.getOrDefault(false)

    // MARK: - Connect & Pairing

    fun connect(device: TVDevice) {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null) }
            when (device.platform) {
                TVPlatform.APPLE_TV -> connectAppleTv(device)
                TVPlatform.ROKU -> connectRoku(device)
                TVPlatform.SAMSUNG -> connectSamsung(device)
                TVPlatform.LG -> connectLg(device)
                TVPlatform.FIRE_TV -> connectFireTv(device)
                TVPlatform.ANDROID_TV -> connectAndroidTv(device)
                TVPlatform.VIZIO -> connectVizio(device)
                TVPlatform.SONY -> connectSony(device)
                TVPlatform.PHILIPS -> connectPhilips(device)
                TVPlatform.PANASONIC -> connectPanasonic(device)
                TVPlatform.VESTEL -> connectVestel(device)
                TVPlatform.SHARP -> connectSharp(device)
                TVPlatform.HISENSE -> connectHisense(device)
                TVPlatform.DENON_MARANTZ, TVPlatform.YAMAHA, TVPlatform.SONOS,
                TVPlatform.ONKYO_PIONEER, TVPlatform.SAMSUNG_SOUNDBAR, TVPlatform.LG_SOUNDBAR ->
                    connectAudioDevice(device)
            }
        }
    }

    fun setLinkedAudioDevice(audioDeviceId: String?, tvDeviceId: String) {
        store.setLinkedAudioDeviceId(audioDeviceId, tvDeviceId)
        val audio = audioDeviceId?.let { id -> _uiState.value.devices.firstOrNull { it.id == id } }
        _uiState.update {
            it.copy(
                linkedAudioByTvId = store.linkedAudioByTvId,
                statusMessage = if (audio != null) "Volume routed to ${audio.name}" else "Volume routed to TV",
            )
        }
    }

    private suspend fun connectAudioDevice(device: TVDevice) {
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, errorMessage = null) }
        val connected = device.copy(connected = true)
        prefs.edit().putString(KEY_LAST_DEVICE_ID, device.id).apply()
        store.rememberDevice(
            CachedTVDevice(
                deviceId = device.id,
                name = device.originalName,
                host = device.address,
                platform = device.platform,
                model = device.model,
                os = device.os,
                servicePort = device.servicePort,
                macAddress = device.macAddress,
            )
        )
        val np = if (device.platform == TVPlatform.SONOS) {
            runCatching {
                SonosClient(device.address, device.servicePort.takeIf { it > 0 } ?: 1400, device.id).fetchNowPlaying()
            }.getOrNull()
        } else null
        _uiState.update {
            it.copy(
                isConnecting = false,
                isDemoMode = false,
                connectedDevice = connected,
                nowPlaying = np,
                apps = emptyList(),
                statusMessage = "Connected to ${device.name} (${device.platform.shortBadge})",
            )
        }
    }

    fun startPairing(device: TVDevice) {
        when (device.platform) {
            TVPlatform.APPLE_TV -> startAppleTvPinPairing(device)
            TVPlatform.ROKU, TVPlatform.VESTEL -> connect(device)
            TVPlatform.SAMSUNG -> {
                if (device.servicePort == 8000) startSamsungEncryptedPinPairing(device)
                else startSamsungAllowPairing(device)
            }
            TVPlatform.LG -> {
                if (device.servicePort == 8080) startLgNetCastPinPairing(device)
                else startLgAcceptPairing(device)
            }
            TVPlatform.FIRE_TV -> {
                if (device.fireTVUseADB) connect(device) else startFireTvPinPairing(device)
            }
            TVPlatform.ANDROID_TV -> {
                if (device.fireTVUseADB) connect(device) else startAndroidTvNativePinPairing(device)
            }
            TVPlatform.VIZIO -> startVizioPinPairing(device)
            TVPlatform.SONY -> startSonyPairing(device)
            TVPlatform.PHILIPS -> {
                if (device.servicePort == 1926) startPhilipsPinPairing(device) else connect(device)
            }
            TVPlatform.PANASONIC -> {
                if (device.os.contains("PIN")) startPanasonicPinPairing(device) else connect(device)
            }
            TVPlatform.SHARP -> {
                if (device.os.contains("Login")) startSharpLoginPairing(device) else connect(device)
            }
            TVPlatform.HISENSE -> startHisensePinPairing(device)
            TVPlatform.DENON_MARANTZ, TVPlatform.YAMAHA, TVPlatform.SONOS,
            TVPlatform.ONKYO_PIONEER, TVPlatform.SAMSUNG_SOUNDBAR, TVPlatform.LG_SOUNDBAR -> connect(device)
        }
    }

    fun startAppleTvAirPlayPairing() {
        val device = _uiState.value.connectedDevice ?: return
        if (device.platform != TVPlatform.APPLE_TV) return
        cancelPairing()
        // First try 1-PIN credential reuse with existing Companion credentials (matches macOS/iOS)
        val stored = store.credentials(device.id)
        val companionCreds = stored?.companion
        if (companionCreds != null && stored.airplay == null) {
            pairingJob = viewModelScope.launch {
                _uiState.update { it.copy(statusMessage = "Connecting Now Playing...", errorMessage = null) }
                val reused = connectAppleTvAirPlayMrpSuspend(device, companionCreds)
                if (reused) {
                    _uiState.update { it.copy(statusMessage = "Connected to ${device.name} (Remote + Now Playing)") }
                    return@launch
                }
                // Fallback to explicit 4-digit AirPlay PIN pairing if tvOS requires separate AirPlay auth
                beginAirPlayPinSheet(device)
            }
            return
        }
        beginAirPlayPinSheet(device)
    }

    private fun beginAirPlayPinSheet(device: TVDevice) {
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.APPLE_TV_AIRPLAY_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = AirPlayMrpClient(device.address, device.airplayPort.takeIf { it > 0 } ?: 7000)
            pairingAirPlayClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                client.disconnect()
                pairingAirPlayClient = null
                _uiState.update {
                    it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "AirPlay pairing failed")
                }
            }
        }
    }

    private suspend fun connectAppleTv(device: TVDevice) {
        val stored = store.credentials(device.id)
        val creds = stored?.companion
        if (creds == null) {
            startAppleTvPinPairing(device)
            return
        }
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = CompanionClient(device.address, device.companionPort.takeIf { it > 0 } ?: 49153)
        try {
            client.connect(creds)
            companionClient = client
            finalizeConnection(device, "Connected to ${device.name}")
            refreshApps(device)
            // Reuse Companion credentials for AirPlay/MRP automatically (1-PIN flow matching macOS/iOS)
            val apCreds = stored.airplay ?: creds
            connectAppleTvAirPlayMrp(device, apCreds)
        } catch (e: Exception) {
            client.disconnect()
            val msg = e.message.orEmpty()
            if (msg.contains("re-pair", ignoreCase = true) || msg.contains("identity", ignoreCase = true)) {
                store.removeCredentials(device.id)
                refreshDeviceFlags()
                _uiState.update { it.copy(isConnecting = false, statusMessage = "Stale Apple TV pairing cleared — re-pairing...") }
                startAppleTvPinPairing(device)
            } else {
                _uiState.update { it.copy(isConnecting = false, errorMessage = msg.ifBlank { "Apple TV connect failed" }) }
            }
        }
    }

    private fun connectAppleTvAirPlayMrp(device: TVDevice, apCreds: com.americandigitalservices.danstvremote.protocol.apple.HapCredentials) {
        viewModelScope.launch {
            connectAppleTvAirPlayMrpSuspend(device, apCreds)
        }
    }

    private suspend fun connectAppleTvAirPlayMrpSuspend(
        device: TVDevice,
        apCreds: com.americandigitalservices.danstvremote.protocol.apple.HapCredentials,
    ): Boolean {
        airPlayMrpClient?.disconnect()
        val mrp = AirPlayMrpClient(
            host = device.address,
            port = device.airplayPort.takeIf { it > 0 } ?: 7000,
            onNowPlaying = { np -> _uiState.update { it.copy(nowPlaying = np) } },
            onKeyboardFocusChange = { focused -> _uiState.update { it.copy(appleTvKeyboardFocused = focused) } },
        )
        airPlayMrpClient = mrp
        val ok = runCatching { mrp.connect(apCreds) }.isSuccess
        if (ok) {
            val currentStored = store.credentials(device.id)
            if (currentStored != null && currentStored.airplay == null) {
                store.setCredentials(currentStored.copy(airplay = apCreds), device.id)
            }
            _uiState.update { st ->
                st.copy(
                    connectedDevice = if (st.connectedDevice?.id == device.id) {
                        st.connectedDevice.copy(airplayPaired = true)
                    } else st.connectedDevice,
                )
            }
            refreshDeviceFlags()
            startAppleTvNowPlayingTicker()
        } else {
            mrp.disconnect()
            if (airPlayMrpClient === mrp) airPlayMrpClient = null
        }
        return ok
    }

    private fun startAppleTvNowPlayingTicker() {
        appleTvTickerJob?.cancel()
        appleTvTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000)
                val mrp = airPlayMrpClient ?: break
                if (mrp.isConnected && _uiState.value.nowPlaying?.deviceState == "Playing") {
                    _uiState.update { it.copy(nowPlaying = mrp.buildNowPlayingSnapshot()) }
                }
            }
        }
    }

    private fun startAppleTvPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.APPLE_TV_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = CompanionClient(device.address, device.companionPort.takeIf { it > 0 } ?: 49153)
            pairingAppleClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                client.disconnect()
                pairingAppleClient = null
                _uiState.update {
                    it.copy(
                        pairingDevice = null,
                        pairingTarget = null,
                        errorMessage = e.message ?: "Could not start Apple TV pairing",
                    )
                }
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
        if (device.servicePort == 8000 || SamsungEncryptedClient.isEncryptedToken(token)) {
            val decoded = SamsungEncryptedClient.decodeStoredCredential(token)
            if (decoded == null) {
                startSamsungEncryptedPinPairing(device)
                return
            }
            disconnectInternal()
            _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
            val client = SamsungEncryptedClient(device.address)
            try {
                client.connect(decoded.first, decoded.second)
                samsungEncryptedClient = client
                finalizeConnection(device, "Connected to ${device.name}")
                updateAppsAndLoadIcons(SamsungTvClient.curatedApps)
            } catch (e: Exception) {
                client.disconnect()
                _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Samsung H/J connect failed") }
            }
            return
        }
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
            updateAppsAndLoadIcons(SamsungTvClient.curatedApps)
            viewModelScope.launch {
                val liveApps = runCatching { client.fetchApps() }.getOrDefault(emptyList())
                if (liveApps.isNotEmpty() && _uiState.value.connectedDevice?.id == device.id) {
                    updateAppsAndLoadIcons(liveApps)
                }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Samsung connect failed") }
        }
    }

    private fun startSamsungEncryptedPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.SAMSUNG_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = SamsungEncryptedClient(device.address)
            pairingSamsungEncryptedClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                pairingSamsungEncryptedClient = null
                _uiState.update {
                    it.copy(
                        pairingDevice = null,
                        pairingTarget = null,
                        errorMessage = e.message ?: "Could not open PIN screen on Samsung TV",
                    )
                }
            }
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
                updateAppsAndLoadIcons(SamsungTvClient.curatedApps)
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
        if (device.servicePort == 8080) {
            if (key == null) {
                startLgNetCastPinPairing(device)
                return
            }
            disconnectInternal()
            _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
            val nc = LgNetCastClient(device.address, 8080)
            try {
                nc.connect(key)
                lgNetCastClient = nc
                finalizeConnection(device, "Connected to ${device.name}")
            } catch (e: Exception) {
                _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "LG NetCast connect failed") }
            }
            return
        }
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

    private fun startLgNetCastPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.LG_NETCAST_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val nc = LgNetCastClient(device.address, 8080)
            pairingLgNetCastClient = nc
            try {
                nc.startPairing()
            } catch (e: Exception) {
                pairingLgNetCastClient = null
                _uiState.update {
                    it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "LG NetCast pairing failed")
                }
            }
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
        val minLen = when (target) {
            PairingTarget.SONY_PSK, PairingTarget.SHARP_LOGIN -> 1
            PairingTarget.ANDROID_TV_PIN -> 6
            else -> 4
        }
        if (cleaned.length < minLen) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingPin = true, errorMessage = null) }
            try {
                when (target) {
                    PairingTarget.APPLE_TV_PIN -> {
                        val client = pairingAppleClient
                            ?: CompanionClient(device.address, device.companionPort.takeIf { it > 0 } ?: 49153)
                        val creds = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.APPLE_TV,
                                companion = creds,
                            ),
                            device.id,
                        )
                        pairingAppleClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        connectAppleTv(device)
                    }
                    PairingTarget.APPLE_TV_AIRPLAY_PIN -> {
                        val client = pairingAirPlayClient
                            ?: AirPlayMrpClient(device.address, device.airplayPort.takeIf { it > 0 } ?: 7000)
                        val creds = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.APPLE_TV,
                                airplay = creds,
                            ),
                            device.id,
                        )
                        pairingAirPlayClient = null
                        _uiState.update {
                            it.copy(
                                isSubmittingPin = false,
                                pairingDevice = null,
                                pairingTarget = null,
                                statusMessage = "Apple TV Now Playing enabled",
                            )
                        }
                        refreshDeviceFlags()
                        connectAppleTvAirPlayMrp(device, creds)
                    }
                    PairingTarget.SAMSUNG_PIN -> {
                        val client = pairingSamsungEncryptedClient ?: SamsungEncryptedClient(device.address)
                        val (sid, ctxKey) = client.finishPairing(cleaned)
                        val encoded = SamsungEncryptedClient.encodeStoredCredential(sid, ctxKey)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.SAMSUNG,
                                samsungToken = encoded,
                                samsungMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingSamsungEncryptedClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        client.connect(sid, ctxKey)
                        samsungEncryptedClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                        updateAppsAndLoadIcons(SamsungTvClient.curatedApps)
                    }
                    PairingTarget.LG_NETCAST_PIN -> {
                        val nc = pairingLgNetCastClient ?: LgNetCastClient(device.address, 8080)
                        val key = nc.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.LG,
                                lgClientKey = key,
                                lgMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingLgNetCastClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        lgNetCastClient = nc
                        finalizeConnection(device, "Connected to ${device.name}")
                    }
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
                    PairingTarget.ANDROID_TV_PIN -> {
                        val client = pairingAndroidTvClient ?: AndroidTvClient(device.address, keyDir = configDir)
                        client.finishNativePairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.ANDROID_TV,
                                androidTVPaired = true,
                                fireTVUseADB = false,
                            ),
                            device.id,
                        )
                        pairingAndroidTvClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        connectAndroidTv(device.copy(androidTVPaired = true, fireTVUseADB = false))
                    }
                    PairingTarget.VIZIO_PIN -> {
                        val client = pairingVizioClient ?: VizioTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 7345)
                        val authTok = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.VIZIO,
                                vizioAuthToken = authTok,
                            ),
                            device.id,
                        )
                        pairingVizioClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        vizioClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                    }
                    PairingTarget.SONY_PSK -> {
                        val client = pairingSonyClient ?: SonyBraviaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 80)
                        val (cookie, psk) = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.SONY,
                                sonyCookie = cookie,
                                sonyPSK = psk,
                                sonyMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingSonyClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        sonyClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                        refreshApps(device)
                    }
                    PairingTarget.HISENSE_PIN -> {
                        val client = pairingHisenseClient ?: HisenseVidaaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 36669)
                        val cid = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.HISENSE,
                                hisenseClientId = cid,
                                hisenseMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingHisenseClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        hisenseClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                        updateAppsAndLoadIcons(HisenseVidaaClient.curatedApps)
                    }
                    PairingTarget.PHILIPS_PIN -> {
                        val client = pairingPhilipsClient ?: PhilipsTvClient(device.address, 1926, apiVersion = 6)
                        val (user, pass) = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.PHILIPS,
                                philipsUsername = user,
                                philipsPassword = pass,
                                philipsMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingPhilipsClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        philipsClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                        refreshApps(device)
                    }
                    PairingTarget.PANASONIC_PIN -> {
                        val client = pairingPanasonicClient ?: PanasonicVieraClient(device.address, device.servicePort.takeIf { it > 0 } ?: 55000)
                        val (appId, encKey) = client.finishPairing(cleaned)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.PANASONIC,
                                panasonicAppId = appId,
                                panasonicEncKey = encKey,
                                panasonicMac = device.macAddress,
                            ),
                            device.id,
                        )
                        pairingPanasonicClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        panasonicClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
                    }
                    PairingTarget.SHARP_LOGIN -> {
                        val (user, pass) = SharpAquosClient.parseCredentialInput(cleaned)
                        val client = pairingSharpClient ?: SharpAquosClient(device.address, device.servicePort.takeIf { it > 0 } ?: 10002)
                        client.verifyCredentials(user, pass)
                        store.setCredentials(
                            (store.credentials(device.id) ?: StoredDeviceCredentials()).copy(
                                platform = TVPlatform.SHARP,
                                sharpUsername = user,
                                sharpPassword = pass,
                            ),
                            device.id,
                        )
                        pairingSharpClient = null
                        _uiState.update { it.copy(isSubmittingPin = false, pairingDevice = null, pairingTarget = null) }
                        disconnectInternal()
                        sharpClient = client
                        finalizeConnection(device, "Connected to ${device.name}")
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
        pairingAppleClient?.disconnect(); pairingAppleClient = null
        pairingAirPlayClient?.disconnect(); pairingAirPlayClient = null
        pairingSamsungEncryptedClient?.let { client ->
            viewModelScope.launch { client.closePinPage() }
            client.disconnect()
        }
        pairingSamsungEncryptedClient = null
        pairingLgNetCastClient = null
        pairingFireClient?.disconnect(); pairingFireClient = null
        pairingAndroidTvClient?.disconnect(); pairingAndroidTvClient = null
        pairingVizioClient = null
        pairingSonyClient = null
        pairingHisenseClient?.disconnect(); pairingHisenseClient = null
        pairingPhilipsClient = null
        pairingPanasonicClient = null
        pairingSharpClient = null
        _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, isSubmittingPin = false) }
    }

    private suspend fun connectVizio(device: TVDevice) {
        val tok = store.credentials(device.id)?.vizioAuthToken
        if (tok == null) {
            startVizioPinPairing(device)
            return
        }
        disconnectInternal()
        val client = VizioTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 7345)
        client.setAuthToken(tok)
        vizioClient = client
        finalizeConnection(device, "Connected to ${device.name}")
    }

    private fun startVizioPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.VIZIO_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = VizioTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 7345)
            pairingVizioClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                pairingVizioClient = null
                _uiState.update {
                    it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "Vizio pairing failed")
                }
            }
        }
    }

    private fun connectSony(device: TVDevice) {
        val stored = store.credentials(device.id)
        if (stored?.sonyPSK == null && stored?.sonyCookie == null) {
            startSonyPairing(device)
            return
        }
        disconnectInternal()
        val client = SonyBraviaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 80)
        client.configureAuth(stored.sonyCookie, stored.sonyPSK)
        sonyClient = client
        finalizeConnection(device, "Connected to ${device.name}")
        refreshApps(device)
    }

    private fun startSonyPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.SONY_PSK, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = SonyBraviaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 80)
            pairingSonyClient = client
            runCatching { client.startPairing() }
        }
    }

    private suspend fun connectHisense(device: TVDevice) {
        val cid = store.credentials(device.id)?.hisenseClientId
        if (cid == null) {
            startHisensePinPairing(device)
            return
        }
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = HisenseVidaaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 36669, cid)
        try {
            client.connect()
            hisenseClient = client
            finalizeConnection(device, "Connected to ${device.name}")
            updateAppsAndLoadIcons(HisenseVidaaClient.curatedApps)
        } catch (e: Exception) {
            client.disconnect()
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Hisense connect failed") }
        }
    }

    private fun startHisensePinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.HISENSE_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = HisenseVidaaClient(device.address, device.servicePort.takeIf { it > 0 } ?: 36669)
            pairingHisenseClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                client.disconnect()
                pairingHisenseClient = null
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "Hisense pairing failed") }
            }
        }
    }

    private fun connectPhilips(device: TVDevice) {
        val port = device.servicePort.takeIf { it > 0 } ?: 1925
        val stored = store.credentials(device.id)
        if (port == 1926 && stored?.philipsUsername == null) {
            startPhilipsPinPairing(device)
            return
        }
        disconnectInternal()
        val client = PhilipsTvClient(device.address, port, apiVersion = if (port == 1926) 6 else 1)
        client.configureCredentials(stored?.philipsUsername, stored?.philipsPassword)
        philipsClient = client
        finalizeConnection(device, "Connected to ${device.name}")
        refreshApps(device)
    }

    private fun startPhilipsPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.PHILIPS_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = PhilipsTvClient(device.address, 1926, apiVersion = 6)
            pairingPhilipsClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                pairingPhilipsClient = null
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "Philips pairing failed") }
            }
        }
    }

    private fun connectPanasonic(device: TVDevice) {
        val stored = store.credentials(device.id)
        if (device.os.contains("PIN") && stored?.panasonicAppId == null) {
            startPanasonicPinPairing(device)
            return
        }
        disconnectInternal()
        val client = PanasonicVieraClient(device.address, device.servicePort.takeIf { it > 0 } ?: 55000)
        client.configureEncryption(stored?.panasonicAppId, stored?.panasonicEncKey)
        panasonicClient = client
        finalizeConnection(device, "Connected to ${device.name}")
    }

    private fun startPanasonicPinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.PANASONIC_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = PanasonicVieraClient(device.address, device.servicePort.takeIf { it > 0 } ?: 55000)
            pairingPanasonicClient = client
            try {
                client.startPairing()
            } catch (e: Exception) {
                pairingPanasonicClient = null
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "Panasonic pairing failed") }
            }
        }
    }

    private fun connectVestel(device: TVDevice) {
        disconnectInternal()
        vestelClient = VestelTvClient(device.address, device.servicePort.takeIf { it > 0 } ?: 56789)
        finalizeConnection(device, "Connected to ${device.name}")
    }

    private fun connectSharp(device: TVDevice) {
        val stored = store.credentials(device.id)
        if (device.os.contains("Login") && stored?.sharpUsername == null) {
            startSharpLoginPairing(device)
            return
        }
        disconnectInternal()
        val client = SharpAquosClient(device.address, device.servicePort.takeIf { it > 0 } ?: 10002)
        client.configureAuth(stored?.sharpUsername, stored?.sharpPassword)
        sharpClient = client
        finalizeConnection(device, "Connected to ${device.name}")
    }

    private fun startSharpLoginPairing(device: TVDevice) {
        cancelPairing()
        pairingSharpClient = SharpAquosClient(device.address, device.servicePort.takeIf { it > 0 } ?: 10002)
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.SHARP_LOGIN, errorMessage = null)
        }
    }

    private suspend fun connectAndroidTv(device: TVDevice) {
        val stored = store.credentials(device.id)
        val useAdb = stored?.fireTVUseADB ?: device.fireTVUseADB
        if (useAdb) {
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
                _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Google TV ADB failed") }
            }
            return
        }
        if (stored?.androidTVPaired != true) {
            startAndroidTvNativePinPairing(device)
            return
        }
        disconnectInternal()
        _uiState.update { it.copy(isConnecting = true, statusMessage = "Connecting to ${device.name}...") }
        val client = AndroidTvClient(device.address, remotePort = device.servicePort.takeIf { it > 0 } ?: 6466, keyDir = configDir)
        try {
            client.connectNative()
            androidTvClient = client
            finalizeConnection(device.copy(fireTVUseADB = false), "Connected to ${device.name}")
            refreshApps(device)
        } catch (e: Exception) {
            client.disconnect()
            _uiState.update { it.copy(isConnecting = false, errorMessage = e.message ?: "Google TV connect failed") }
        }
    }

    private fun startAndroidTvNativePinPairing(device: TVDevice) {
        cancelPairing()
        _uiState.update {
            it.copy(pairingDevice = device, pairingTarget = PairingTarget.ANDROID_TV_PIN, errorMessage = null)
        }
        pairingJob = viewModelScope.launch {
            val client = AndroidTvClient(device.address, keyDir = configDir)
            pairingAndroidTvClient = client
            try {
                client.startNativePairing()
            } catch (e: Exception) {
                client.disconnect()
                pairingAndroidTvClient = null
                _uiState.update { it.copy(pairingDevice = null, pairingTarget = null, errorMessage = e.message ?: "Google TV pairing failed") }
            }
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
                TVPlatform.APPLE_TV -> companionClient?.fetchApps().orEmpty()
                TVPlatform.ROKU -> rokuClient?.fetchApps().orEmpty()
                TVPlatform.LG -> lgClient?.fetchApps().orEmpty()
                TVPlatform.FIRE_TV -> fireTvClient?.fetchApps().orEmpty()
                TVPlatform.ANDROID_TV -> androidTvClient?.fetchApps().orEmpty()
                TVPlatform.SAMSUNG -> SamsungTvClient.curatedApps
                TVPlatform.SONY -> sonyClient?.fetchApps().orEmpty()
                TVPlatform.PHILIPS -> philipsClient?.fetchApps().orEmpty()
                TVPlatform.HISENSE -> HisenseVidaaClient.curatedApps
                else -> emptyList()
            }
            updateAppsAndLoadIcons(list)
        }
    }

    private fun updateAppsAndLoadIcons(list: List<TVApp>) {
        val activeId = _uiState.value.connectedDevice?.id
        val ordered = applySavedAppOrder(list, activeId)
        val preCached = buildMap {
            for (app in ordered) {
                iconRepo.cachedIconPath(app.id)?.let { put(app.id, it) }
            }
        }
        _uiState.update { it.copy(apps = ordered, appIconPaths = it.appIconPaths + preCached) }

        iconLoadJob?.cancel()
        iconLoadJob = viewModelScope.launch {
            iconRepo.resolveIcons(ordered) { appId, localPath ->
                _uiState.update { s -> s.copy(appIconPaths = s.appIconPaths + (appId to localPath)) }
            }
        }
    }

    private fun applySavedAppOrder(list: List<TVApp>, deviceId: String?): List<TVApp> {
        val saved = deviceId?.let { store.appOrder(it) } ?: return list
        if (saved.isEmpty()) return list
        val indexById = saved.withIndex().associate { (idx, id) -> id to idx }
        return list.sortedWith(compareBy<TVApp> { indexById[it.id] ?: Int.MAX_VALUE }.thenBy { it.name.lowercase() })
    }

    fun moveApp(appId: String, delta: Int) {
        val current = _uiState.value.apps.toMutableList()
        val idx = current.indexOfFirst { it.id == appId }
        if (idx < 0) return
        val target = (idx + delta).coerceIn(0, current.lastIndex)
        if (target == idx) return
        val item = current.removeAt(idx)
        current.add(target, item)
        persistAppOrder(current)
    }

    fun pinAppToTop(appId: String) {
        val current = _uiState.value.apps.toMutableList()
        val idx = current.indexOfFirst { it.id == appId }
        if (idx <= 0) return
        val item = current.removeAt(idx)
        current.add(0, item)
        persistAppOrder(current)
    }

    private fun persistAppOrder(ordered: List<TVApp>) {
        val devId = _uiState.value.connectedDevice?.id
        if (devId != null) {
            store.setAppOrder(ordered.map { it.id }, devId)
        }
        _uiState.update { it.copy(apps = ordered) }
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
        updateAppsAndLoadIcons(demoAppsList)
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
        appleTvTickerJob?.cancel()
        appleTvTickerJob = null
        _uiState.update { it.copy(appleTvKeyboardFocused = false) }
        disconnectClients()
    }

    private fun disconnectClients() {
        companionClient?.disconnect(); companionClient = null
        airPlayMrpClient?.disconnect(); airPlayMrpClient = null
        rokuClient?.disconnect(); rokuClient = null
        samsungClient?.disconnect(); samsungClient = null
        samsungEncryptedClient?.disconnect(); samsungEncryptedClient = null
        samsungLegacyClient = null
        lgClient?.disconnect(); lgClient = null
        lgNetCastClient = null
        fireTvClient?.disconnect(); fireTvClient = null
        androidTvClient?.disconnect(); androidTvClient = null
        vizioClient = null
        sonyClient = null
        hisenseClient?.disconnect(); hisenseClient = null
        philipsClient = null
        panasonicClient = null
        vestelClient = null
        sharpClient = null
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
            val linkedAudio = state.linkedAudioDeviceForConnectedTV
            if (linkedAudio != null && (action == "volume_up" || action == "volume_down" || action == "mute")) {
                runCatching { AudioDeviceDispatcher.sendCommand(action, linkedAudio) }.onFailure { err ->
                    _uiState.update { it.copy(errorMessage = "${linkedAudio.name} audio failed: ${err.message}") }
                }
                return@launch
            }
            suspend fun dispatchOnce() {
                if (action == "turn_on" && dev.macAddress != null) {
                    WakeOnLan.send(dev.macAddress, dev.address)
                    _uiState.update { it.copy(statusMessage = "Sent Wake-on-LAN to ${dev.name}") }
                }
                when (dev.platform) {
                    TVPlatform.APPLE_TV -> {
                        if (action == "mute" && airPlayMrpClient?.isConnected == true) {
                            airPlayMrpClient?.toggleMute()
                        } else {
                            companionClient?.sendCommand(action)
                        }
                    }
                    TVPlatform.ROKU -> rokuClient?.sendCommand(action)
                    TVPlatform.SAMSUNG -> {
                        when {
                            dev.servicePort == 55000 -> samsungLegacyClient?.sendCommand(action)
                            samsungEncryptedClient != null -> samsungEncryptedClient?.sendCommand(action)
                            else -> samsungClient?.sendCommand(action)
                        }
                    }
                    TVPlatform.LG -> {
                        if (lgNetCastClient != null) lgNetCastClient?.sendCommand(action)
                        else lgClient?.sendCommand(action)
                    }
                    TVPlatform.FIRE_TV -> fireTvClient?.sendCommand(action)
                    TVPlatform.ANDROID_TV -> androidTvClient?.sendCommand(action)
                    TVPlatform.VIZIO -> vizioClient?.sendCommand(action)
                    TVPlatform.SONY -> sonyClient?.sendCommand(action)
                    TVPlatform.PHILIPS -> philipsClient?.sendCommand(action)
                    TVPlatform.PANASONIC -> panasonicClient?.sendCommand(action)
                    TVPlatform.VESTEL -> vestelClient?.sendCommand(action)
                    TVPlatform.SHARP -> sharpClient?.sendCommand(action)
                    TVPlatform.HISENSE -> hisenseClient?.sendCommand(action)
                    TVPlatform.DENON_MARANTZ, TVPlatform.YAMAHA, TVPlatform.SONOS,
                    TVPlatform.ONKYO_PIONEER, TVPlatform.SAMSUNG_SOUNDBAR, TVPlatform.LG_SOUNDBAR -> {
                        AudioDeviceDispatcher.sendCommand(action, dev)
                        if (dev.platform == TVPlatform.SONOS && action in setOf("play", "pause", "play_pause", "next", "previous")) {
                            val np = runCatching {
                                SonosClient(dev.address, dev.servicePort.takeIf { it > 0 } ?: 1400, dev.id).fetchNowPlaying()
                            }.getOrNull()
                            if (np != null) _uiState.update { it.copy(nowPlaying = np) }
                        }
                    }
                }
            }
            try {
                dispatchOnce()
            } catch (e: Exception) {
                if (reconnectSilently(dev)) {
                    runCatching { dispatchOnce() }.onFailure { err ->
                        _uiState.update { it.copy(errorMessage = err.message ?: "Command failed") }
                    }
                } else {
                    _uiState.update { it.copy(errorMessage = e.message ?: "Command failed") }
                }
            }
        }
    }

    fun touchBegan() {
        touchX = 500
        touchY = 500
        discreteAccumX = 0f
        discreteAccumY = 0f
        lastTouchSendMs = System.currentTimeMillis()
        val dev = _uiState.value.connectedDevice ?: return
        if (!_uiState.value.isDemoMode && dev.platform == TVPlatform.APPLE_TV && companionClient != null) {
            viewModelScope.launch { runCatching { companionClient?.sendTouchPoint(500, 500, phase = 1) } }
        }
    }

    fun touchMoved(deltaX: Float, deltaY: Float, surfaceSizePx: Float) {
        val state = _uiState.value
        val mult = state.touchSensitivity.multiplier
        val dev = state.connectedDevice ?: return
        if (!state.isDemoMode && dev.platform == TVPlatform.APPLE_TV && companionClient != null) {
            val scale = (1000f / surfaceSizePx.coerceAtLeast(120f)) * mult
            touchX = (touchX + (deltaX * scale).toInt()).coerceIn(0, 1000)
            touchY = (touchY + (deltaY * scale).toInt()).coerceIn(0, 1000)
            val now = System.currentTimeMillis()
            if (now - lastTouchSendMs >= 16L) {
                lastTouchSendMs = now
                val x = touchX
                val y = touchY
                viewModelScope.launch { runCatching { companionClient?.sendTouchPoint(x, y, phase = 3) } }
            }
        } else {
            discreteAccumX += deltaX * mult
            discreteAccumY += deltaY * mult
            val stepPx = 72f
            when {
                discreteAccumX >= stepPx -> { discreteAccumX = 0f; discreteAccumY = 0f; sendCommand("right") }
                discreteAccumX <= -stepPx -> { discreteAccumX = 0f; discreteAccumY = 0f; sendCommand("left") }
                discreteAccumY >= stepPx -> { discreteAccumX = 0f; discreteAccumY = 0f; sendCommand("down") }
                discreteAccumY <= -stepPx -> { discreteAccumX = 0f; discreteAccumY = 0f; sendCommand("up") }
            }
        }
    }

    fun touchEnded() {
        val dev = _uiState.value.connectedDevice ?: return
        if (!_uiState.value.isDemoMode && dev.platform == TVPlatform.APPLE_TV && companionClient != null) {
            val x = touchX
            val y = touchY
            viewModelScope.launch { runCatching { companionClient?.sendTouchPoint(x, y, phase = 4) } }
        }
    }

    fun updateLiveText(newText: String) {
        val state = _uiState.value
        if (state.isDemoMode) return
        val dev = state.connectedDevice ?: return
        if (dev.platform == TVPlatform.APPLE_TV && companionClient != null) {
            viewModelScope.launch {
                runCatching { companionClient?.updateLiveText(newText) }
            }
        }
    }

    fun resetLiveText() {
        companionClient?.resetLiveText()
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
                    TVPlatform.APPLE_TV -> companionClient?.sendText(text)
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
                    TVPlatform.APPLE_TV -> companionClient?.sendBackspace()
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
        val clamped = seconds.coerceIn(0, np.totalTime ?: seconds)
        if (state.isDemoMode) {
            _uiState.update { it.copy(nowPlaying = np.copy(position = clamped)) }
            return
        }
        if (state.connectedDevice?.platform == TVPlatform.APPLE_TV && airPlayMrpClient?.isConnected == true) {
            airPlayMrpClient?.seek(clamped)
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
                    TVPlatform.APPLE_TV -> companionClient?.launchApp(app.id)
                    TVPlatform.ROKU -> rokuClient?.launchApp(app.id)
                    TVPlatform.SAMSUNG -> {
                        if (dev.servicePort != 55000 && dev.servicePort != 8000 && samsungClient?.isConnected != true) {
                            reconnectSilently(dev)
                        }
                        samsungClient?.launchApp(app.id)
                            ?: throw Exception("Samsung TV not connected")
                    }
                    TVPlatform.LG -> lgClient?.launchApp(app.id)
                    TVPlatform.FIRE_TV -> fireTvClient?.launchApp(app.id)
                    TVPlatform.ANDROID_TV -> androidTvClient?.launchApp(app.id)
                    TVPlatform.SONY -> sonyClient?.launchApp(app.id)
                    TVPlatform.PHILIPS -> philipsClient?.launchApp(app.id)
                    TVPlatform.HISENSE -> hisenseClient?.launchApp(app.id)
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
                companionPaired = stored?.companion != null,
                airplayPaired = stored?.airplay != null,
                samsungTokenSaved = stored?.samsungToken != null,
                fireTVTokenSaved = stored?.fireTVClientToken != null,
                lgClientKeySaved = stored?.lgClientKey != null,
                androidTVPaired = stored?.androidTVPaired == true,
                vizioTokenSaved = stored?.vizioAuthToken != null,
                sonyPaired = stored?.sonyPSK != null || stored?.sonyCookie != null,
                hisensePaired = stored?.hisenseClientId != null,
                philipsPaired = stored?.philipsUsername != null,
                panasonicPaired = stored?.panasonicAppId != null,
                sharpPaired = stored?.sharpUsername != null,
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
