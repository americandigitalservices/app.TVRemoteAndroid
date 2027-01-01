package com.americandigitalservices.danstvremote

import com.americandigitalservices.danstvremote.protocol.androidtv.AndroidTvIdentity
import com.americandigitalservices.danstvremote.protocol.androidtv.AndroidTvProto
import com.americandigitalservices.danstvremote.protocol.audio.DenonMarantzClient
import com.americandigitalservices.danstvremote.protocol.audio.LgSoundbarClient
import com.americandigitalservices.danstvremote.protocol.audio.OnkyoPioneerClient
import com.americandigitalservices.danstvremote.protocol.audio.SamsungSoundbarClient
import com.americandigitalservices.danstvremote.protocol.audio.SonosClient
import com.americandigitalservices.danstvremote.protocol.audio.YamahaMusicCastClient
import com.americandigitalservices.danstvremote.protocol.brands.HisenseVidaaClient
import com.americandigitalservices.danstvremote.protocol.brands.MqttPacketCodec
import com.americandigitalservices.danstvremote.protocol.brands.PanasonicVieraClient
import com.americandigitalservices.danstvremote.protocol.brands.PanasonicVieraCrypto
import com.americandigitalservices.danstvremote.protocol.brands.PhilipsTvClient
import com.americandigitalservices.danstvremote.protocol.brands.SharpAquosClient
import com.americandigitalservices.danstvremote.protocol.brands.SonyBraviaClient
import com.americandigitalservices.danstvremote.protocol.brands.VestelTvClient
import com.americandigitalservices.danstvremote.protocol.brands.VizioTvClient
import com.americandigitalservices.danstvremote.protocol.common.AdbClient
import com.americandigitalservices.danstvremote.protocol.common.AdbCommand
import com.americandigitalservices.danstvremote.protocol.common.AdbKeyPair
import com.americandigitalservices.danstvremote.protocol.common.AdbPacket
import com.americandigitalservices.danstvremote.protocol.common.WakeOnLan
import com.americandigitalservices.danstvremote.protocol.firetv.FireTvClient
import com.americandigitalservices.danstvremote.protocol.lg.LgNetCastClient
import com.americandigitalservices.danstvremote.protocol.lg.LgTvClient
import com.americandigitalservices.danstvremote.protocol.roku.RokuTvClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungEncryptedClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungLegacyClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungSmartCrypto
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungTvClient
import com.americandigitalservices.danstvremote.discovery.DeviceDiscovery
import com.americandigitalservices.danstvremote.storage.AppIconRepository
import com.americandigitalservices.danstvremote.storage.AppUpdateChecker
import com.americandigitalservices.danstvremote.storage.CredentialStore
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

        // Samsung Tizen installed apps + app_type + alternate IDs + launch payload
        val installedJson = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"event":"ed.installedApp.get","data":{"data":[{"appId":"111299001912","name":"YouTube","app_type":2},{"appId":"11101200001","name":"Netflix","app_type":4}]}}"""
        ) as kotlinx.serialization.json.JsonObject
        val parsedInstalled = SamsungTvClient.parseInstalledApps(installedJson)
        assertEquals(listOf("Netflix", "YouTube"), parsedInstalled.apps.map { it.name })
        assertEquals(2, parsedInstalled.appTypes["111299001912"])
        assertEquals(4, parsedInstalled.appTypes["11101200001"])
        assertEquals("DEEP_LINK", SamsungTvClient.actionTypeForApp(2))
        assertEquals("NATIVE_LAUNCH", SamsungTvClient.actionTypeForApp(4))
        assertTrue(SamsungTvClient.candidateAppIds("3201907018807").contains("11101200001"))
        assertTrue(SamsungTvClient.candidateAppIds("111299001912").contains("9Ur5IzDKqV.TizenYouTube"))
        val nativePayload = SamsungTvClient.makeLaunchPayload("11101200001", "NATIVE_LAUNCH")
        assertTrue(nativePayload.contains("\"action_type\":\"NATIVE_LAUNCH\""))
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

    @Test
    fun samsungSmartViewEncryptedCryptoAndCredentials() {
        val hello = SamsungSmartCrypto.generateServerHello("654321", "1234")
        assertNotNull(hello)
        assertEquals(16, hello!!.aesKey.size)
        assertTrue(hello.serverHello.size > 140)

        // Verify 10-round AES-128 against NIST FIPS-197 test vector
        val fipsKey = SamsungSmartCrypto.hexToBytes("000102030405060708090a0b0c0d0e0f")!!
        val fipsPlain = SamsungSmartCrypto.hexToBytes("00112233445566778899aabbccddeeff")!!
        val aes10 = SamsungSmartCrypto.aes128EncryptBlock(fipsPlain, fipsKey, rounds = 10)
        assertEquals("69C4E0D86A7B0430D8CDB78070B4C55A", SamsungSmartCrypto.bytesToHexUpper(aes10!!))

        // Verify 3-round Samsung transform differs from 10-round AES
        val transformed = SamsungSmartCrypto.applyKeyTransform(fipsPlain)
        assertNotNull(transformed)
        assertEquals(16, transformed!!.size)
        assertFalse(transformed.contentEquals(aes10))

        // Verify server/client acknowledge helpers
        val skPrime = ByteArray(20) { (it + 1).toByte() }
        val srvAck = SamsungSmartCrypto.generateServerAcknowledge(skPrime)
        assertTrue(srvAck.startsWith("0103000000000000000014"))
        val expectedClientAck = "0104000000000000000014" +
            SamsungSmartCrypto.bytesToHexUpper(SamsungSmartCrypto.sha1(skPrime + byteArrayOf(0x02))) +
            "0000000000"
        assertTrue(SamsungSmartCrypto.verifyClientAcknowledge(expectedClientAck, skPrime))
        assertFalse(SamsungSmartCrypto.verifyClientAcknowledge(srvAck, skPrime))

        // Verify Socket.IO encrypted command frame & hj3 credential round-trip
        val frame = SamsungSmartCrypto.buildEncryptedCommandFrame("KEY_VOLUP", sessionId = 42, ctxKey = transformed)
        assertTrue(frame.startsWith("5::/com.samsung.companion:"))
        assertTrue(frame.contains("\"Session_Id\":42"))

        val encoded = SamsungEncryptedClient.encodeStoredCredential(42, transformed)
        assertTrue(SamsungEncryptedClient.isEncryptedToken(encoded))
        val decoded = SamsungEncryptedClient.decodeStoredCredential(encoded)
        assertNotNull(decoded)
        assertEquals(42, decoded!!.first)
        assertTrue(transformed.contentEquals(decoded.second))

        // Step 1 / Step 2 JSON regex parsers
        val s1 = SamsungEncryptedClient.parseStep1Response("""{"PluginReplay":{"request_id":"7","GeneratorClientHello":"AABBCC"}}""")
        assertEquals("7" to "AABBCC", s1)
        val s2 = SamsungEncryptedClient.parseStep2Response("""{"PluginReplay":{"ClientAckMsg":"DDEEFF","session_id":99}}""")
        assertEquals("DDEEFF" to 99, s2)
    }

    @Test
    fun additionalSevenBrandsMappersAndParsers() {
        // Vizio
        assertEquals(5 to 1, VizioTvClient.mapCommand("volume_up"))
        assertEquals(11 to 0, VizioTvClient.mapCommand("turn_off"))

        // Sony Bravia
        val ircc = SonyBraviaClient.mapCommandToIrcc("volume_up")
        assertNotNull(ircc)
        val soap = SonyBraviaClient.buildIrccSoap(ircc!!)
        assertTrue(soap.contains("<IRCCCode>$ircc</IRCCCode>"))

        // Philips JointSpace
        assertEquals("CursorUp", PhilipsTvClient.mapKey("up"))
        assertEquals("Standby", PhilipsTvClient.mapKey("turn_off"))

        // Panasonic VIERA
        val pKey = PanasonicVieraClient.mapKey("mute")
        assertEquals("NRC_MUTE-ONOFF", pKey)
        assertTrue(PanasonicVieraClient.buildSoapCommand(pKey!!).contains("NRC_MUTE-ONOFF"))

        // Vestel Smart Center
        assertEquals(1016, VestelTvClient.mapKeyCode("volume_up"))
        assertEquals(1053, VestelTvClient.mapKeyCode("select"))

        // Sharp Aquos
        assertEquals("POWR1   ", SharpAquosClient.mapCommand("turn_on"))
        assertEquals("IAVD2   ", SharpAquosClient.mapCommand("hdmi2"))

        // Hisense VIDAA SSDP & MQTT 3.1.1 packet codec
        val hisenseXml = "<root><device><manufacturer>Hisense</manufacturer><friendlyName>Family Room Hisense</friendlyName><modelName>U8K</modelName><UDN>uuid:hisense-01</UDN></device></root>"
        val hisense = HisenseVidaaClient.parseSsdpDescriptionXml(hisenseXml, "192.168.1.90")
        assertNotNull(hisense)
        assertEquals("Family Room Hisense", hisense!!.name)
        assertNull(HisenseVidaaClient.parseSsdpDescriptionXml("<root><device><manufacturer>Other</manufacturer></device></root>", "192.168.1.91"))

        val mqttPub = MqttPacketCodec.buildPublish("/remoteapp/tv/remote_service/c1/actions/sendkey", "KEY_UP")
        assertEquals("/remoteapp/tv/remote_service/c1/actions/sendkey" to "KEY_UP", MqttPacketCodec.parsePublish(mqttPub))
        assertEquals(0, MqttPacketCodec.parseConnAck(byteArrayOf(0x20, 0x02, 0x00, 0x00)))

        // LG NetCast XML & key mapping
        assertEquals(24, LgNetCastClient.mapCommandToKeyCode("volume_up"))
        assertEquals("sess-42", LgNetCastClient.parseSessionId("<envelope><session>sess-42</session></envelope>"))
        assertTrue(LgNetCastClient.buildKeyCommandXml(24, "sess-42").contains("<value>24</value>"))

        // Philips JointSpace v6 HMAC-SHA1 signature & HTTP Digest auth header
        assertNotNull(PhilipsTvClient.computePairingSignature(123456789L, "4321"))
        val digestHeader = PhilipsTvClient.buildDigestAuthorizationHeader(
            wwwAuthenticate = """Digest realm="JointSpace", nonce="abcdef123456", qop="auth"""",
            username = "u1",
            password = "p1",
            method = "POST",
            uri = "/6/input/key",
            cnonce = "0011223344556677",
        )
        assertNotNull(digestHeader)
        assertTrue(digestHeader!!.startsWith("Digest "))
        assertTrue(digestHeader.contains("""username="u1""""))

        // Panasonic VIERA 2018+ AES-128-CBC / HMAC-SHA256 round-trip
        val iv = ByteArray(16) { (it + 3).toByte() }
        val pKeys = PanasonicVieraCrypto.deriveSessionKeys(iv)!!
        val pEnc = PanasonicVieraCrypto.encryptPayload("<X_PinCode>1234</X_PinCode>", pKeys)!!
        assertEquals("<X_PinCode>1234</X_PinCode>", PanasonicVieraCrypto.decryptPayload(pEnc, pKeys))

        // Sharp Aquos credential parsing
        assertEquals("admin" to "secret", SharpAquosClient.parseCredentialInput("admin:secret"))

        // Android TV Remote v2 X.509 identity + pairing secret + protobuf framing
        val atvId = AndroidTvIdentity.loadOrCreate(tempFolder.newFolder("atvcert"))
        assertEquals("CN=DansTVRemote", atvId.certificate.subjectX500Principal.name)
        val nonce = byteArrayOf(0x12, 0x34)
        val md = MessageDigest.getInstance("SHA-256").apply {
            update(atvId.modulusBytes); update(atvId.exponentBytes)
            update(atvId.modulusBytes); update(atvId.exponentBytes)
            update(nonce)
        }.digest()
        val pinHex = "%02X%02X%02X".format(md[0].toInt() and 0xFF, 0x12, 0x34)
        val computedSecret = AndroidTvIdentity.computePairingSecret(
            atvId.modulusBytes, atvId.exponentBytes, atvId.modulusBytes, atvId.exponentBytes, pinHex
        )
        assertTrue(md.contentEquals(computedSecret))
        assertTrue(AndroidTvProto.frame(AndroidTvProto.remoteKeyInject(24)).size > 4)

        // App icon repository helpers (LAN-only direct TV URLs + iTunes Lookup parser)
        val itunesSample = """{"resultCount":1,"results":[{"artworkUrl100":"https://example.com/100.jpg","artworkUrl512":"https://example.com/512.jpg"}]}"""
        assertEquals("https://example.com/512.jpg", AppIconRepository.parseItunesArtworkUrl(itunesSample))
        assertEquals("com.apple.tv", AppIconRepository.appleStoreBundleIds["com.apple.TVWatchList"])
        assertTrue(AppIconRepository.isLocalNetworkUrl("http://192.168.1.50:8060/query/icon/12"))
        assertTrue(AppIconRepository.isLocalNetworkUrl("https://10.0.0.12:3001/icon.png"))
        assertTrue(AppIconRepository.isLocalNetworkUrl("http://172.16.4.20:8080/icon.png"))
        assertTrue(AppIconRepository.isLocalNetworkUrl("http://livingroom.local:8060/query/icon/12"))
        assertFalse(AppIconRepository.isLocalNetworkUrl("https://itunes.apple.com/lookup?bundleId=com.example.app"))
        assertFalse(AppIconRepository.isLocalNetworkUrl("https://example.com/icon.png"))
        assertFalse(AppIconRepository.isLocalNetworkUrl(null))
        assertTrue(AppIconRepository.isLikelyImage(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47) + ByteArray(20)))
        assertFalse(AppIconRepository.isLikelyImage("<html>Not Found</html>".toByteArray()))

        // Discovery auto-scan exclusions (emulator NAT bridge, loopback, own IP)
        assertTrue(DeviceDiscovery.isExcludedAutoScanHost("10.0.2.2", setOf("10.0.2.15")))
        assertTrue(DeviceDiscovery.isExcludedAutoScanHost("10.0.2.15", setOf("10.0.2.15")))
        assertTrue(DeviceDiscovery.isExcludedAutoScanHost("10.0.2.2", emptySet()))
        assertTrue(DeviceDiscovery.isExcludedAutoScanHost("127.0.0.1", emptySet()))
        assertTrue(DeviceDiscovery.isExcludedAutoScanHost("192.168.1.42", setOf("192.168.1.42")))
        assertFalse(DeviceDiscovery.isExcludedAutoScanHost("192.168.1.50", setOf("192.168.1.42")))

        // GitHub Releases update checker helpers
        assertTrue(AppUpdateChecker.compareSemver("1.0.0-debug", "1.0.1") < 0)
        assertEquals(0, AppUpdateChecker.compareSemver("v1.0.0", "1.0.0"))
        assertTrue(AppUpdateChecker.compareSemver("1.10.0", "1.9.0") > 0)
        val parsedRelease = AppUpdateChecker.parseLatestReleaseJson(
            """{"tag_name":"v1.2.0","html_url":"https://github.com/org/repo/releases/tag/v1.2.0","assets":[{"browser_download_url":"https://github.com/org/repo/releases/download/v1.2.0/DansTVRemote-1.2.0.apk"}]}"""
        )
        assertNotNull(parsedRelease)
        assertEquals("1.2.0", parsedRelease!!.version)
        assertTrue(parsedRelease.apkDownloadUrl!!.endsWith(".apk"))
    }

    @Test
    fun audioReceiverAndSoundbarProtocolsAndLinkedAudioPersistence() {
        // 1. Denon / Marantz AVR
        val denonXml = "<Device_Info><FriendlyName>Theater Denon</FriendlyName><ModelName>AVR-X3800H</ModelName><MacAddress>001122334455</MacAddress></Device_Info>"
        val denon = DenonMarantzClient.parseSsdpOrDeviceXml(denonXml, "192.168.1.90")
        assertNotNull(denon)
        assertEquals("Theater Denon", denon!!.name)
        assertEquals("MVUP", DenonMarantzClient.mapCommandToAvrCode("volume_up"))
        assertEquals("PWSTANDBY", DenonMarantzClient.mapCommandToAvrCode("turn_off"))

        // 2. Yamaha MusicCast
        val yamaha = YamahaMusicCastClient.parseDeviceInfoJson(
            """{"response_code":0,"model_name":"RX-V6A","device_id":"00A0DE123456","api_version":2.08}""",
            "192.168.1.91",
        )
        assertNotNull(yamaha)
        assertEquals("Yamaha RX-V6A", yamaha!!.name)
        assertEquals("/YamahaExtendedControl/v1/main/setVolume?volume=up&step=3", YamahaMusicCastClient.mapCommandToYxcPath("volume_up"))

        // 3. Sonos
        val sonosXml = "<root><device><roomName>Living Room</roomName><modelName>Sonos Arc</modelName><UDN>uuid:RINCON_000E5812345601400</UDN><softwareVersion>16.1</softwareVersion></device></root>"
        val sonos = SonosClient.parseDeviceDescriptionXml(sonosXml, "192.168.1.92")
        assertNotNull(sonos)
        assertEquals("Living Room (Sonos)", sonos!!.name)
        assertEquals("RINCON_000E5812345601400", sonos.id)
        assertTrue(SonosClient.buildSoapEnvelope("urn:schemas-upnp-org:service:RenderingControl:1", "SetRelativeVolume", "<Adjustment>3</Adjustment>").contains("u:SetRelativeVolume"))

        // 4. Onkyo / Pioneer eISCP
        val eiscp = OnkyoPioneerClient.buildEiscpPacket("MVLUP")
        assertEquals("ISCP", String(eiscp, 0, 4, Charsets.US_ASCII))
        assertEquals(16 + 8, eiscp.size)
        val onkyo = OnkyoPioneerClient.parseEcnResponse("!1ECNTX-NR6100/60128/DX/0009B0112233", "192.168.1.93")
        assertNotNull(onkyo)
        assertEquals("Onkyo TX-NR6100", onkyo!!.name)
        assertEquals("AMTTG", OnkyoPioneerClient.mapCommandToEiscp("mute"))

        // 5. Samsung Soundbar WAM
        val uic = SamsungSoundbarClient.encodeUicCommand("""<name>SetVolume</name><p type="dec" name="volume" val="15"/>""")
        assertTrue(uic.contains("%3Cname%3ESetVolume%3C/name%3E"))
        assertFalse(uic.contains("%2F"))
        val sb = SamsungSoundbarClient.parseSpkNameXml("""<UIC><response result="ok"><spkname><![CDATA[Living Room Q990]]></spkname></response></UIC>""", "192.168.1.94")
        assertNotNull(sb)
        assertEquals("Living Room Q990", sb!!.name)

        // 6. LG Soundbar Temescal AES-256-CBC round-trip
        val lgJson = """{"cmd":"set","data":{"i_vol":22},"msg":"SPK_LIST_VIEW_INFO"}"""
        val lgFrame = LgSoundbarClient.encryptPacket(lgJson)
        assertEquals(0x10.toByte(), lgFrame[0])
        assertEquals(lgJson, LgSoundbarClient.decryptPayload(lgFrame.copyOfRange(5, lgFrame.size)))

        // 7. Linked Audio Device persistence
        val dir = tempFolder.newFolder("audio-link")
        val s1 = CredentialStore(dir)
        s1.setLinkedAudioDeviceId(sonos.id, "apple-tv-1")
        val s2 = CredentialStore(dir)
        assertEquals(sonos.id, s2.linkedAudioDeviceId("apple-tv-1"))
        s2.setLinkedAudioDeviceId(null, "apple-tv-1")
        val s3 = CredentialStore(dir)
        assertNull(s3.linkedAudioDeviceId("apple-tv-1"))
    }

    @Test
    fun rokuMediaPlayerPhotoSlideshowAndScreensaverNowPlaying() {
        val rmpActive = RokuTvClient.parseActiveAppFullXml("""<active-app><app id="2213" type="appl">Roku Media Player</app></active-app>""")
        val closed = RokuTvClient.parseMediaPlayerXml("""<player error="false" state="close"/>""")
        val rmpNp = RokuTvClient.buildNowPlayingInfo(rmpActive, closed)
        assertEquals("Roku Media Player", rmpNp.title)
        assertEquals("USB / Local Media", rmpNp.artist)
        assertEquals("Active", rmpNp.deviceState)
        assertEquals("2213", rmpNp.appId)

        val photo = RokuTvClient.parseMediaPlayerXml("""<player error="false" state="photo"><plugin id="2213" name="Roku Media Player"/></player>""")
        val photoNp = RokuTvClient.buildNowPlayingInfo(rmpActive, photo)
        assertEquals("Playing", photoNp.deviceState)
        assertEquals("Photo", photoNp.mediaType)
        assertEquals("Photo Slideshow", photoNp.artist)

        val ssActive = RokuTvClient.parseActiveAppFullXml("""<active-app><app>Roku</app><screensaver id="55545" type="ssvr">Photo Streams</screensaver></active-app>""")
        val ssNp = RokuTvClient.buildNowPlayingInfo(ssActive, closed)
        assertEquals("Photo Streams", ssNp.title)
        assertEquals("Playing", ssNp.deviceState)

        val homeActive = RokuTvClient.parseActiveAppFullXml("""<active-app><app>Roku</app></active-app>""")
        val homeNp = RokuTvClient.buildNowPlayingInfo(homeActive, closed)
        assertNull(homeNp.title)
        assertEquals("Idle", homeNp.deviceState)
    }
}
