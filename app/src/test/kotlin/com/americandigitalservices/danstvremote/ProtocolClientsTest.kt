package com.americandigitalservices.danstvremote

import com.americandigitalservices.danstvremote.protocol.common.AdbClient
import com.americandigitalservices.danstvremote.protocol.common.AdbCommand
import com.americandigitalservices.danstvremote.protocol.common.AdbKeyPair
import com.americandigitalservices.danstvremote.protocol.common.AdbPacket
import com.americandigitalservices.danstvremote.protocol.common.WakeOnLan
import com.americandigitalservices.danstvremote.protocol.firetv.FireTvClient
import com.americandigitalservices.danstvremote.protocol.lg.LgTvClient
import com.americandigitalservices.danstvremote.protocol.roku.RokuTvClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungLegacyClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungTvClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread

class ProtocolClientsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun rokuEcp2AuthMathCommandsAndXmlParsing() {
        val transformed = RokuTvClient.ecp2TransformKey()
        assertEquals("F3A278B8-1C6F-44A9-9D89-F1979CA4C6F1", transformed)

        val challenge = "dGVzdC1jaGFsbGVuZ2U="
        val expected = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((challenge + transformed).toByteArray())
        )
        assertEquals(expected, RokuTvClient.ecp2AuthResponse(challenge))

        val cmdJson = RokuTvClient.ecp2CommandJson("key-press", "1", mapOf("param-key" to "Home"))
        val parsed = RokuTvClient.parseEcp2Message(cmdJson)
        assertEquals("key-press", parsed["request"])
        assertEquals("Home", parsed["param-key"])

        val xml = """
            <device-info>
              <udn>29580000-0000-0000-0000-123456789abc</udn>
              <vendor-name>Roku</vendor-name>
              <model-name>Roku Ultra</model-name>
              <user-device-name>Living Room Roku</user-device-name>
              <software-version>16.0.4</software-version>
              <ecp-setting-mode>limited</ecp-setting-mode>
              <is-tv>false</is-tv>
            </device-info>
        """.trimIndent()
        val info = RokuTvClient.parseDeviceInfoXml(xml)
        assertNotNull(info)
        assertEquals("Living Room Roku", info!!.name)
        assertEquals("Roku OS 16.0.4", info.softwareVersion)
        assertEquals("limited", info.ecpMode)

        val apps = RokuTvClient.parseAppsXml(
            """<apps><app id="12">Netflix</app><app id="837">YouTube</app></apps>""",
            host = "192.168.1.20",
        )
        assertEquals(2, apps.size)
        assertEquals("http://192.168.1.20:8060/query/icon/12", apps[0].iconUrl)
        assertEquals("Lit_%20", RokuTvClient.encodeLiteralKey(' '))
    }

    @Test
    fun samsungDeviceInfoPayloadsLegacyFramesAndWakeOnLan() {
        val tizenJson = """
            {
              "device": {
                "OS": "Tizen",
                "TokenAuthSupport": "true",
                "id": "uuid:11111111-2222-3333-4444-555555555555",
                "modelName": "QN43Q60BAFXZA",
                "name": "Bedroom TV",
                "type": "Samsung SmartTV",
                "wifiMac": "AA:BB:CC:DD:EE:01"
              }
            }
        """.trimIndent()
        val info = SamsungTvClient.parseDeviceInfoJson(tizenJson)
        assertNotNull(info)
        assertEquals("Bedroom TV", info!!.name)
        assertTrue(info.tokenAuthSupport)
        assertFalse(info.isLegacyEncrypted)

        val payload = SamsungTvClient.makeKeyPayload("KEY_VOLUP")
        assertTrue(payload.contains("ms.remote.control"))
        assertTrue(payload.contains("KEY_VOLUP"))

        val legacyAuth = SamsungLegacyClient.buildAuthPacket()
        val legacyKey = SamsungLegacyClient.buildKeyPacket("KEY_VOLUP")
        assertTrue(legacyAuth.isNotEmpty())
        assertTrue(legacyKey.isNotEmpty())

        val wol = WakeOnLan.buildMagicPacket("AA:BB:CC:DD:EE:01")
        assertNotNull(wol)
        assertEquals(102, wol!!.size)
        assertNull(WakeOnLan.buildMagicPacket("invalid"))
    }

    @Test
    fun lgWebOsSsdpRegisterAndLaunchPoints() {
        val xml = "<root><device><manufacturer>LG Electronics</manufacturer><friendlyName>Living Room LG</friendlyName><modelName>OLED65C3</modelName><UDN>uuid:lg-123</UDN></device></root>"
        val info = LgTvClient.parseSsdpDescriptionXml(xml, "192.168.1.30")
        assertNotNull(info)
        assertEquals("Living Room LG", info!!.name)

        val reg = LgTvClient.buildRegisterPayload("abc123")
        assertTrue(reg.contains("\"client-key\":\"abc123\""))

        val apps = LgTvClient.parseLaunchPointsJson(
            """{"payload":{"launchPoints":[{"id":"netflix","title":"Netflix","icon":"http://192.168.1.30/n.png"}]}}"""
        )
        assertEquals(1, apps.size)
        assertEquals("Netflix", apps[0].name)
    }

    @Test
    fun fireTvDialParsingWakeupMacAndAppsV2() {
        val ddXml = """
            <root><device>
              <friendlyName>Office TV</friendlyName>
              <manufacturer>Insignia</manufacturer>
              <modelName>NS-43F301NA22</modelName>
              <UDN>uuid:fire-123</UDN>
            </device></root>
        """.trimIndent()
        val parsed = FireTvClient.parseDialDescriptionXml(ddXml, "192.168.1.43")
        assertNotNull(parsed)
        assertEquals("Office TV", parsed!!.name)
        assertEquals("Insignia NS-43F301NA22", parsed.model)

        assertTrue(FireTvClient.isFireTvRemoteDialResponse("<service><name>FireTVRemote</name><state>stopped</state></service>"))
        assertFalse(FireTvClient.isFireTvRemoteDialResponse("<service><name>YouTube</name></service>"))
        assertEquals("aa:bb:cc:dd:ee:ff", FireTvClient.parseSsdpWakeupMac("HTTP/1.1 200 OK\r\nWAKEUP: MAC=AA:BB:CC:DD:EE:FF;Timeout=20\r\n"))

        val apps = FireTvClient.parseAppsV2Json("""[{"appId":"com.netflix.ninja","name":"Netflix","iconUrl":"http://192.168.1.43/icon.png"}]""")
        assertEquals(1, apps.size)
        assertEquals("com.netflix.ninja", apps[0].id)
    }

    @Test
    fun adbPacketKeyGenerationAndLoopbackProbeRejectsNonAdbCamera() = runBlocking {
        val authPkt = AdbPacket(AdbCommand.AUTH, 1, 0, ByteArray(20) { 0x42 })
        assertTrue(AdbClient.isValidAdbProbeResponse(authPkt.serialize()))
        assertFalse(AdbClient.isValidAdbProbeResponse("RTSP/1.0 400 Bad Request\r\n\r\n".toByteArray()))
        assertFalse(AdbClient.isValidAdbProbeResponse(ByteArray(32) { 0x90.toByte() }))

        val keyPair = AdbKeyPair.loadOrCreate(tempFolder.newFolder("adbkeys"))
        assertTrue(keyPair.adbPublicKeyString.endsWith(" DansTVRemote"))
        val rawKeyBytes = Base64.getDecoder().decode(keyPair.adbPublicKeyString.substringBefore(" "))
        assertEquals(524, rawKeyBytes.size)
        val sig = keyPair.signToken(ByteArray(20) { it.toByte() })
        assertEquals(256, sig.size)

        // 1. Mock PTZ camera sending non-ADB bytes -> rejected
        ServerSocket(0).use { camServer ->
            val t = thread {
                runCatching {
                    camServer.accept().use { sock ->
                        sock.getInputStream().read(ByteArray(64))
                        sock.getOutputStream().write("RTSP/1.0 400 Bad Request\r\n\r\n".toByteArray())
                        sock.getOutputStream().flush()
                    }
                }
            }
            assertFalse(AdbClient.probePort("127.0.0.1", camServer.localPort, timeoutMs = 800))
            t.join(1_000)
        }

        // 2. Mock ADB daemon sending AUTH packet -> accepted
        ServerSocket(0).use { adbServer ->
            val t = thread {
                runCatching {
                    adbServer.accept().use { sock ->
                        sock.getInputStream().read(ByteArray(64))
                        sock.getOutputStream().write(authPkt.serialize())
                        sock.getOutputStream().flush()
                    }
                }
            }
            assertTrue(AdbClient.probePort("127.0.0.1", adbServer.localPort, timeoutMs = 800))
            t.join(1_000)
        }
    }
}
