package com.americandigitalservices.danstvremote.model

import com.americandigitalservices.danstvremote.protocol.apple.HapCredentials
import kotlinx.serialization.Serializable

@Serializable
enum class TVPlatform(val displayName: String, val shortBadge: String) {
    APPLE_TV("Apple TV", "Apple TV"),
    SAMSUNG("Samsung TV", "Samsung"),
    ROKU("Roku", "Roku"),
    FIRE_TV("Fire TV", "Fire TV"),
    LG("LG webOS TV", "LG"),
    ANDROID_TV("Android / Google TV", "Google TV"),
    VIZIO("Vizio SmartCast", "Vizio"),
    SONY("Sony Bravia", "Sony"),
    HISENSE("Hisense VIDAA", "Hisense"),
    PHILIPS("Philips TV", "Philips"),
    PANASONIC("Panasonic VIERA", "Panasonic"),
    VESTEL("Vestel Smart TV", "Vestel"),
    SHARP("Sharp Aquos", "Sharp"),
    // AV Receivers & Soundbars
    DENON_MARANTZ("Denon / Marantz AVR", "Denon/Marantz"),
    YAMAHA("Yamaha MusicCast", "Yamaha"),
    SONOS("Sonos", "Sonos"),
    ONKYO_PIONEER("Onkyo / Pioneer AVR", "Onkyo/Pioneer"),
    SAMSUNG_SOUNDBAR("Samsung Soundbar", "Samsung Audio"),
    LG_SOUNDBAR("LG Soundbar", "LG Audio");

    val isAudioDevice: Boolean
        get() = when (this) {
            DENON_MARANTZ, YAMAHA, SONOS, ONKYO_PIONEER, SAMSUNG_SOUNDBAR, LG_SOUNDBAR -> true
            else -> false
        }
}

enum class TVCapability {
    NOW_PLAYING,
    SCRUBBING,
    APPS,
    LIVE_KEYBOARD,
    TOUCHPAD,
    INPUT_SOURCE,
    WAKE_ON_LAN,
    EXTENDED_CONTROLS,
    NUMBER_PAD,
    COLOR_BUTTONS,
    HDMI_INPUTS,
    CHANNEL_CONTROLS,
}

