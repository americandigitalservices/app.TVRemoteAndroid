package com.americandigitalservices.danstvremote

import com.americandigitalservices.danstvremote.model.CachedTVDevice
import com.americandigitalservices.danstvremote.model.StoredDeviceCredentials
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.storage.CredentialStore
import com.americandigitalservices.danstvremote.sync.LocalWatchSync
import com.americandigitalservices.danstvremote.sync.LocalWatchSyncServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.AEADBadTagException

class LocalWatchSyncTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun encryptAndDecryptWatchSyncBundleRoundTrip() {
        val sourceStore = CredentialStore(tempFolder.newFolder("phone"))
        val roku = CachedTVDevice(
            deviceId = "roku-den",
            name = "Den Roku",
            host = "192.168.1.40",
            platform = TVPlatform.ROKU,
            model = "Roku Ultra",
            os = "Roku OS",
            servicePort = 8060,
        )
        val samsung = CachedTVDevice(
            deviceId = "samsung-lr",
            name = "Living Room Samsung",
            host = "192.168.1.41",
            platform = TVPlatform.SAMSUNG,
            model = "TU690T",
            os = "Tizen",
            servicePort = 8002,
        )
        sourceStore.rememberDevice(roku)
        sourceStore.rememberDevice(samsung)
        sourceStore.setCredentials(StoredDeviceCredentials(platform = TVPlatform.ROKU), roku.deviceId)
        sourceStore.setCredentials(
            StoredDeviceCredentials(platform = TVPlatform.SAMSUNG, samsungToken = "tok-12345"),
            samsung.deviceId,
        )
        sourceStore.setCustomDeviceName("Cinema TV", samsung.deviceId)
        sourceStore.setLinkedAudioDeviceId("denon-1", samsung.deviceId)

        val bundle = sourceStore.exportSyncBundle(lastConnectedDeviceId = samsung.deviceId)
        val pin = "482915"
        val envelope = LocalWatchSync.encryptBundle(bundle, pin)

        // Wrong PIN must fail GCM tag verification
        try {
            LocalWatchSync.decryptBundle(envelope, "000000")
            fail("Expected AEADBadTagException with wrong PIN")
        } catch (_: AEADBadTagException) {
            // expected
        }

        // Correct PIN decrypts and imports into watch store cleanly
        val decrypted = LocalWatchSync.decryptBundle(envelope, pin)
        val watchStore = CredentialStore(tempFolder.newFolder("watch"))
        val count = watchStore.importSyncBundle(decrypted)
        assertEquals(2, count)
        assertEquals("tok-12345", watchStore.credentials(samsung.deviceId)?.samsungToken)
        assertEquals("Cinema TV", watchStore.customDeviceName(samsung.deviceId))
        assertEquals("denon-1", watchStore.linkedAudioDeviceId(samsung.deviceId))
        assertEquals(samsung.deviceId, decrypted.lastConnectedDeviceId)
    }

    @Test
    fun beaconParserValidatesPrivateLanHosts() {
        val msg = LocalWatchSync.formatBeaconMessage(port = 51234, tvCount = 3, deviceName = "Pixel 9")
        val valid = LocalWatchSync.parseBeaconMessage(msg, "192.168.1.22")
        assertNotNull(valid)
        assertEquals(51234, valid!!.port)
        assertEquals(3, valid.tvCount)
        assertEquals("Pixel 9", valid.deviceName)

        // Public IP must be rejected
        assertNull(LocalWatchSync.parseBeaconMessage(msg, "8.8.8.8"))
        assertNull(LocalWatchSync.parseBeaconMessage("OTHER_PROTO|1234|1|Phone", "192.168.1.22"))
    }

    @Test
    fun localSyncServerTransfersEncryptedBundleOverLoopback() = runBlocking {
        val sourceStore = CredentialStore(tempFolder.newFolder("phone_srv"))
        val roku = CachedTVDevice(
            deviceId = "roku-1",
            name = "Roku Ultra",
            host = "192.168.1.77",
            platform = TVPlatform.ROKU,
            model = "Roku Ultra",
            os = "Roku OS",
            servicePort = 8060,
        )
        sourceStore.rememberDevice(roku)
        sourceStore.setCredentials(StoredDeviceCredentials(platform = TVPlatform.ROKU), roku.deviceId)

        val pin = "739204"
        var served = false
        val server = LocalWatchSyncServer(
            bundle = sourceStore.exportSyncBundle(lastConnectedDeviceId = roku.deviceId),
            deviceName = "Test Phone",
            pin = pin,
            onSynced = { served = true },
        )
        val port = server.start(this, timeoutMs = 10_000L)
        try {
            val discovered = LocalWatchSync.DiscoveredSyncHost(
                host = "127.0.0.1",
                port = port,
                deviceName = "Test Phone",
                tvCount = 1,
            )
            val bundle = LocalWatchSync.fetchAndDecrypt(discovered, pin)
            assertTrue(served)
            assertEquals(1, bundle.cachedDevices.size)
            assertEquals("Roku Ultra", bundle.cachedDevices[roku.deviceId]?.name)
        } finally {
            server.stop()
        }
    }
}
