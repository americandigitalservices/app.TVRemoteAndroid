package com.americandigitalservices.danstvremote.protocol.apple

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungSmartCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import kotlin.random.Random

data class AppleTvDeviceInfo(
    val deviceId: String,
    val name: String,
    val model: String,
    val osVersion: String,
)

/**
 * Pure-Kotlin Apple TV Companion Link client (`:49153`):
 * - AirPlay `/info` `bplist00` probe (filtering out Macs, iPhones, iPads & HomePods)
 * - HAP Pair-Setup (SRP-6a M1→M6, 4-digit PIN, persistent Ed25519 identity)
 * - HAP Pair-Verify (X25519 + Ed25519 M1→M4 with `_auTy = 4`)
 * - Companion whole-frame ChaCha20-Poly1305 (raw 12-byte LE counter nonce, 4-byte header AAD)
 * - OPACK session setup (`_systemInfo`, `_touchStart`, `_sessionStart`, `TVRCSessionStart`),
 *   HID remote commands, app list (`FetchLaunchableApplicationsEvent`), and app launch (`_launchApp`).
 */
class CompanionClient(
    val host: String,
    val port: Int = 49153,
) {
    private val mutex = Mutex()
    private val xidGen = AtomicInteger(Random.nextInt(1, 50_000))

    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: OutputStream? = null
    private var cipher: CompanionFrameCipher? = null

    // In-progress pair-setup state
    private var pairingSalt: ByteArray? = null
    private var pairingServerPubKey: ByteArray? = null
    private var cachedTextSessionUuid: ByteArray? = null
    private var lastSentLiveText: String = ""
    private val baseTimeNs: Long = System.nanoTime()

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
                )
            )
            val m1Body = Opack.pack(
                OpackValue.Dict(
                    linkedMapOf(
                        "_pd" to OpackValue.Bytes(tlvM1),
                        "_pwTy" to OpackValue.IntVal(1),
                        "_x" to OpackValue.IntVal(xidGen.getAndIncrement().toLong()),
                    )
                )
            )
            sendFrameLocked(FRAME_PS_START, m1Body)
            val respDict = readExpectedAuthDictLocked(FRAME_PS_NEXT)
            val tlv = extractPairingTlv(respDict)
            pairingSalt = tlv[TlvTag.SALT.byte] ?: throw Exception("Missing SRP salt from Apple TV")
            pairingServerPubKey = tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing SRP server key from Apple TV")
        }
    }

    suspend fun finishPairing(pin: String): HapCredentials = mutex.withLock {
        withContext(Dispatchers.IO) {
            val salt = pairingSalt ?: throw Exception("Pairing not started")
            val serverB = pairingServerPubKey ?: throw Exception("Pairing not started")

            val (clientPriv, clientPub) = HapCrypto.generateEd25519KeyPair()
            val srp = HapSrpClient(pin = pin.trim(), privateKeyBytes = clientPriv)
            val srpRes = srp.process(serverB, salt)

            // M3: client public key + proof
            val tlvM3 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x03),
                    TlvTag.PUBLIC_KEY to srpRes.clientPublicKey,
                    TlvTag.PROOF to srpRes.clientProof,
                )
            )
            sendFrameLocked(
                FRAME_PS_NEXT,
                Opack.pack(
                    OpackValue.Dict(
                        linkedMapOf(
                            "_pd" to OpackValue.Bytes(tlvM3),
                            "_pwTy" to OpackValue.IntVal(1),
                            "_x" to OpackValue.IntVal(xidGen.getAndIncrement().toLong()),
                        )
                    )
                ),
            )
            val m4Dict = readExpectedAuthDictLocked(FRAME_PS_NEXT)
            val m4Tlv = extractPairingTlv(m4Dict)
            val serverProof = m4Tlv[TlvTag.PROOF.byte] ?: throw Exception("Missing server proof in M4")
            if (!srp.verifyServerProof(serverProof)) {
                throw Exception("Incorrect Apple TV PIN — check the 4 digits on your TV")
            }

            // M5: exchange Ed25519 long-term identity encrypted under Pair-Setup-Encrypt-Key
            val clientId = UUID.randomUUID().toString().lowercase()
            val clientIdBytes = clientId.toByteArray(Charsets.UTF_8)

            val signKey = HapCrypto.hkdfSha512(
                "Pair-Setup-Controller-Sign-Salt",
                "Pair-Setup-Controller-Sign-Info",
                srpRes.sessionKey,
                32,
            )
            val encKey = HapCrypto.hkdfSha512(
                "Pair-Setup-Encrypt-Salt",
                "Pair-Setup-Encrypt-Info",
                srpRes.sessionKey,
                32,
            )
            val signature = HapCrypto.ed25519Sign(clientPriv, signKey + clientIdBytes + clientPub)
            val nameOpack = Opack.pack(OpackValue.Dict(mapOf("name" to OpackValue.Str("Dan's TV Remote"))))
            val subTlv = Tlv8.write(
                listOf(
                    TlvTag.IDENTIFIER to clientIdBytes,
                    TlvTag.PUBLIC_KEY to clientPub,
                    TlvTag.SIGNATURE to signature,
                    TlvTag.NAME to nameOpack,
                )
            )
            val encryptedM5 = HapCrypto.chacha20Poly1305Encrypt(encKey, HapCrypto.hapNonce("PS-Msg05"), subTlv)
            val tlvM5 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x05),
                    TlvTag.ENCRYPTED_DATA to encryptedM5,
                )
            )
            sendFrameLocked(
                FRAME_PS_NEXT,
                Opack.pack(
                    OpackValue.Dict(
                        linkedMapOf(
                            "_pd" to OpackValue.Bytes(tlvM5),
                            "_pwTy" to OpackValue.IntVal(1),
                            "_x" to OpackValue.IntVal(xidGen.getAndIncrement().toLong()),
                        )
                    )
                ),
            )

            // M6: decrypt server long-term identity
            val m6Dict = readExpectedAuthDictLocked(FRAME_PS_NEXT)
            val m6Tlv = extractPairingTlv(m6Dict)
            val encM6 = m6Tlv[TlvTag.ENCRYPTED_DATA.byte] ?: throw Exception("Missing M6 encrypted payload")
            val decM6 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(encKey, HapCrypto.hapNonce("PS-Msg06"), encM6))
            val serverId = decM6[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing server ID in M6")
            val serverPub = decM6[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing server public key in M6")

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

    // MARK: - Pair-Verify & Companion Session Setup

    suspend fun connect(creds: HapCredentials) = mutex.withLock {
        withContext(Dispatchers.IO) {
            openSocketLocked()
            val clientPriv = SamsungSmartCrypto.hexToBytes(creds.clientPrivateKeyHex)
                ?: throw Exception("Corrupt Apple TV private key")
            val serverPub = SamsungSmartCrypto.hexToBytes(creds.serverPublicKeyHex)
                ?: throw Exception("Corrupt Apple TV server key")
            val expectedServerId = SamsungSmartCrypto.hexToBytes(creds.serverIdHex)

            val (ephPriv, ephPub) = HapCrypto.generateX25519KeyPair()
            val tlvM1 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x01),
                    TlvTag.PUBLIC_KEY to ephPub,
                )
            )
            sendFrameLocked(
                FRAME_PV_START,
                Opack.pack(
                    OpackValue.Dict(
                        linkedMapOf(
                            "_pd" to OpackValue.Bytes(tlvM1),
                            "_auTy" to OpackValue.IntVal(4),
                            "_x" to OpackValue.IntVal(xidGen.getAndIncrement().toLong()),
                        )
                    )
                ),
            )
            val m2Dict = readExpectedAuthDictLocked(FRAME_PV_NEXT)
            val m2Tlv = extractPairingTlv(m2Dict)
            val srvEphPub = m2Tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing server ephemeral key")
            val encM2 = m2Tlv[TlvTag.ENCRYPTED_DATA.byte] ?: throw Exception("Missing M2 encrypted data")

            val sharedSecret = HapCrypto.x25519SharedSecret(ephPriv, srvEphPub)
            val verifyEncKey = HapCrypto.hkdfSha512(
                "Pair-Verify-Encrypt-Salt",
                "Pair-Verify-Encrypt-Info",
                sharedSecret,
                32,
            )
            val decM2 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(verifyEncKey, HapCrypto.hapNonce("PV-Msg02"), encM2))
            val srvId = decM2[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing server ID in M2")
            val srvSig = decM2[TlvTag.SIGNATURE.byte] ?: throw Exception("Missing server signature in M2")
            if (expectedServerId != null && !srvId.contentEquals(expectedServerId)) {
                throw Exception("Apple TV identity mismatch — re-pair required")
            }
            if (!HapCrypto.ed25519Verify(serverPub, srvEphPub + srvId + ephPub, srvSig)) {
                throw Exception("Apple TV identity verification failed — re-pair required")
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
            sendFrameLocked(
                FRAME_PV_NEXT,
                Opack.pack(
                    OpackValue.Dict(
                        linkedMapOf(
                            "_pd" to OpackValue.Bytes(tlvM3),
                            "_x" to OpackValue.IntVal(xidGen.getAndIncrement().toLong()),
                        )
                    )
                ),
            )
            val m4Dict = readExpectedAuthDictLocked(FRAME_PV_NEXT)
            extractPairingTlv(m4Dict)

            // Enable Companion whole-frame encryption (raw 12-byte LE counter nonce + 4-byte header AAD)
            val outKey = HapCrypto.hkdfSha512("", "ClientEncrypt-main", sharedSecret, 32)
            val inKey = HapCrypto.hkdfSha512("", "ServerEncrypt-main", sharedSecret, 32)
            cipher = CompanionFrameCipher(outKey = outKey, inKey = inKey)
            isConnected = true

            // Companion session initialization matching tvOS Companion Link
            val shortId = creds.clientId.replace("-", "").take(12).lowercase()
            sendOpackRequestLocked(
                "_systemInfo",
                linkedMapOf(
                    "_bf" to OpackValue.IntVal(0),
                    "_cf" to OpackValue.IntVal(512),
                    "_clFl" to OpackValue.IntVal(128),
                    "_i" to OpackValue.Str(shortId),
                    "_idsID" to OpackValue.Str(creds.clientId),
                    "_pubID" to OpackValue.Str("02:00:00:00:00:01"),
                    "_sf" to OpackValue.IntVal(256),
                    "_sv" to OpackValue.Str("170.18"),
                    "model" to OpackValue.Str("Android"),
                    "name" to OpackValue.Str("Dan's TV Remote"),
                ),
            )
            runCatching {
                sendOpackRequestLocked(
                    "_touchStart",
                    linkedMapOf(
                        "_height" to OpackValue.DoubleVal(1000.0),
                        "_tFl" to OpackValue.IntVal(0),
                        "_width" to OpackValue.DoubleVal(1000.0),
                    ),
                )
            }
            runCatching {
                val localSid = Random.nextLong(1L, 0x7FFF_FFFFL)
                sendOpackRequestLocked(
                    "_sessionStart",
                    linkedMapOf(
                        "_srvT" to OpackValue.Str("com.apple.tvremoteservices"),
                        "_sid" to OpackValue.IntVal(localSid),
                    ),
                )
            }
            runCatching {
                sendOpackRequestLocked(
                    "TVRCSessionStart",
                    linkedMapOf("ProtocolVersionKey" to OpackValue.Str("1.2")),
                )
            }
            runCatching {
                val tiResp = sendOpackRequestLocked("_tiStart", emptyMap())
                val tiData = ((tiResp["_c"] as? OpackValue.Dict)?.entries?.get("_tiD") as? OpackValue.Bytes)?.value
                if (tiData != null) {
                    cachedTextSessionUuid = RtiPayloadHelper.extractSessionUuid(tiData)
                }
            }
        }
    }

    suspend fun sendCommand(command: String) = mutex.withLock {
        if (command == "skip_forward" || command == "skip_backward") {
            val delta = if (command == "skip_forward") 15.0 else -15.0
            withContext(Dispatchers.IO) {
                sendOpackRequestLocked(
                    "_mcc",
                    linkedMapOf(
                        "_mcc" to OpackValue.IntVal(7),
                        "_skpS" to OpackValue.DoubleVal(delta),
                    ),
                )
            }
            return@withLock
        }
        val hidCode = mapCommandToHidCode(command) ?: return@withLock
        if (hidCode == HID_SLEEP || hidCode == HID_WAKE) {
            withContext(Dispatchers.IO) { sendHidButtonLocked(hidCode, state = 2) }
            return@withLock
        }
        withContext(Dispatchers.IO) { sendHidButtonLocked(hidCode, state = 1) }
        delay(40)
        withContext(Dispatchers.IO) { sendHidButtonLocked(hidCode, state = 2) }
    }

    suspend fun sendTouchPoint(x: Int, y: Int, phase: Int) = mutex.withLock {
        withContext(Dispatchers.IO) {
            sendTouchLocked(x, y, phase)
        }
    }

    suspend fun updateLiveText(newText: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val uuid = cachedTextSessionUuid ?: run {
                runCatching { sendOpackRequestLocked("_tiStop", emptyMap()) }
                val resp = sendOpackRequestLocked("_tiStart", emptyMap())
                val tiData = ((resp["_c"] as? OpackValue.Dict)?.entries?.get("_tiD") as? OpackValue.Bytes)?.value
                    ?: throw Exception("Open a text field on Apple TV first")
                RtiPayloadHelper.extractSessionUuid(tiData)?.also { cachedTextSessionUuid = it }
                    ?: throw Exception("Could not read Apple TV keyboard session")
            }
            if (newText.startsWith(lastSentLiveText)) {
                val added = newText.substring(lastSentLiveText.length)
                if (added.isNotEmpty()) {
                    val insert = RtiPayloadHelper.buildInputTextPayload(uuid, added)
                    sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(insert)))
                }
            } else {
                val clear = RtiPayloadHelper.buildClearTextPayload(uuid)
                sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(clear)))
                if (newText.isNotEmpty()) {
                    val insert = RtiPayloadHelper.buildInputTextPayload(uuid, newText)
                    sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(insert)))
                }
            }
            lastSentLiveText = newText
        }
    }

    fun resetLiveText() {
        lastSentLiveText = ""
        cachedTextSessionUuid = null
    }

    suspend fun sendSwipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int = 160) = mutex.withLock {
        val steps = maxOf(4, durationMs / 16)
        withContext(Dispatchers.IO) { sendTouchLocked(startX, startY, phase = 1) }
        for (i in 1 until steps) {
            delay(16)
            val t = i.toDouble() / steps.toDouble()
            val x = (startX + (endX - startX) * t).toInt()
            val y = (startY + (endY - startY) * t).toInt()
            withContext(Dispatchers.IO) { sendTouchLocked(x, y, phase = 3) }
        }
        delay(16)
        withContext(Dispatchers.IO) { sendTouchLocked(endX, endY, phase = 4) }
    }

    suspend fun sendText(text: String, clearPrevious: Boolean = false) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val uuid = cachedTextSessionUuid ?: run {
                runCatching { sendOpackRequestLocked("_tiStop", emptyMap()) }
                val resp = sendOpackRequestLocked("_tiStart", emptyMap())
                val tiData = ((resp["_c"] as? OpackValue.Dict)?.entries?.get("_tiD") as? OpackValue.Bytes)?.value
                    ?: throw Exception("Open a text field on Apple TV first")
                RtiPayloadHelper.extractSessionUuid(tiData)?.also { cachedTextSessionUuid = it }
                    ?: throw Exception("Could not read Apple TV keyboard session")
            }
            if (clearPrevious) {
                val clear = RtiPayloadHelper.buildClearTextPayload(uuid)
                sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(clear)))
            }
            if (text.isNotEmpty()) {
                val insert = RtiPayloadHelper.buildInputTextPayload(uuid, text)
                sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(insert)))
            }
        }
    }

    suspend fun sendBackspace() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val uuid = cachedTextSessionUuid ?: return@withContext
            val clear = RtiPayloadHelper.buildClearTextPayload(uuid)
            sendOpackEventLocked("_tiC", linkedMapOf("_tiV" to OpackValue.IntVal(1), "_tiD" to OpackValue.Bytes(clear)))
        }
    }

    suspend fun launchApp(bundleId: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val key = if (bundleId.contains("://")) "_urlS" else "_bundleID"
            sendOpackRequestLocked("_launchApp", mapOf(key to OpackValue.Str(bundleId)))
        }
    }

    suspend fun fetchApps(): List<TVApp> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val resp = runCatching {
                sendOpackRequestLocked("FetchLaunchableApplicationsEvent", emptyMap())
            }.getOrNull() ?: return@withContext emptyList()
            val c = (resp["_c"] as? OpackValue.Dict)?.entries ?: return@withContext emptyList()
            c.mapNotNull { (bundleId, v) ->
                val name = (v as? OpackValue.Str)?.value ?: return@mapNotNull null
                TVApp(id = bundleId, name = name)
            }.sortedBy { it.name.lowercase() }
        }
    }

    fun disconnect() {
        disconnectLocked()
    }

    private fun sendTouchLocked(x: Int, y: Int, phase: Int) {
        val cx = x.coerceIn(0, 1000).toLong()
        val cy = y.coerceIn(0, 1000).toLong()
        val ns = (System.nanoTime() - baseTimeNs).coerceAtLeast(0L)
        sendOpackEventLocked(
            "_hidT",
            linkedMapOf(
                "_ns" to OpackValue.IntVal(ns),
                "_tFg" to OpackValue.IntVal(1),
                "_cx" to OpackValue.IntVal(cx),
                "_tPh" to OpackValue.IntVal(phase.toLong()),
                "_cy" to OpackValue.IntVal(cy),
            ),
        )
    }

    private fun sendOpackEventLocked(id: String, content: Map<String, OpackValue>) {
        val xid = xidGen.getAndIncrement().toLong()
        val payload = Opack.pack(
            OpackValue.Dict(
                linkedMapOf(
                    "_i" to OpackValue.Str(id),
                    "_t" to OpackValue.IntVal(1),
                    "_x" to OpackValue.IntVal(xid),
                    "_c" to OpackValue.Dict(content),
                )
            )
        )
        sendFrameLocked(FRAME_E_OPACK, payload)
    }

    private fun sendHidButtonLocked(hidCode: Int, state: Int) {
        sendOpackRequestLocked(
            "_hidC",
            linkedMapOf(
                "_hBtS" to OpackValue.IntVal(state.toLong()),
                "_hidC" to OpackValue.IntVal(hidCode.toLong()),
            ),
        )
    }

    private fun sendOpackRequestLocked(id: String, content: Map<String, OpackValue>): Map<String, OpackValue> {
        val xid = xidGen.getAndIncrement().toLong()
        val payload = Opack.pack(
            OpackValue.Dict(
                linkedMapOf(
                    "_i" to OpackValue.Str(id),
                    "_t" to OpackValue.IntVal(2),
                    "_x" to OpackValue.IntVal(xid),
                    "_c" to OpackValue.Dict(content),
                )
            )
        )
        sendFrameLocked(FRAME_E_OPACK, payload)
        repeat(12) {
            val (type, body) = readFrameLocked()
            if (type == FRAME_NOOP || body.isEmpty()) return@repeat
            val dict = (runCatching { Opack.unpack(body) }.getOrNull() as? OpackValue.Dict)?.entries ?: return@repeat
            if ((dict["_x"] as? OpackValue.IntVal)?.value == xid) {
                (dict["_em"] as? OpackValue.Str)?.value?.let { errMsg ->
                    throw Exception(errMsg)
                }
                return dict
            }
        }
        return emptyMap()
    }

    private fun readExpectedAuthDictLocked(expectedType: Int): Map<String, OpackValue> {
        repeat(8) {
            val (type, body) = readFrameLocked()
            if (type == FRAME_NOOP || body.isEmpty()) return@repeat
            if (type == expectedType) {
                return (Opack.unpack(body) as? OpackValue.Dict)?.entries
                    ?: throw Exception("Invalid Apple TV auth response")
            }
        }
        throw Exception("Timed out waiting for Apple TV auth frame")
    }

    private fun extractPairingTlv(dict: Map<String, OpackValue>): Map<Int, ByteArray> {
        (dict["_em"] as? OpackValue.Str)?.value?.let { msg ->
            throw Exception("Apple TV error: $msg")
        }
        val pd = (dict["_pd"] as? OpackValue.Bytes)?.value
            ?: throw Exception("Missing pairing data from Apple TV")
        val tlv = Tlv8.read(pd)
        tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let { err ->
            throw Exception("Apple TV pairing error (${err.toInt() and 0xFF})")
        }
        return tlv
    }

    private fun openSocketLocked() {
        disconnectLocked()
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 4_000)
        sock.soTimeout = 8_000
        socket = sock
        input = BufferedInputStream(sock.getInputStream())
        output = sock.getOutputStream()
    }

    private fun disconnectLocked() {
        isConnected = false
        cipher = null
        cachedTextSessionUuid = null
        lastSentLiveText = ""
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun sendFrameLocked(frameType: Int, body: ByteArray) {
        val out = output ?: throw Exception("Apple TV not connected")
        val activeCipher = cipher
        val wireLen = if (activeCipher != null && body.isNotEmpty()) body.size + 16 else body.size
        val header = byteArrayOf(
            frameType.toByte(),
            ((wireLen ushr 16) and 0xFF).toByte(),
            ((wireLen ushr 8) and 0xFF).toByte(),
            (wireLen and 0xFF).toByte(),
        )
        val wirePayload = if (activeCipher != null && body.isNotEmpty()) {
            activeCipher.encrypt(body, headerAad = header)
        } else {
            body
        }
        out.write(header)
        if (wirePayload.isNotEmpty()) out.write(wirePayload)
        out.flush()
    }

    private fun readFrameLocked(): Pair<Int, ByteArray> {
        val inp = input ?: throw Exception("Apple TV not connected")
        val header = ByteArray(4)
        readExact(inp, header)
        val type = header[0].toInt() and 0xFF
        val len = ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)
        val payload = ByteArray(len)
        if (len > 0) readExact(inp, payload)
        val activeCipher = cipher
        val plain = if (activeCipher != null && payload.isNotEmpty()) {
            activeCipher.decrypt(payload, headerAad = header)
        } else {
            payload
        }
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
        private const val FRAME_NOOP = 0x01
        private const val FRAME_PS_START = 0x03
        private const val FRAME_PS_NEXT = 0x04
        private const val FRAME_PV_START = 0x05
        private const val FRAME_PV_NEXT = 0x06
        private const val FRAME_E_OPACK = 0x08

        private const val HID_SLEEP = 12
        private const val HID_WAKE = 13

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
            "search", "siri" -> 10
            "screensaver" -> 11
            "turn_off" -> HID_SLEEP
            "turn_on" -> HID_WAKE
            "play_pause", "play", "pause" -> 14
            "channel_up" -> 15
            "channel_down" -> 16
            "guide" -> 17
            else -> null
        }
    }
}