@Serializable
data class TVDevice(
    val id: String,
    val name: String,
    val discoveredName: String? = null,
    val isCustomName: Boolean = false,
    val address: String,
    val platform: TVPlatform = TVPlatform.ROKU,
    val model: String = "",
    val os: String = "",
    val companionPort: Int = 49153,
    val airplayPort: Int = 7000,
    val servicePort: Int = 0,
    val macAddress: String? = null,
    val companionPaired: Boolean = false,
    val airplayPaired: Boolean = false,
    val samsungTokenSaved: Boolean = false,
    val fireTVTokenSaved: Boolean = false,
    val lgClientKeySaved: Boolean = false,
    val androidTVPaired: Boolean = false,
    val vizioTokenSaved: Boolean = false,
    val sonyPaired: Boolean = false,
    val hisensePaired: Boolean = false,
    val philipsPaired: Boolean = false,
    val panasonicPaired: Boolean = false,
    val sharpPaired: Boolean = false,
    val adbAvailable: Boolean = false,
    val fireTVUseADB: Boolean = false,
    val connected: Boolean = false,
) {
    val originalName: String
        get() = discoveredName ?: name

    val paired: Boolean
        get() = when (platform) {
            TVPlatform.APPLE_TV -> companionPaired
            TVPlatform.ROKU -> true
            TVPlatform.SAMSUNG -> samsungTokenSaved
            TVPlatform.FIRE_TV -> if (fireTVUseADB) true else fireTVTokenSaved
            TVPlatform.LG -> lgClientKeySaved
            TVPlatform.ANDROID_TV -> if (fireTVUseADB) true else androidTVPaired
            TVPlatform.VIZIO -> vizioTokenSaved
            TVPlatform.SONY -> sonyPaired
            TVPlatform.HISENSE -> hisensePaired
            TVPlatform.PHILIPS -> if (servicePort == 1925) true else philipsPaired
            TVPlatform.PANASONIC -> if (os.contains("PIN")) panasonicPaired else true
            TVPlatform.VESTEL -> true
            TVPlatform.SHARP -> if (os.contains("Login")) sharpPaired else true
            TVPlatform.DENON_MARANTZ, TVPlatform.YAMAHA, TVPlatform.SONOS,
            TVPlatform.ONKYO_PIONEER, TVPlatform.SAMSUNG_SOUNDBAR, TVPlatform.LG_SOUNDBAR -> true
        }

    val capabilities: Set<TVCapability>
        get() = buildSet {
            when (platform) {
                TVPlatform.APPLE_TV -> {
                    add(TVCapability.NOW_PLAYING)
                    add(TVCapability.SCRUBBING)
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.TOUCHPAD)
                }
                TVPlatform.SAMSUNG -> {
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    add(TVCapability.HDMI_INPUTS)
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.ROKU -> {
                    add(TVCapability.NOW_PLAYING)
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.HDMI_INPUTS)
                }
                TVPlatform.FIRE_TV -> {
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.EXTENDED_CONTROLS)
                    if (fireTVUseADB) {
                        add(TVCapability.NOW_PLAYING)
                        add(TVCapability.INPUT_SOURCE)
                        add(TVCapability.CHANNEL_CONTROLS)
                        add(TVCapability.NUMBER_PAD)
                    }
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.ANDROID_TV -> {
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    if (fireTVUseADB) add(TVCapability.NOW_PLAYING)
                }
                TVPlatform.LG -> {
                    add(TVCapability.APPS)
                    add(TVCapability.LIVE_KEYBOARD)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.VIZIO -> {
                    add(TVCapability.APPS)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                }
                TVPlatform.SONY -> {
                    add(TVCapability.APPS)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    add(TVCapability.HDMI_INPUTS)
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.HISENSE, TVPlatform.PHILIPS -> {
                    add(TVCapability.APPS)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.PANASONIC, TVPlatform.VESTEL -> {
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    if (macAddress != null) add(TVCapability.WAKE_ON_LAN)
                }
                TVPlatform.SHARP -> {
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.CHANNEL_CONTROLS)
                    add(TVCapability.NUMBER_PAD)
                    add(TVCapability.COLOR_BUTTONS)
                    add(TVCapability.HDMI_INPUTS)
                }
                TVPlatform.DENON_MARANTZ, TVPlatform.YAMAHA, TVPlatform.ONKYO_PIONEER -> {
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.HDMI_INPUTS)
                }
                TVPlatform.SONOS -> {
                    add(TVCapability.NOW_PLAYING)
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                }
                TVPlatform.SAMSUNG_SOUNDBAR, TVPlatform.LG_SOUNDBAR -> {
                    add(TVCapability.INPUT_SOURCE)
                    add(TVCapability.EXTENDED_CONTROLS)
                    add(TVCapability.HDMI_INPUTS)
                }
            }
        }
}

