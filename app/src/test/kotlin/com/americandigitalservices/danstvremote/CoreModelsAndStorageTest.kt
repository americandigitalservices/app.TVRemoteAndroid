package com.americandigitalservices.danstvremote

import com.americandigitalservices.danstvremote.model.CachedTVDevice
import com.americandigitalservices.danstvremote.model.StoredDeviceCredentials
import com.americandigitalservices.danstvremote.model.TVCapability
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.model.TVDeviceGroup
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.protocol.common.LocalLanTrustManager
import com.americandigitalservices.danstvremote.storage.CredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreModelsAndStorageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun subnetGroupingSortsActiveNetworkFirstAndRespectsCustomNames() {
        assertEquals("192.168.1", TVDeviceGroup.subnetKey("192.168.1.42"))
        assertEquals("10.0.2", TVDeviceGroup.subnetKey("10.0.2.15"))
        assertEquals(TVDeviceGroup.OTHER_SUBNET_KEY, TVDeviceGroup.subnetKey("livingroom.local"))
        assertEquals(TVDeviceGroup.OTHER_SUBNET_KEY, TVDeviceGroup.subnetKey("999.1.1.1"))

        val devA = TVDevice(id = "a", name = "Roku Den", address = "10.0.2.11", platform = TVPlatform.ROKU)
        val devB = TVDevice(id = "b", name = "Alpha TV", address = "10.0.2.25", platform = TVPlatform.LG)
        val devC = TVDevice(id = "c", name = "Living Room", address = "192.168.1.20", platform = TVPlatform.APPLE_TV)
        val devD = TVDevice(id = "d", name = "Host TV", address = "studio-tv.local", platform = TVPlatform.SAMSUNG)

        val groups = TVDeviceGroup.groupDevices(
            devices = listOf(devA, devB, devC, devD),
            activeSubnets = setOf("10.0.2"),
            customNames = mapOf("192.168.1" to "Home Theater"),
            detectedNetworkNames = mapOf("10.0.2" to "Studio Wi-Fi"),
        )

        assertEquals(listOf("10.0.2", "192.168.1", TVDeviceGroup.OTHER_SUBNET_KEY), groups.map { it.id })
        assertEquals("Studio Wi-Fi", groups[0].name)
        assertTrue(groups[0].isCurrentNetwork)
        assertEquals(listOf("Alpha TV", "Roku Den"), groups[0].devices.map { it.name })

        assertEquals("Home Theater", groups[1].name)
        assertEquals("192.168.1.x Network", groups[1].defaultName)
        assertTrue(groups[1].isCustomName)
        assertFalse(groups[1].isCurrentNetwork)

        assertEquals("Other Devices", groups[2].name)
    }

    @Test
    fun credentialStorePersistsCustomNamesGroupsAndHiddenDevices() {
        val dir = tempFolder.newFolder("store")
        val store = CredentialStore(dir)

        val cached = CachedTVDevice(
            deviceId = "roku-1",
            name = "Roku Ultra",
            host = "192.168.1.44",
            platform = TVPlatform.ROKU,
            model = "Roku Ultra",
            os = "Roku OS 16",
            servicePort = 8060,
        )
        store.rememberDevice(cached)
        store.setCredentials(StoredDeviceCredentials(platform = TVPlatform.ROKU), cached.deviceId)
        store.recordDetectedNetworkName("Office Wi-Fi", "192.168.1")
        store.setCustomGroupName("Main Office", "192.168.1")
        store.setCustomDeviceName("  Basement Cinema  ", cached.deviceId)

        val reloaded = CredentialStore(dir)
        assertEquals("Office Wi-Fi", reloaded.detectedNetworkName("192.168.1"))
        assertEquals("Main Office", reloaded.customGroupName("192.168.1"))
        assertEquals("Basement Cinema", reloaded.customDeviceName("roku-1"))
        assertEquals(1, reloaded.cachedPairedDevices().size)

        reloaded.hideDevice(cached.deviceId)
        assertTrue(reloaded.isDeviceHidden(cached.deviceId))
        assertTrue(reloaded.cachedPairedDevices().isEmpty())

        reloaded.forgetCachedDevice(cached.deviceId)
        assertNull(reloaded.cachedDevicesById[cached.deviceId])
        assertFalse(reloaded.knownHosts.contains("192.168.1.44"))

        reloaded.setCustomDeviceName("   ", cached.deviceId)
        reloaded.unhideAllDevices()
        val afterReset = CredentialStore(dir)
        assertNull(afterReset.customDeviceName(cached.deviceId))
        assertTrue(afterReset.hiddenDeviceIds.isEmpty())
    }

    @Test
    fun privateLanTrustValidatorRejectsPublicHosts() {
        assertTrue(LocalLanTrustManager.isPrivateLanHost("192.168.1.50"))
        assertTrue(LocalLanTrustManager.isPrivateLanHost("10.0.0.12"))
        assertTrue(LocalLanTrustManager.isPrivateLanHost("172.16.4.8"))
        assertTrue(LocalLanTrustManager.isPrivateLanHost("172.31.255.1"))
        assertTrue(LocalLanTrustManager.isPrivateLanHost("Living-Room.local"))
        assertTrue(LocalLanTrustManager.isPrivateLanHost("127.0.0.1"))

        assertFalse(LocalLanTrustManager.isPrivateLanHost("172.32.0.1"))
        assertFalse(LocalLanTrustManager.isPrivateLanHost("8.8.8.8"))
        assertFalse(LocalLanTrustManager.isPrivateLanHost("example.com"))
        assertFalse(LocalLanTrustManager.isPrivateLanHost("1.1.1.1"))
    }

    @Test
    fun allNineteenTvAndAudioPlatformsAndCapabilitiesConfigured() {
        assertEquals(19, TVPlatform.entries.size)
        assertEquals(6, TVPlatform.entries.count { it.isAudioDevice })
        assertEquals(13, TVPlatform.entries.count { !it.isAudioDevice })
        val roku = TVDevice(id = "r", name = "Roku", address = "192.168.1.10", platform = TVPlatform.ROKU)
        assertTrue(roku.paired)
        assertTrue(TVCapability.NOW_PLAYING in roku.capabilities)
        assertTrue(TVCapability.HDMI_INPUTS in roku.capabilities)

        val apple = TVDevice(id = "a", name = "Apple TV", address = "192.168.1.11", platform = TVPlatform.APPLE_TV)
        assertFalse(apple.paired)
        assertTrue(TVCapability.SCRUBBING in apple.capabilities)
    }
}
