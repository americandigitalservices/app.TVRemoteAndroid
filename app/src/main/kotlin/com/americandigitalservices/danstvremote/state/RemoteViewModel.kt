package com.americandigitalservices.danstvremote.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.model.TVCapability
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.model.TVDeviceGroup
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.storage.CredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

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

    private val store = CredentialStore(File(application.filesDir, "danstvremote"))
    private var activeSubnets: Set<String> = emptySet()
    private var demoVolume = 42
    private var demoMuted = false

    private val _uiState = MutableStateFlow(
        RemoteUiState(hiddenDeviceCount = store.hiddenDeviceIds.size)
    )
    val uiState: StateFlow<RemoteUiState> = _uiState.asStateFlow()

    init {
        // Start in Demo TV Mode during Milestone 0 until live discovery is wired in Milestone 1
        connectDemoTV()
    }

    fun connectDemoTV() {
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
        _uiState.update {
            it.copy(
                connectedDevice = null,
                isDemoMode = false,
                nowPlaying = null,
                apps = emptyList(),
                statusMessage = "Disconnected",
            )
        }
    }

    fun sendCommand(action: String) {
        val state = _uiState.value
        if (state.isDemoMode) {
            handleDemoCommand(action)
            return
        }
        if (state.connectedDevice == null) {
            _uiState.update { it.copy(statusMessage = "Select a TV or try Demo TV") }
        }
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        if (_uiState.value.isDemoMode) {
            _uiState.update { it.copy(statusMessage = "Demo TV: Typed \"$text\"") }
        }
    }

    fun sendBackspace() {
        if (_uiState.value.isDemoMode) {
            _uiState.update { it.copy(statusMessage = "Demo TV: Backspace") }
        }
    }

    fun seek(seconds: Int) {
        val state = _uiState.value
        val np = state.nowPlaying ?: return
        if (state.isDemoMode) {
            val clamped = seconds.coerceIn(0, np.totalTime ?: seconds)
            _uiState.update {
                it.copy(nowPlaying = np.copy(position = clamped))
            }
        }
    }

    fun launchApp(app: TVApp) {
        if (_uiState.value.isDemoMode) {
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
        }
    }

    fun renameDeviceGroup(subnetKey: String, customName: String) {
        val trimmed = customName.trim()
        store.setCustomGroupName(trimmed.ifEmpty { null }, subnetKey)
        rebuildGroups()
        _uiState.update {
            it.copy(
                statusMessage = if (trimmed.isEmpty()) "Reset group name to default" else "Renamed group to $trimmed"
            )
        }
    }

    fun renameDevice(device: TVDevice, customName: String) {
        val trimmed = customName.trim()
        store.setCustomDeviceName(trimmed.ifEmpty { null }, device.id)
        val refreshed = _uiState.value.devices.map { dev ->
            val custom = store.customDeviceName(dev.id)
            dev.copy(
                name = custom ?: dev.originalName,
                isCustomName = custom != null,
            )
        }.sortedBy { it.name.lowercase() }
        val activeId = _uiState.value.connectedDevice?.id
        _uiState.update {
            it.copy(
                devices = refreshed,
                connectedDevice = refreshed.firstOrNull { d -> d.id == activeId } ?: it.connectedDevice,
                statusMessage = if (trimmed.isEmpty()) "Reset TV name to ${device.originalName}" else "Renamed TV to $trimmed",
            )
        }
        rebuildGroups()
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
            it.copy(
                hiddenDeviceCount = 0,
                statusMessage = "Restored hidden devices",
            )
        }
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
                    it.copy(
                        nowPlaying = np?.copy(deviceState = nextState),
                        statusMessage = "Demo TV: $nextState",
                    )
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
}
