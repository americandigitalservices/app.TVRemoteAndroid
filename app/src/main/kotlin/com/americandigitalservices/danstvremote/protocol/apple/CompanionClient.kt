package com.americandigitalservices.danstvremote.protocol.apple

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungSmartCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class AppleTvDeviceInfo(
    val deviceId: String,
    val name: String,
    val model: String,
    val osVersion: String,
)

/**
 * Pure-Kotlin Apple TV Companion Link client (`:49153`):
 * - AirPlay `/info` `bplist00` probe (filtering out Macs, iPhones, iPads & HomePods)
 * - HAP Pair-Setup (SRP-6a M1→M6, 4-digit PIN)
 * - HAP Pair-Verify (X25519 + Ed25519 M1→M4 + ChaCha20-Poly1305 session)
 * - OPACK HID remote commands, app list & app launching.
 */
class CompanionClient(
    val host: String,
    val port: Int = 49153,
) {
    private val mutex = Mutex()
    private val session = HapSession(padded8ByteNonce = true)
    private val xidGen = AtomicInteger(1)

    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: OutputStream? = null

    // In-progress pair-setup state
    private var pairingSalt: ByteArray? = null
    private var pairingServerPubKey: ByteArray? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    // MARK: - Pair-Setup (4-digit PIN)

    suspend fun startPairing() = mutex.withLock {
        withContext(Dispatchers.IO) {
            openSocketLocked()
            val tlvM1 = Tlv8.write(
                listOf(
                    TlvTag.METHOD to byteArrayOf(0x00),
                    TlvTag.SEQ_NO to byteArrayOf(0x01),
                    TlvTag.FLAGS to byteArrayOf(0x10, 0x00, 0x00, 0x00),
                )
            )
            val m1Body = Opack.pack(
                OpackValue.Dict(
                    mapOf(
                        "_pd" to OpackValue.Bytes(tlvM1),
                        "_pwTy" to OpackValue.IntVal(1),
                    )
                )
            )
            sendFrameLocked(FRAME_PS_START, m1Body)
            val (_, respBody) = readFrameLocked()
            val respDict = (Opack.unpack(respBody) as? OpackValue.Dict)?.entries
                ?: throw Exception("Invalid Apple TV M2 response")
            val pd = (respDict["_pd"] as? OpackValue.Bytes)?.value
                ?: throw Exception("Apple TV did not return pairing challenge")
            val tlv = Tlv8.read(pd)
            tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let { err ->
                throw Exception("Apple TV pairing error ($err)")
            }
            pairingSalt = tlv[TlvTag.SALT.byte] ?: throw Exception("Missing SRP salt")
            pairingServerPubKey = tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing SRP server key")
        }
    }

    suspend fun finishPairing(pin: String): HapCredentials = mutex.withLock {
        withContext(Dispatchers.IO) {
            val salt = pairingSalt ?: throw Exception("Pairing not started")
            val serverB = pairingServerPubKey ?: throw Exception("Pairing not started")

            val srp = HapSrpClient(pin = pin.trim())
            val srpRes = srp.process(serverB, salt)

            // M3: client public key + proof
            val tlvM3 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x03),
                    TlvTag.PUBLIC_KEY to srpRes.clientPublicKey,
                    TlvTag.PROOF to srpRes.clientProof,
                )
            )
            sendFrameLocked(FRAME_PS_NEXT, Opack.pack(OpackValue.Dict(mapOf("_pd" to OpackValue.Bytes(tlvM3)))))
            val (_, m4Body) = readFrameLocked()
            val m4Dict = (Opack.unpack(m4Body) as? OpackValue.Dict)?.entries
                ?: throw Exception("Invalid Apple TV M4 response")
            val m4Tlv = Tlv8.read((m4Dict["_pd"] as? OpackValue.Bytes)?.value ?: ByteArray(0))
            m4Tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let {
                throw Exception("Incorrect Apple TV PIN (error $it)")
            }
            val serverProof = m4Tlv[TlvTag.PROOF.byte] ?: throw Exception("Missing server proof")
            if (!srp.verifyServerProof(serverProof)) {
                throw Exception("Apple TV SRP proof verification failed — check PIN")
            }

            // M5: exchange Ed25519 long-term identity encrypted under Pair-Setup-Encrypt-Key
            val (clientPriv, clientPub) = HapCrypto.generateEd25519KeyPair()
            val clientId = UUID.randomUUID().toString()
            val clientIdBytes = clientId.toByteArray(Charsets.UTF_8)

            val signKey = HapCrypto.hkdfSha512("Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info", srpRes.sessionKey, 32)
            val signature = HapCrypto.ed25519Sign(clientPriv, signKey + clientIdBytes + clientPub)
            val subTlv = Tlv8.write(
                listOf(
                    TlvTag.IDENTIFIER to clientIdBytes,
                    TlvTag.PUBLIC_KEY to clientPub,
                    TlvTag.SIGNATURE to signature,
                )
            )
            val encKey = HapCrypto.hkdfSha512("Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", srpRes.sessionKey, 32)
            val encryptedM5 = HapCrypto.chacha20Poly1305Encrypt(encKey, HapCrypto.hapNonce("PS-Msg05"), subTlv)
            val tlvM5 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x05),
                    TlvTag.ENCRYPTED_DATA to encryptedM5,
                )
            )
            sendFrameLocked(FRAME_PS_NEXT, Opack.pack(OpackValue.Dict(mapOf("_pd" to OpackValue.Bytes(tlvM5)))))

            // M6: decrypt server identity
            val (_, m6Body) = readFrameLocked()
            val m6Dict = (Opack.unpack(m6Body) as? OpackValue.Dict)?.entries
                ?: throw Exception("Invalid Apple TV M6 response")
            val m6Tlv = Tlv8.read((m6Dict["_pd"] as? OpackValue.Bytes)?.value ?: ByteArray(0))
            val encM6 = m6Tlv[TlvTag.ENCRYPTED_DATA.byte] ?: throw Exception("Missing M6 encrypted payload")
            val decM6 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(encKey, HapCrypto.hapNonce("PS-Msg06"), encM6))
            val serverId = decM6[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing server ID")
            val serverPub = decM6[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing server public key")

            pairingSalt = null
            pairingServerPubKey = null
            disconnectLocked()

            HapCredentials(
                clientId = clientId,
                clientPrivateKeyHex = SamsungSmartCrypto.bytesToHexUpper(clientPriv),
                clientPublicKeyHex = SamsungSmartCrypto.bytesToHexUpper(clientPub),
                serverIdHex = SamsungSmartCrypto.bytesToHexUpper(serverId),
                serverPublicKeyHex = SamsungSmartCrypto.bytesToHexUpper(serverPub),
            )
        }
    }

    // MARK: - Pair-Verify & Session Connect

    suspend fun connect(creds: HapCredentials) = mutex.withLock {
        withContext(Dispatchers.IO) {
            openSocketLocked()
            val clientPriv = SamsungSmartCrypto.hexToBytes(creds.clientPrivateKeyHex)
                ?: throw Exception("Corrupt Apple TV private key")
            val serverPub = SamsungSmartCrypto.hexToBytes(creds.serverPublicKeyHex)
                ?: throw Exception("Corrupt Apple TV server key")

            val (ephPriv, ephPub) = HapCrypto.generateX25519KeyPair()
            val tlvM1 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x01),
                    TlvTag.PUBLIC_KEY to ephPub,
                )
            )
            sendFrameLocked(FRAME_PV_START, Opack.pack(OpackValue.Dict(mapOf("_pd" to OpackValue.Bytes(tlvM1)))))
            val (_, m2Body) = readFrameLocked()
            val m2Dict = (Opack.unpack(m2Body) as? OpackValue.Dict)?.entries
                ?: throw Exception("Invalid Apple TV Pair-Verify M2")
            val m2Tlv = Tlv8.read((m2Dict["_pd"] as? OpackValue.Bytes)?.value ?: ByteArray(0))
            val srvEphPub = m2Tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing server ephemeral key")
            val encM2 = m2Tlv[TlvTag.ENCRYPTED_DATA.byte] ?: throw Exception("Missing M2 encrypted data")

            val sharedSecret = HapCrypto.x25519SharedSecret(ephPriv, srvEphPub)
            val verifyEncKey = HapCrypto.hkdfSha512("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", sharedSecret, 32)
            val decM2 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(verifyEncKey, HapCrypto.hapNonce("PV-Msg02"), encM2))
            val srvId = decM2[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing server ID in M2")
            val srvSig = decM2[TlvTag.SIGNATURE.byte] ?: throw Exception("Missing server signature in M2")
            if (!HapCrypto.ed25519Verify(serverPub, srvEphPub + srvId + ephPub, srvSig)) {
                throw Exception("Apple TV identity verification failed")
            }

            // M3
            val clientIdBytes = creds.clientId.toByteArray(Charsets.UTF_8)
            val clientSig = HapCrypto.ed25519Sign(clientPriv, ephPub + clientIdBytes + srvEphPub)
            val subM3 = Tlv8.write(
                listOf(
                    TlvTag.IDENTIFIER to clientIdBytes,
                    TlvTag.SIGNATURE to clientSig,
                )
            )
            val encM3 = HapCrypto.chacha20Poly1305Encrypt(verifyEncKey, HapCrypto.hapNonce("PV-Msg03"), subM3)
            val tlvM3 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x03),
                    TlvTag.ENCRYPTED_DATA to encM3,
                )
            )
            sendFrameLocked(FRAME_PV_NEXT, Opack.pack(OpackValue.Dict(mapOf("_pd" to OpackValue.Bytes(tlvM3)))))
            val (_, m4Body) = readFrameLocked()
            val m4Dict = (Opack.unpack(m4Body) as? OpackValue.Dict)?.entries
                ?: throw Exception("Invalid Apple TV Pair-Verify M4")
            val m4Tlv = Tlv8.read((m4Dict["_pd"] as? OpackValue.Bytes)?.value ?: ByteArray(0))
            m4Tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let {
                throw Exception("Apple TV Pair-Verify rejected ($it) — try unpairing and pairing again")
            }

            // Enable encrypted Companion stream
            val outKey = HapCrypto.hkdfSha512("", "ClientEncrypt-main", sharedSecret, 32)
            val inKey = HapCrypto.hkdfSha512("", "ServerEncrypt-main", sharedSecret, 32)
            session.enable(outputKey = outKey, inputKey = inKey)
            isConnected = true

            // Send _systemInfo hello
            sendOpackRequestLocked(
                "_systemInfo",
                mapOf(
                    "_bf" to OpackValue.IntVal(0),
                    "_cf" to OpackValue.IntVal(512),
                    "_name" to OpackValue.Str("Dan's TV Remote"),
                    "_model" to OpackValue.Str("Android"),
                ),
            )
        }
    }

    suspend fun sendCommand(command: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val hidCode = mapCommandToHidCode(command) ?: return@withContext
            sendHidButtonLocked(hidCode, state = 1)
            sendHidButtonLocked(hidCode, state = 2)
        }
    }

    suspend fun launchApp(bundleId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            sendOpackRequestLocked("_launchApplication", mapOf("_bundleID" to OpackValue.Str(bundleId)))
        }
    }

    suspend fun fetchApps(): List<TVApp> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val resp = runCatching {
                sendOpackRequestLocked("_fetchLaunchableApplications", emptyMap())
            }.getOrNull() ?: return@withContext emptyList()
            val c = (resp["_c"] as? OpackValue.Dict)?.entries ?: return@withContext emptyList()
            val appsMap = (c["_la"] as? OpackValue.Dict)?.entries ?: return@withContext emptyList()
            appsMap.mapNotNull { (bundleId, v) ->
                val name = (v as? OpackValue.Str)?.value ?: return@mapNotNull null
                TVApp(id = bundleId, name = name)
            }.sortedBy { it.name.lowercase() }
        }
    }

    fun disconnect() {
        disconnectLocked()
    }

    private fun sendHidButtonLocked(hidCode: Int, state: Int) {
        val xid = xidGen.getAndIncrement().toLong()
        val payload = Opack.pack(
            OpackValue.Dict(
                mapOf(
                    "_i" to OpackValue.Str("_hidC"),
                    "_t" to OpackValue.IntVal(2),
                    "_x" to OpackValue.IntVal(xid),
                    "_c" to OpackValue.Dict(
                        mapOf(
                            "_hBtS" to OpackValue.IntVal(state.toLong()),
                            "_hidC" to OpackValue.IntVal(hidCode.toLong()),
                        )
                    ),
                )
            )
        )
        sendFrameLocked(FRAME_E_OPACK, payload)
    }

    private fun sendOpackRequestLocked(id: String, content: Map<String, OpackValue>): Map<String, OpackValue> {
        val xid = xidGen.getAndIncrement().toLong()
        val payload = Opack.pack(
            OpackValue.Dict(
                mapOf(
                    "_i" to OpackValue.Str(id),
                    "_t" to OpackValue.IntVal(2),
                    "_x" to OpackValue.IntVal(xid),
                    "_c" to OpackValue.Dict(content),
                )
            )
        )
        sendFrameLocked(FRAME_E_OPACK, payload)
        repeat(6) {
            val (_, body) = readFrameLocked()
            val dict = (Opack.unpack(body) as? OpackValue.Dict)?.entries ?: return@repeat
            if ((dict["_x"] as? OpackValue.IntVal)?.value == xid) return dict
        }
        return emptyMap()
    }

    private fun openSocketLocked() {
        disconnectLocked()
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 4_000)
        sock.soTimeout = 6_000
        socket = sock
        input = BufferedInputStream(sock.getInputStream())
        output = sock.getOutputStream()
    }

    private fun disconnectLocked() {
        isConnected = false
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun sendFrameLocked(frameType: Int, body: ByteArray) {
        val out = output ?: throw Exception("Apple TV not connected")
        val hdr = byteArrayOf(
            frameType.toByte(),
            ((body.size ushr 16) and 0xFF).toByte(),
            ((body.size ushr 8) and 0xFF).toByte(),
            (body.size and 0xFF).toByte(),
        )
        val wire = if (session.isEnabled && frameType == FRAME_E_OPACK) {
            val encrypted = session.encrypt(body)
            byteArrayOf(
                frameType.toByte(),
                ((encrypted.size ushr 16) and 0xFF).toByte(),
                ((encrypted.size ushr 8) and 0xFF).toByte(),
                (encrypted.size and 0xFF).toByte(),
            ) + encrypted
        } else {
            hdr + body
        }
        out.write(wire)
        out.flush()
    }

    private fun readFrameLocked(): Pair<Int, ByteArray> {
        val inp = input ?: throw Exception("Apple TV not connected")
        val hdr = ByteArray(4)
        readExact(inp, hdr)
        val type = hdr[0].toInt() and 0xFF
        val len = ((hdr[1].toInt() and 0xFF) shl 16) or
            ((hdr[2].toInt() and 0xFF) shl 8) or
            (hdr[3].toInt() and 0xFF)
        val payload = ByteArray(len)
        if (len > 0) readExact(inp, payload)
        val plain = if (session.isEnabled && type == FRAME_E_OPACK) session.decrypt(payload) else payload
        return type to plain
    }

    private fun readExact(inp: BufferedInputStream, dst: ByteArray) {
        var off = 0
        while (off < dst.size) {
            val n = inp.read(dst, off, dst.size - off)
            if (n <= 0) throw Exception("Apple TV closed connection")
            off += n
        }
    }

    companion object {
        private const val FRAME_PS_START = 0x03
        private const val FRAME_PS_NEXT = 0x04
        private const val FRAME_PV_START = 0x05
        private const val FRAME_PV_NEXT = 0x06
        private const val FRAME_E_OPACK = 0x08

        fun isExcludedNonAppleTvModel(model: String): Boolean {
            val lower = model.trim().lowercase()
            if (lower.isEmpty() || lower.startsWith("appletv")) return false
            return listOf("mac", "imac", "iphone", "ipad", "ipod", "audioaccessory", "watch", "realitydevice")
                .any { lower.startsWith(it) }
        }

        suspend fun probeDeviceInfo(host: String, airplayPort: Int = 7000, timeoutMs: Long = 1_500): AppleTvDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$airplayPort/info").get().build()
                    val bytes = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        resp.body?.bytes()
                    } ?: return@withContext null
                    val dict = BPlistReader.parseDictionary(bytes) ?: return@withContext null
                    val model = dict["model"]?.toString().orEmpty()
                    if (isExcludedNonAppleTvModel(model)) return@withContext null
                    if (!model.startsWith("AppleTV", ignoreCase = true)) {
                        // Verify Companion :49153 is genuinely open
                        val compOk = runCatching {
                            Socket().use { s -> s.connect(InetSocketAddress(host, 49153), 650); true }
                        }.getOrDefault(false)
                        if (!compOk) return@withContext null
                    }
                    AppleTvDeviceInfo(
                        deviceId = dict["deviceID"]?.toString() ?: dict["macAddress"]?.toString() ?: "appletv-$host",
                        name = dict["name"]?.toString() ?: "Apple TV",
                        model = prettifyModel(model),
                        osVersion = dict["osBuildVersion"]?.toString() ?: "tvOS",
                    )
                }.getOrNull()
            }

        private fun prettifyModel(raw: String): String = when {
            raw.startsWith("AppleTV14") -> "Apple TV 4K (3rd gen)"
            raw.startsWith("AppleTV11") -> "Apple TV 4K (2nd gen)"
            raw.startsWith("AppleTV6") -> "Apple TV 4K (1st gen)"
            raw.startsWith("AppleTV5") -> "Apple TV HD"
            raw.isBlank() -> "Apple TV"
            else -> raw
        }

        fun mapCommandToHidCode(command: String): Int? = when (command) {
            "up" -> 1
            "down" -> 2
            "left" -> 3
            "right" -> 4
            "menu" -> 5
            "select" -> 6
            "home", "exit" -> 7
            "volume_up" -> 8
            "volume_down" -> 9
            "play_pause", "play", "pause" -> 14
            "turn_on" -> 17
            "turn_off" -> 18
            else -> null
        }
    }
}