data class TVDeviceGroup(
    val id: String,
    val subnetLabel: String,
    val name: String,
    val defaultName: String,
    val isCustomName: Boolean,
    val isCurrentNetwork: Boolean,
    val devices: List<TVDevice>,
) {
    companion object {
        const val OTHER_SUBNET_KEY = "other"

        fun subnetKey(address: String): String {
            val parts = address.trim().split(".")
            if (parts.size != 4) return OTHER_SUBNET_KEY
            for (part in parts) {
                val octet = part.toIntOrNull() ?: return OTHER_SUBNET_KEY
                if (octet !in 0..255) return OTHER_SUBNET_KEY
            }
            return "${parts[0]}.${parts[1]}.${parts[2]}"
        }

        fun subnetDisplayLabel(key: String): String =
            if (key == OTHER_SUBNET_KEY) "Other" else "$key.x"

        fun fallbackGroupName(key: String): String =
            if (key == OTHER_SUBNET_KEY) "Other Devices" else "$key.x Network"

        fun groupDevices(
            devices: List<TVDevice>,
            activeSubnets: Set<String>,
            customNames: Map<String, String>,
            detectedNetworkNames: Map<String, String>,
        ): List<TVDeviceGroup> {
            val buckets = linkedMapOf<String, MutableList<TVDevice>>()
            for (device in devices) {
                val key = subnetKey(device.address)
                buckets.getOrPut(key) { mutableListOf() }.add(device)
            }
            return buckets.map { (key, items) ->
                val sortedItems = items.sortedBy { it.name.lowercase() }
                val detected = detectedNetworkNames[key]?.trim().orEmpty()
                val defaultName = detected.ifEmpty { fallbackGroupName(key) }
                val custom = customNames[key]?.trim().orEmpty()
                val hasCustom = custom.isNotEmpty()
                TVDeviceGroup(
                    id = key,
                    subnetLabel = subnetDisplayLabel(key),
                    name = if (hasCustom) custom else defaultName,
                    defaultName = defaultName,
                    isCustomName = hasCustom,
                    isCurrentNetwork = key in activeSubnets,
                    devices = sortedItems,
                )
            }.sortedWith(
                compareByDescending<TVDeviceGroup> { it.isCurrentNetwork }
                    .thenBy { it.id == OTHER_SUBNET_KEY }
                    .thenBy { it.name.lowercase() }
                    .thenBy { it.id }
            )
        }
    }
}

@Serializable
data class TVApp(
    val id: String,
    val name: String,
    val iconUrl: String? = null,
)

@Serializable
data class NowPlayingInfo(
    val connected: Boolean,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val mediaType: String? = null,
    val deviceState: String? = null,
    val position: Int? = null,
    val totalTime: Int? = null,
    val appName: String? = null,
    val appId: String? = null,
    val artworkBase64: String? = null,
    val error: String? = null,
) {
    val isPlaying: Boolean
        get() = deviceState.equals("Playing", ignoreCase = true)
}

@Serializable
data class CachedTVDevice(
    val deviceId: String,
    val name: String,
    val host: String,
    val platform: TVPlatform,
    val model: String,
    val os: String,
    val companionPort: Int = 0,
    val airplayPort: Int = 0,
    val servicePort: Int = 0,
    val macAddress: String? = null,
    val adbAvailable: Boolean = false,
)

@Serializable
data class DeviceGroupMetadata(
    val detectedNetworkNames: Map<String, String> = emptyMap(),
    val customNames: Map<String, String> = emptyMap(),
)

@Serializable
data class StoredDeviceCredentials(
    val platform: TVPlatform? = null,
    val companion: HapCredentials? = null,
    val airplay: HapCredentials? = null,
    val samsungToken: String? = null,
    val samsungMac: String? = null,
    val fireTVClientToken: String? = null,
    val fireTVUseADB: Boolean? = null,
    val fireTVMac: String? = null,
    val lgClientKey: String? = null,
    val lgMac: String? = null,
    val androidTVPaired: Boolean? = null,
    val vizioAuthToken: String? = null,
    val sonyCookie: String? = null,
    val sonyPSK: String? = null,
    val sonyMac: String? = null,
    val hisenseClientId: String? = null,
    val hisenseMac: String? = null,
    val philipsUsername: String? = null,
    val philipsPassword: String? = null,
    val philipsMac: String? = null,
    val panasonicAppId: String? = null,
    val panasonicEncKey: String? = null,
    val panasonicMac: String? = null,
    val vestelMac: String? = null,
    val sharpUsername: String? = null,
    val sharpPassword: String? = null,
)
