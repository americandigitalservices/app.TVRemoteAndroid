package com.americandigitalservices.danstvremote.storage

import com.americandigitalservices.danstvremote.model.CachedTVDevice
import com.americandigitalservices.danstvremote.model.DeviceGroupMetadata
import com.americandigitalservices.danstvremote.model.StoredDeviceCredentials
import com.americandigitalservices.danstvremote.model.TVDeviceGroup
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Serializable snapshot of paired devices, credentials, custom names, app ordering,
 * and linked audio mappings for local-LAN transfer between Dan's TV Remote devices
 * (e.g. Android Phone/Tablet → Wear OS Watch) with zero cloud or Play Services dependency.
 */
@Serializable
data class WatchSyncBundle(
    val formatVersion: Int = 1,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val credentials: Map<String, StoredDeviceCredentials> = emptyMap(),
    val cachedDevices: Map<String, CachedTVDevice> = emptyMap(),
    val knownHosts: List<String> = emptyList(),
    val customDeviceNames: Map<String, String> = emptyMap(),
    val linkedAudioByTvId: Map<String, String> = emptyMap(),
    val appOrder: Map<String, List<String>> = emptyMap(),
    val groupMetadata: DeviceGroupMetadata = DeviceGroupMetadata(),
    val lastConnectedDeviceId: String? = null,
)

/**
 * Local-only persistence for TV credentials, cached devices, IP-block group names,
 * custom TV names, hidden device IDs, and per-device app grid ordering.
 */
class CredentialStore(private val configDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        prettyPrint = false
    }

    private val credsFile = File(configDir, "native_credentials.json")
    private val hostsFile = File(configDir, "known_hosts.json")
    private val devicesFile = File(configDir, "known_devices.json")
    private val appOrderFile = File(configDir, "app_order.json")
    private val deviceGroupsFile = File(configDir, "device_groups.json")
    private val deviceNamesFile = File(configDir, "device_names.json")
    private val hiddenDevicesFile = File(configDir, "hidden_devices.json")
    private val linkedAudioFile = File(configDir, "linked_audio.json")

    private val _credentials = linkedMapOf<String, StoredDeviceCredentials>()
    private val _knownHosts = mutableListOf<String>()
    private val _cachedDevices = linkedMapOf<String, CachedTVDevice>()
    private val _appOrder = linkedMapOf<String, List<String>>()
    private var _groupMetadata = DeviceGroupMetadata()
    private val _customDeviceNames = linkedMapOf<String, String>()
    private val _hiddenDeviceIds = linkedSetOf<String>()
    private val _linkedAudioByTvId = linkedMapOf<String, String>()

    val knownHosts: List<String> get() = _knownHosts.toList()
    val cachedDevicesById: Map<String, CachedTVDevice> get() = _cachedDevices.toMap()
    val groupMetadata: DeviceGroupMetadata get() = _groupMetadata
    val hiddenDeviceIds: Set<String> get() = _hiddenDeviceIds.toSet()
    val linkedAudioByTvId: Map<String, String> get() = _linkedAudioByTvId.toMap()

    init {
        load()
    }

    fun load() {
        readJson<Map<String, StoredDeviceCredentials>>(credsFile)?.let {
            _credentials.clear()
            _credentials.putAll(it)
        }
        readJson<List<String>>(hostsFile)?.let {
            _knownHosts.clear()
            _knownHosts.addAll(it)
        }
        readJson<Map<String, CachedTVDevice>>(devicesFile)?.let {
            _cachedDevices.clear()
            _cachedDevices.putAll(it)
        }
        readJson<Map<String, List<String>>>(appOrderFile)?.let {
            _appOrder.clear()
            _appOrder.putAll(it)
        }
        readJson<DeviceGroupMetadata>(deviceGroupsFile)?.let {
            _groupMetadata = it
        }
        readJson<Map<String, String>>(deviceNamesFile)?.let {
            _customDeviceNames.clear()
            _customDeviceNames.putAll(it)
        }
        readJson<List<String>>(hiddenDevicesFile)?.let {
            _hiddenDeviceIds.clear()
            _hiddenDeviceIds.addAll(it)
        }
        readJson<Map<String, String>>(linkedAudioFile)?.let {
            _linkedAudioByTvId.clear()
            _linkedAudioByTvId.putAll(it)
        }
    }

    fun credentials(deviceId: String): StoredDeviceCredentials? = _credentials[deviceId]

    fun setCredentials(creds: StoredDeviceCredentials, deviceId: String) {
        _credentials[deviceId] = creds
        writeJson(credsFile, _credentials)
    }

    fun removeCredentials(deviceId: String) {
        _credentials.remove(deviceId)
        _cachedDevices.remove(deviceId)
        writeJson(credsFile, _credentials)
        writeJson(devicesFile, _cachedDevices)
    }

    fun rememberHost(host: String) {
        if (host !in _knownHosts) {
            _knownHosts.add(host)
            writeJson(hostsFile, _knownHosts)
        }
    }

    fun rememberDevice(device: CachedTVDevice) {
        _cachedDevices[device.deviceId] = device
        rememberHost(device.host)
        writeJson(devicesFile, _cachedDevices)
    }

    fun cachedPairedDevices(): List<CachedTVDevice> =
        _cachedDevices.values.filter {
            _credentials.containsKey(it.deviceId) && it.deviceId !in _hiddenDeviceIds
        }

    fun forgetCachedDevice(deviceId: String) {
        val removed = _cachedDevices.remove(deviceId) ?: return
        writeJson(devicesFile, _cachedDevices)
        val stillUsed = _cachedDevices.values.any { it.host == removed.host }
        if (!stillUsed && _knownHosts.remove(removed.host)) {
            writeJson(hostsFile, _knownHosts)
        }
    }

    fun appOrder(deviceId: String): List<String>? = _appOrder[deviceId]

    fun setAppOrder(order: List<String>, deviceId: String) {
        _appOrder[deviceId] = order
        writeJson(appOrderFile, _appOrder)
    }

    fun detectedNetworkName(subnetKey: String): String? =
        _groupMetadata.detectedNetworkNames[subnetKey]

    fun customGroupName(subnetKey: String): String? =
        _groupMetadata.customNames[subnetKey]

    fun recordDetectedNetworkName(name: String, subnetKey: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || subnetKey == TVDeviceGroup.OTHER_SUBNET_KEY) return
        if (_groupMetadata.detectedNetworkNames[subnetKey] == trimmed) return
        _groupMetadata = _groupMetadata.copy(
            detectedNetworkNames = _groupMetadata.detectedNetworkNames + (subnetKey to trimmed)
        )
        writeJson(deviceGroupsFile, _groupMetadata)
    }

    fun setCustomGroupName(name: String?, subnetKey: String) {
        val trimmed = name?.trim().orEmpty()
        val updated = _groupMetadata.customNames.toMutableMap()
        if (trimmed.isEmpty()) {
            updated.remove(subnetKey)
        } else {
            updated[subnetKey] = trimmed
        }
        _groupMetadata = _groupMetadata.copy(customNames = updated)
        writeJson(deviceGroupsFile, _groupMetadata)
    }

    fun customDeviceName(deviceId: String): String? = _customDeviceNames[deviceId]

    fun setCustomDeviceName(name: String?, deviceId: String) {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            _customDeviceNames.remove(deviceId)
        } else {
            _customDeviceNames[deviceId] = trimmed
        }
        writeJson(deviceNamesFile, _customDeviceNames)
    }

    fun isDeviceHidden(deviceId: String): Boolean = deviceId in _hiddenDeviceIds

    fun hideDevice(deviceId: String) {
        if (_hiddenDeviceIds.add(deviceId)) {
            writeJson(hiddenDevicesFile, _hiddenDeviceIds.sorted())
        }
    }

    fun unhideDevice(deviceId: String) {
        if (_hiddenDeviceIds.remove(deviceId)) {
            writeJson(hiddenDevicesFile, _hiddenDeviceIds.sorted())
        }
    }

    fun unhideAllDevices() {
        if (_hiddenDeviceIds.isNotEmpty()) {
            _hiddenDeviceIds.clear()
            writeJson(hiddenDevicesFile, emptyList<String>())
        }
    }

    fun linkedAudioDeviceId(tvDeviceId: String): String? = _linkedAudioByTvId[tvDeviceId]

    fun setLinkedAudioDeviceId(audioDeviceId: String?, tvDeviceId: String) {
        if (audioDeviceId.isNullOrBlank()) {
            _linkedAudioByTvId.remove(tvDeviceId)
        } else {
            _linkedAudioByTvId[tvDeviceId] = audioDeviceId
        }
        writeJson(linkedAudioFile, _linkedAudioByTvId)
    }

    /** Export paired devices, credentials, custom names, and linked audio for local-LAN watch sync. */
    fun exportSyncBundle(lastConnectedDeviceId: String? = null): WatchSyncBundle {
        val visibleDevices = _cachedDevices.filterKeys { it !in _hiddenDeviceIds }
        val visibleCreds = _credentials.filterKeys { it !in _hiddenDeviceIds }
        val visibleHosts = visibleDevices.values.map { it.host }.distinct()
        val visibleNames = _customDeviceNames.filterKeys { it !in _hiddenDeviceIds }
        val visibleAudio = _linkedAudioByTvId.filterKeys { it !in _hiddenDeviceIds }
        val visibleOrder = _appOrder.filterKeys { it !in _hiddenDeviceIds }
        return WatchSyncBundle(
            credentials = visibleCreds,
            cachedDevices = visibleDevices,
            knownHosts = visibleHosts,
            customDeviceNames = visibleNames,
            linkedAudioByTvId = visibleAudio,
            appOrder = visibleOrder,
            groupMetadata = _groupMetadata,
            lastConnectedDeviceId = lastConnectedDeviceId?.takeIf { it !in _hiddenDeviceIds },
        )
    }

    /** Merge an imported local-LAN watch sync bundle into local storage. Returns number of synced devices. */
    fun importSyncBundle(bundle: WatchSyncBundle): Int {
        var importedCount = 0
        bundle.credentials.forEach { (id, creds) ->
            _credentials[id] = creds
            _hiddenDeviceIds.remove(id)
        }
        bundle.cachedDevices.forEach { (id, device) ->
            _cachedDevices[id] = device
            _hiddenDeviceIds.remove(id)
            if (device.host !in _knownHosts) {
                _knownHosts.add(device.host)
            }
            importedCount++
        }
        bundle.knownHosts.forEach { host ->
            if (host.isNotBlank() && host !in _knownHosts) {
                _knownHosts.add(host)
            }
        }
        bundle.customDeviceNames.forEach { (id, name) ->
            if (name.isNotBlank()) _customDeviceNames[id] = name
        }
        bundle.linkedAudioByTvId.forEach { (tvId, audioId) ->
            if (audioId.isNotBlank()) _linkedAudioByTvId[tvId] = audioId
        }
        bundle.appOrder.forEach { (id, order) ->
            if (order.isNotEmpty()) _appOrder[id] = order
        }
        if (bundle.groupMetadata.customNames.isNotEmpty() || bundle.groupMetadata.detectedNetworkNames.isNotEmpty()) {
            _groupMetadata = DeviceGroupMetadata(
                customNames = _groupMetadata.customNames + bundle.groupMetadata.customNames,
                detectedNetworkNames = _groupMetadata.detectedNetworkNames + bundle.groupMetadata.detectedNetworkNames,
            )
        }
        writeJson(credsFile, _credentials)
        writeJson(devicesFile, _cachedDevices)
        writeJson(hostsFile, _knownHosts)
        writeJson(deviceNamesFile, _customDeviceNames)
        writeJson(linkedAudioFile, _linkedAudioByTvId)
        writeJson(appOrderFile, _appOrder)
        writeJson(deviceGroupsFile, _groupMetadata)
        writeJson(hiddenDevicesFile, _hiddenDeviceIds.sorted())
        return importedCount
    }

    private inline fun <reified T> readJson(file: File): T? {
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<T>(file.readText()) }.getOrNull()
    }

    private inline fun <reified T> writeJson(file: File, value: T) {
        runCatching {
            configDir.mkdirs()
            val tmp = File(configDir, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(value))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
