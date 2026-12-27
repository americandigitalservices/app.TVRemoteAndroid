package com.americandigitalservices.danstvremote.protocol.apple

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungSmartCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Pure-Kotlin AirPlay 2 + MediaRemote Protocol (MRP) client (`:7000`):
 * - AirPlay HAP Pair-Setup (`POST /pair-pin-start` + `/pair-setup`) & Pair-Verify (`POST /pair-verify`)
 * - Encrypted RTSP control channel (`HapSession`), Event channel (200 OK responder), and
 *   DataStream channel (32-byte header + binary plist + varint-framed MRP protobufs)
 * - Authoritative Now Playing state, live progress/scrubbing, artwork bytes, and HDMI-CEC mute.
 */
class AirPlayMrpClient(
    val host: String,
    val port: Int = 7000,
    private val onNowPlaying: (NowPlayingInfo) -> Unit = {},
    private val onKeyboardFocusChange: (Boolean) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rtspMutex = Mutex()
    private val cseqGen = AtomicInteger(0)
    private val rtspSessionId = Random.nextLong(1L, 0xFFFF_FFFFL)
    private val dacpId = "%016X".format(Random.nextLong())
    private val activeRemote = Random.nextLong(1L, 0xFFFF_FFFFL)

    // Control RTSP socket
    private var ctrlSocket: Socket? = null
    private var ctrlIn: InputStream? = null
    private var ctrlOut: OutputStream? = null
    private val ctrlSession = HapSession(padded8ByteNonce = true)
    private val ctrlReadBuf = ByteArrayOutputStream()

    // Event & DataStream channels
    private var eventSocket: Socket? = null
    private var dataSocket: Socket? = null
    private var dataOut: OutputStream? = null
    private val dataSession = HapSession(padded8ByteNonce = true)
    private val dataSendLock = Any()
    private val dataSeqNo = AtomicLong(Random.nextLong(0x1_0000_0000L, 0x1_FFFF_FFFFL))

    private var eventJob: Job? = null
    private var dataJob: Job? = null
    private var feedbackJob: Job? = null

    // Pairing state
    private var pairingSalt: ByteArray? = null
    private var pairingServerPub: ByteArray? = null

    // MRP player tracking (matching Swift AirPlayMRPClient v1.9.0)
    private data class TrackedPlayer(
        var playbackState: Long? = null,
        var items: MutableList<MrpContentItem> = mutableListOf(),
        var location: Int = 0,
        var fallbackMetadata: MrpContentMetadata? = null,
        var hasBeenPlaying: Boolean = false,
    )

    private data class TrackedClient(
        val bundleId: String,
        var displayName: String? = null,
        var activePlayerId: String = "MediaRemote-DefaultPlayer",
        val players: MutableMap<String, TrackedPlayer> = linkedMapOf(),
    )

    private val stateLock = Any()
    private val clients = linkedMapOf<String, TrackedClient>()
    private var explicitNowPlayingClientId: String? = null
    private var activeClientBundleId: String? = null
    private val cachedArtworkByItemId = linkedMapOf<String, ByteArray>()
    private var pendingArtworkItemId: String? = null
    private var lastQueueRequestMs: Long = 0L

    @Volatile
    var isConnected: Boolean = false
        private set

    // MARK: - AirPlay HAP Pair-Setup (4-digit PIN)

    suspend fun startPairing() = rtspMutex.withLock {
        withContext(Dispatchers.IO) {
            disconnectLocked()
            openControlSocketLocked()
            val pinStart = httpExchangeLocked("POST", "/pair-pin-start", "HTTP/1.1", AIRPLAY_HEADERS, ByteArray(0))
            if (pinStart.statusCode !in 200..299 && pinStart.statusCode != 0) {
                throw Exception("AirPlay /pair-pin-start failed (HTTP ${pinStart.statusCode})")
            }
            val m1 = Tlv8.write(listOf(TlvTag.METHOD to byteArrayOf(0x00), TlvTag.SEQ_NO to byteArrayOf(0x01)))
            val resp = httpExchangeLocked("POST", "/pair-setup", "HTTP/1.1", AIRPLAY_HEADERS, m1)
            val tlv = Tlv8.read(resp.body)
            tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let {
                throw Exception("AirPlay pairing error (${formatHapError(it.toInt() and 0xFF)})")
            }
            if (resp.statusCode !in 200..299) {
                throw Exception("AirPlay M2 failed (HTTP ${resp.statusCode})")
            }
            pairingSalt = tlv[TlvTag.SALT.byte] ?: throw Exception("Missing AirPlay SRP salt")
            pairingServerPub = tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing AirPlay SRP server key")
        }
    }

    suspend fun finishPairing(pin: String): HapCredentials = rtspMutex.withLock {
        withContext(Dispatchers.IO) {
            val salt = pairingSalt ?: throw Exception("AirPlay pairing not started")
            val serverB = pairingServerPub ?: throw Exception("AirPlay pairing not started")
            val (clientPriv, clientPub) = HapCrypto.generateEd25519KeyPair()
            val srp = HapSrpClient(pin = pin.trim(), privateKeyBytes = clientPriv)
            val srpRes = srp.process(serverB, salt)

            val m3 = Tlv8.write(
                listOf(
                    TlvTag.SEQ_NO to byteArrayOf(0x03),
                    TlvTag.PUBLIC_KEY to srpRes.clientPublicKey,
                    TlvTag.PROOF to srpRes.clientProof,
                )
            )
            val m4 = httpExchangeLocked("POST", "/pair-setup", "HTTP/1.1", AIRPLAY_HEADERS, m3)
            val m4Tlv = Tlv8.read(m4.body)
            m4Tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let {
                throw Exception("AirPlay PIN rejected (${formatHapError(it.toInt() and 0xFF)})")
            }
            if (m4.statusCode !in 200..299) {
                throw Exception("AirPlay M4 failed (HTTP ${m4.statusCode})")
            }
            val serverProof = m4Tlv[TlvTag.PROOF.byte]
                ?: throw Exception("AirPlay PIN rejected (missing M4 proof)")
            if (!srp.verifyServerProof(serverProof)) {
                throw Exception("Incorrect AirPlay PIN — check the 4 digits on your Apple TV")
            }

            val clientId = UUID.randomUUID().toString().lowercase()
            val clientIdBytes = clientId.toByteArray(Charsets.UTF_8)
            val signKey = HapCrypto.hkdfSha512("Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info", srpRes.sessionKey, 32)
            val encKey = HapCrypto.hkdfSha512("Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", srpRes.sessionKey, 32)
            val sig = HapCrypto.ed25519Sign(clientPriv, signKey + clientIdBytes + clientPub)
            // Standard HAP AirPlay M5 sub-TLV (without Companion-only 0x11 OPACK extension)
            val subM5 = Tlv8.write(
                listOf(
                    TlvTag.IDENTIFIER to clientIdBytes,
                    TlvTag.PUBLIC_KEY to clientPub,
                    TlvTag.SIGNATURE to sig,
                )
            )
            val encM5 = HapCrypto.chacha20Poly1305Encrypt(encKey, HapCrypto.hapNonce("PS-Msg05"), subM5)
            val m5 = Tlv8.write(listOf(TlvTag.SEQ_NO to byteArrayOf(0x05), TlvTag.ENCRYPTED_DATA to encM5))
            val m6 = httpExchangeLocked("POST", "/pair-setup", "HTTP/1.1", AIRPLAY_HEADERS, m5)
            val m6Tlv = Tlv8.read(m6.body)
            m6Tlv[TlvTag.ERROR.byte]?.firstOrNull()?.let {
                throw Exception("AirPlay M6 rejected (${formatHapError(it.toInt() and 0xFF)})")
            }
            if (m6.statusCode !in 200..299) {
                throw Exception("AirPlay M6 failed (HTTP ${m6.statusCode})")
            }
            val encM6 = m6Tlv[TlvTag.ENCRYPTED_DATA.byte]
                ?: throw Exception("Missing AirPlay M6 data (HTTP ${m6.statusCode}, tags=${m6Tlv.keys})")
            val decM6 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(encKey, HapCrypto.hapNonce("PS-Msg06"), encM6))
            val serverId = decM6[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing AirPlay server ID")
            val serverPub = decM6[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("Missing AirPlay server public key")

            pairingSalt = null
            pairingServerPub = null
            disconnect()

            HapCredentials(
                clientId = clientId,
                clientPrivateKeyHex = SamsungSmartCrypto.bytesToHexUpper(clientPriv),
                clientPublicKeyHex = SamsungSmartCrypto.bytesToHexUpper(clientPub),
                serverIdHex = SamsungSmartCrypto.bytesToHexUpper(serverId),
                serverPublicKeyHex = SamsungSmartCrypto.bytesToHexUpper(serverPub),
            )
        }
    }

    // MARK: - Connect AirPlay 2 + MRP DataStream

    suspend fun connect(creds: HapCredentials) = rtspMutex.withLock {
        withContext(Dispatchers.IO) {
            disconnectLocked()
            openControlSocketLocked()

            val clientPriv = SamsungSmartCrypto.hexToBytes(creds.clientPrivateKeyHex)
                ?: throw Exception("Invalid AirPlay private key")
            val serverPub = SamsungSmartCrypto.hexToBytes(creds.serverPublicKeyHex)
                ?: throw Exception("Invalid AirPlay server key")

            // 1. HAP Pair-Verify
            val (ephPriv, ephPub) = HapCrypto.generateX25519KeyPair()
            val m1 = Tlv8.write(listOf(TlvTag.SEQ_NO to byteArrayOf(0x01), TlvTag.PUBLIC_KEY to ephPub))
            val m2 = httpExchangeLocked("POST", "/pair-verify", "HTTP/1.1", AIRPLAY_HEADERS, m1)
            val m2Tlv = Tlv8.read(m2.body)
            val srvEphPub = m2Tlv[TlvTag.PUBLIC_KEY.byte] ?: throw Exception("AirPlay pair-verify M2 failed (${m2.statusCode})")
            val encM2 = m2Tlv[TlvTag.ENCRYPTED_DATA.byte] ?: throw Exception("Missing AirPlay M2 encrypted data")

            val sharedSecret = HapCrypto.x25519SharedSecret(ephPriv, srvEphPub)
            val verifyKey = HapCrypto.hkdfSha512("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", sharedSecret, 32)
            val decM2 = Tlv8.read(HapCrypto.chacha20Poly1305Decrypt(verifyKey, HapCrypto.hapNonce("PV-Msg02"), encM2))
            val srvId = decM2[TlvTag.IDENTIFIER.byte] ?: throw Exception("Missing server ID in AirPlay M2")
            val srvSig = decM2[TlvTag.SIGNATURE.byte] ?: throw Exception("Missing signature in AirPlay M2")
            if (!HapCrypto.ed25519Verify(serverPub, srvEphPub + srvId + ephPub, srvSig)) {
                throw Exception("AirPlay identity verification failed")
            }

            val clientIdBytes = creds.clientId.toByteArray(Charsets.UTF_8)
            val clientSig = HapCrypto.ed25519Sign(clientPriv, ephPub + clientIdBytes + srvEphPub)
            val encM3 = HapCrypto.chacha20Poly1305Encrypt(
                verifyKey,
                HapCrypto.hapNonce("PV-Msg03"),
                Tlv8.write(listOf(TlvTag.IDENTIFIER to clientIdBytes, TlvTag.SIGNATURE to clientSig)),
            )
            val m3 = Tlv8.write(listOf(TlvTag.SEQ_NO to byteArrayOf(0x03), TlvTag.ENCRYPTED_DATA to encM3))
            val m4 = httpExchangeLocked("POST", "/pair-verify", "HTTP/1.1", AIRPLAY_HEADERS, m3)
            if (m4.statusCode != 200) throw Exception("AirPlay pair-verify M4 failed (${m4.statusCode})")

            // Enable encrypted RTSP control session
            val ctrlOutKey = HapCrypto.hkdfSha512("Control-Salt", "Control-Write-Encryption-Key", sharedSecret, 32)
            val ctrlInKey = HapCrypto.hkdfSha512("Control-Salt", "Control-Read-Encryption-Key", sharedSecret, 32)
            ctrlSession.enable(ctrlOutKey, ctrlInKey)

            // 2. RTSP SETUP (Event Channel)
            val mac = "02:00:00:00:00:01"
            val setup1 = BPValue.Dict.of(
                "isRemoteControlOnly" to BPValue.Bool(true),
                "osName" to BPValue.Str("iOS"),
                "sourceVersion" to BPValue.Str("550.10"),
                "timingProtocol" to BPValue.Str("None"),
                "model" to BPValue.Str("iPhone14,2"),
                "deviceID" to BPValue.Str(mac),
                "osVersion" to BPValue.Str("17.0"),
                "osBuildVersion" to BPValue.Str("23A344"),
                "macAddress" to BPValue.Str(mac),
                "sessionUUID" to BPValue.Str(UUID.randomUUID().toString().uppercase()),
                "name" to BPValue.Str("Dan's TV Remote"),
            )
            val setup1Resp = rtspExchangeLocked("SETUP", null, setup1)
            val eventPort = (setup1Resp["eventPort"] as? Number)?.toInt()
                ?: throw Exception("AirPlay SETUP did not return eventPort")

            val evOutKey = HapCrypto.hkdfSha512("Events-Salt", "Events-Read-Encryption-Key", sharedSecret, 32)
            val evInKey = HapCrypto.hkdfSha512("Events-Salt", "Events-Write-Encryption-Key", sharedSecret, 32)
            startEventChannel(eventPort, evOutKey, evInKey)

            // 3. RTSP RECORD
            rtspExchangeLocked("RECORD", null, null)

            // 4. RTSP SETUP (DataStream Channel for MRP)
            val seed = Random.nextLong(1L, Long.MAX_VALUE / 2)
            val setup2 = BPValue.Dict.of(
                "streams" to BPValue.Arr(
                    listOf(
                        BPValue.Dict.of(
                            "controlType" to BPValue.IntVal(2),
                            "channelID" to BPValue.Str(UUID.randomUUID().toString().uppercase()),
                            "seed" to BPValue.IntVal(seed),
                            "clientUUID" to BPValue.Str(UUID.randomUUID().toString().uppercase()),
                            "type" to BPValue.IntVal(130),
                            "wantsDedicatedSocket" to BPValue.Bool(true),
                            "clientTypeUUID" to BPValue.Str("1910A70F-DBC0-4242-AF95-115DB30604E1"),
                        )
                    )
                )
            )
            val setup2Resp = rtspExchangeLocked("SETUP", null, setup2)
            val streams = setup2Resp["streams"] as? List<*>
            val firstStream = streams?.firstOrNull() as? Map<*, *>
            val dataPort = (firstStream?.get("dataPort") as? Number)?.toInt()
                ?: throw Exception("AirPlay SETUP did not return dataPort")

            val dsOutKey = HapCrypto.hkdfSha512("DataStream-Salt$seed", "DataStream-Output-Encryption-Key", sharedSecret, 32)
            val dsInKey = HapCrypto.hkdfSha512("DataStream-Salt$seed", "DataStream-Input-Encryption-Key", sharedSecret, 32)
            startDataStreamChannel(dataPort, dsOutKey, dsInKey)

            isConnected = true
            startFeedbackLoop()

            // 5. MRP handshake
            sendMrpProtobuf(MrpMessageBuilder.deviceInfo("Dan's TV Remote", creds.clientId))
            delay(150)
            sendMrpProtobuf(MrpMessageBuilder.setConnectionStateConnected())
            sendMrpProtobuf(MrpMessageBuilder.clientUpdatesConfig())
            sendMrpProtobuf(MrpMessageBuilder.getKeyboardSession())
            delay(150)
            sendMrpProtobuf(MrpMessageBuilder.playbackQueueRequest(0))
        }
    }

    fun seek(seconds: Int) {
        if (!isConnected) return
        scope.launch {
            runCatching { sendMrpProtobuf(MrpMessageBuilder.seekToPosition(seconds.toDouble())) }
        }
    }

    suspend fun toggleMute() = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext
        runCatching {
            sendMrpProtobuf(MrpMessageBuilder.sendHidEvent(0x0C, 0xE2, down = true))
            delay(50)
            sendMrpProtobuf(MrpMessageBuilder.sendHidEvent(0x0C, 0xE2, down = false))
        }
    }

    fun disconnect() {
        disconnectLocked()
    }

    private fun disconnectLocked() {
        isConnected = false
        feedbackJob?.cancel(); feedbackJob = null
        eventJob?.cancel(); eventJob = null
        dataJob?.cancel(); dataJob = null
        runCatching { dataSocket?.close() }; dataSocket = null; dataOut = null
        runCatching { eventSocket?.close() }; eventSocket = null
        runCatching { ctrlSocket?.close() }; ctrlSocket = null; ctrlIn = null; ctrlOut = null
        ctrlReadBuf.reset()
        synchronized(stateLock) {
            clients.clear()
            explicitNowPlayingClientId = null
            activeClientBundleId = null
            cachedArtworkByItemId.clear()
            pendingArtworkItemId = null
        }
    }

    // MARK: - Event & DataStream Channels

    private fun startEventChannel(eventPort: Int, outKey: ByteArray, inKey: ByteArray) {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, eventPort), 4_000)
        eventSocket = sock
        val evSession = HapSession(padded8ByteNonce = true).apply { enable(outKey, inKey) }
        val evBuf = ByteArrayOutputStream()
        eventJob = scope.launch {
            val inp = sock.getInputStream()
            val out = sock.getOutputStream()
            val tmp = ByteArray(4096)
            while (isActive) {
                val n = runCatching { inp.read(tmp) }.getOrDefault(-1)
                if (n <= 0) break
                val plain = runCatching { evSession.decrypt(tmp.copyOf(n)) }.getOrNull() ?: continue
                evBuf.write(plain)
                while (true) {
                    val raw = evBuf.toByteArray()
                    val sep = indexOfHeaderEnd(raw)
                    if (sep < 0) break
                    val headerText = String(raw, 0, sep, Charsets.UTF_8)
                    val lines = headerText.split("\r\n")
                    val proto = lines.firstOrNull()?.split(" ")?.lastOrNull() ?: "RTSP/1.0"
                    var contentLen = 0
                    var cseq: String? = null
                    for (line in lines.drop(1)) {
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            val k = line.substring(0, idx).trim().lowercase()
                            val v = line.substring(idx + 1).trim()
                            if (k == "content-length") contentLen = v.toIntOrNull() ?: 0
                            if (k == "cseq") cseq = v
                        }
                    }
                    val total = sep + 4 + contentLen
                    if (raw.size < total) break
                    evBuf.reset()
                    if (raw.size > total) evBuf.write(raw, total, raw.size - total)
                    val reply = buildString {
                        append("$proto 200 OK\r\nContent-Length: 0\r\nAudio-Latency: 0\r\n")
                        if (cseq != null) append("CSeq: $cseq\r\n")
                        append("\r\n")
                    }
                    runCatching {
                        out.write(evSession.encrypt(reply.toByteArray(Charsets.UTF_8)))
                        out.flush()
                    }
                }
            }
        }
    }

    private fun startDataStreamChannel(dataPort: Int, outKey: ByteArray, inKey: ByteArray) {
        val sock = Socket()
        sock.connect(InetSocketAddress(host, dataPort), 4_000)
        dataSocket = sock
        dataOut = sock.getOutputStream()
        dataSession.enable(outKey, inKey)

        val dsBuf = ByteArrayOutputStream()
        dataJob = scope.launch {
            val inp = sock.getInputStream()
            val tmp = ByteArray(8192)
            while (isActive) {
                val n = runCatching { inp.read(tmp) }.getOrDefault(-1)
                if (n <= 0) break
                val plain = synchronized(dataSendLock) {
                    runCatching { dataSession.decrypt(tmp.copyOf(n)) }.getOrNull()
                } ?: continue
                dsBuf.write(plain)
                while (true) {
                    val raw = dsBuf.toByteArray()
                    if (raw.size < 32) break
                    val totalSize = ByteBuffer.wrap(raw, 0, 4).order(ByteOrder.BIG_ENDIAN).int
                    if (totalSize < 32) {
                        dsBuf.reset()
                        break
                    }
                    if (raw.size < totalSize) break
                    val msgType = String(raw, 4, 4, Charsets.US_ASCII)
                    val seqno = ByteBuffer.wrap(raw, 20, 8).order(ByteOrder.BIG_ENDIAN).long
                    val payload = raw.copyOfRange(32, totalSize)
                    dsBuf.reset()
                    if (raw.size > totalSize) dsBuf.write(raw, totalSize, raw.size - totalSize)

                    if (msgType == "sync") {
                        sendDataFrame("rply", ByteArray(4), seqno, ByteArray(0))
                    }
                    if (payload.isNotEmpty()) {
                        val plist = BPlistReader.parseDictionary(payload)
                        val params = plist?.get("params") as? Map<*, *>
                        val pbBlob = params?.get("data") as? ByteArray
                        if (pbBlob != null) {
                            splitVarintProtobufs(pbBlob).forEach { handleMrpProtobuf(it) }
                        }
                    }
                }
            }
        }
    }

    private fun sendMrpProtobuf(pbData: ByteArray) {
        val framed = ProtoVarint.encode(pbData.size.toLong()) + pbData
        val plist = BPlistWriter.write(
            BPValue.Dict.of("params" to BPValue.Dict.of("data" to BPValue.Bytes(framed)))
        )
        sendDataFrame("sync", "comm".toByteArray(Charsets.US_ASCII), dataSeqNo.getAndIncrement(), plist)
    }

    private fun sendDataFrame(type4: String, command4: ByteArray, seqno: Long, payload: ByteArray) {
        val header = ByteArrayOutputStream(32 + payload.size).apply {
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(32 + payload.size).array())
            val typeBytes = type4.toByteArray(Charsets.US_ASCII).copyOf(12)
            write(typeBytes)
            write(command4.copyOf(4))
            write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(seqno).array())
            write(ByteArray(4))
            write(payload)
        }.toByteArray()
        synchronized(dataSendLock) {
            val out = dataOut ?: return
            runCatching {
                out.write(dataSession.encrypt(header))
                out.flush()
            }
        }
    }

    private fun startFeedbackLoop() {
        feedbackJob?.cancel()
        feedbackJob = scope.launch {
            var failures = 0
            while (isActive && isConnected) {
                delay(2_000)
                val ok = runCatching {
                    rtspMutex.withLock { rtspExchangeLocked("POST", "/feedback", null) }
                }.isSuccess
                if (ok) failures = 0 else if (++failures >= 3) break
            }
        }
    }

    // MARK: - MRP State Machine

    fun handleMrpProtobuf(data: ByteArray) {
        val msg = ProtoReader(data)
        when (msg.firstInt(1)) {
            MrpMessageType.SET_STATE -> msg.firstBytes(9)?.let { handleSetState(it) }
            MrpMessageType.UPDATE_CONTENT_ITEM -> msg.firstBytes(60)?.let { handleUpdateContentItem(it) }
            MrpMessageType.UPDATE_CONTENT_ITEM_ARTWORK -> msg.firstBytes(61)?.let { handleUpdateContentItem(it) }
            MrpMessageType.SET_NOW_PLAYING_CLIENT -> {
                val clientData = msg.firstBytes(50)?.let { ProtoReader(it).firstBytes(1) } ?: return
                val cr = ProtoReader(clientData)
                val bundle = cr.firstString(2).orEmpty()
                if (isIgnoredBundleId(bundle)) return
                synchronized(stateLock) {
                    ensureClientLocked(bundle, cr.firstString(7))
                    explicitNowPlayingClientId = bundle
                    activeClientBundleId = bundle
                }
                emitNowPlaying()
            }
            MrpMessageType.SET_NOW_PLAYING_PLAYER -> {
                val pathData = msg.firstBytes(51)?.let { ProtoReader(it).firstBytes(1) } ?: return
                val path = MrpPlayerPath.parse(pathData)
                if (isIgnoredBundleId(path.clientBundleId)) return
                synchronized(stateLock) {
                    ensureClientLocked(path.clientBundleId, path.clientDisplayName)
                    clients[path.clientBundleId]?.activePlayerId = path.playerId
                }
                emitNowPlaying()
            }
            MrpMessageType.UPDATE_CLIENT -> {
                val clientData = msg.firstBytes(59)?.let { ProtoReader(it).firstBytes(1) } ?: return
                val cr = ProtoReader(clientData)
                val bundle = cr.firstString(2).orEmpty()
                if (isIgnoredBundleId(bundle)) return
                synchronized(stateLock) { ensureClientLocked(bundle, cr.firstString(7)) }
                emitNowPlaying()
            }
            MrpMessageType.REMOVE_CLIENT -> {
                val clientData = msg.firstBytes(57)?.let { ProtoReader(it).firstBytes(1) } ?: return
                val bundle = ProtoReader(clientData).firstString(2) ?: return
                synchronized(stateLock) {
                    clients.remove(bundle)
                    if (explicitNowPlayingClientId == bundle) explicitNowPlayingClientId = null
                    if (activeClientBundleId == bundle) activeClientBundleId = null
                }
                emitNowPlaying()
            }
            MrpMessageType.REMOVE_PLAYER -> {
                val pathData = msg.firstBytes(58)?.let { ProtoReader(it).firstBytes(1) } ?: return
                val path = MrpPlayerPath.parse(pathData)
                synchronized(stateLock) { clients[path.clientBundleId]?.players?.remove(path.playerId) }
                emitNowPlaying()
            }
            MrpMessageType.KEYBOARD_MESSAGE -> {
                val inner = msg.firstBytes(28) ?: return
                val kbState = ProtoReader(inner).firstInt(1) ?: return
                // 3 = DidBeginEditing, 4 = Editing, 5 = TextDidChange
                onKeyboardFocusChange(kbState == 3L || kbState == 4L || kbState == 5L)
            }
        }
    }

    private fun handleSetState(data: ByteArray) {
        val r = ProtoReader(data)
        var shouldRequestQueueLocation: Int? = null
        synchronized(stateLock) {
            val path = r.firstBytes(9)?.let { MrpPlayerPath.parse(it) } ?: run {
                val fallback = explicitNowPlayingClientId ?: activeClientBundleId ?: return
                MrpPlayerPath(fallback, null, "MediaRemote-DefaultPlayer")
            }
            if (isIgnoredBundleId(path.clientBundleId)) return
            val client = ensureClientLocked(path.clientBundleId, path.clientDisplayName ?: r.firstString(5))
            if (explicitNowPlayingClientId == null && activeClientBundleId == null) {
                activeClientBundleId = path.clientBundleId
            }
            val player = client.players.getOrPut(path.playerId) { TrackedPlayer() }
            r.firstInt(6)?.let { pb ->
                player.playbackState = pb
                when (pb) {
                    1L -> {
                        player.hasBeenPlaying = true
                        activeClientBundleId = path.clientBundleId
                        client.activePlayerId = path.playerId
                    }
                    2L -> if (path.clientBundleId != "com.apple.TVMusic") {
                        if (explicitNowPlayingClientId == null || explicitNowPlayingClientId == path.clientBundleId) {
                            if (activeClientBundleId == null || activeClientBundleId == "com.apple.TVMusic") {
                                activeClientBundleId = path.clientBundleId
                            }
                        }
                        client.activePlayerId = path.playerId
                    }
                    3L -> player.hasBeenPlaying = false
                }
            }
            r.firstBytes(1)?.let { npInfo ->
                val parsed = MrpContentMetadata.parseNowPlayingInfo(npInfo)
                val existing = player.fallbackMetadata
                if (existing != null) existing.mergeFrom(parsed) else player.fallbackMetadata = parsed
            }
            r.firstBytes(3)?.let { queueBytes ->
                val qr = ProtoReader(queueBytes)
                qr.firstInt(1)?.let { player.location = it.toInt() }
                val rawItems = qr.allBytes(2).map { MrpContentItem.parse(it) }
                if (rawItems.isNotEmpty()) {
                    val prevById = player.items.associateBy { it.identifier }
                    player.items = rawItems.map { item ->
                        prevById[item.identifier]?.let { prev ->
                            val mergedMeta = prev.metadata.copy().apply { mergeFrom(item.metadata) }
                            item.metadata = mergedMeta
                            if (item.artworkData == null || item.artworkData?.isEmpty() == true) {
                                item.artworkData = prev.artworkData
                            }
                        }
                        item.artworkData?.takeIf { it.isNotEmpty() }?.let { cachedArtworkByItemId[item.identifier] = it }
                        item
                    }.toMutableList()
                    client.activePlayerId = path.playerId
                }
            }
            val nowMs = System.currentTimeMillis()
            val curItem = player.items.getOrNull(player.location) ?: player.items.firstOrNull()
            if (player.items.isEmpty() && player.playbackState in setOf(1L, 2L, 4L, 5L) && nowMs - lastQueueRequestMs >= 1500) {
                lastQueueRequestMs = nowMs
                shouldRequestQueueLocation = player.location
            } else if (curItem != null && curItem.metadata.artworkAvailable == true &&
                cachedArtworkByItemId[curItem.identifier] == null && pendingArtworkItemId != curItem.identifier
            ) {
                pendingArtworkItemId = curItem.identifier
                shouldRequestQueueLocation = player.location
            }
        }
        shouldRequestQueueLocation?.let { loc ->
            if (isConnected) scope.launch { runCatching { sendMrpProtobuf(MrpMessageBuilder.playbackQueueRequest(loc)) } }
        }
        emitNowPlaying()
    }

    private fun handleUpdateContentItem(data: ByteArray) {
        val r = ProtoReader(data)
        val updated = r.allBytes(1).map { MrpContentItem.parse(it) }
        if (updated.isEmpty()) return
        synchronized(stateLock) {
            val path = r.firstBytes(2)?.let { MrpPlayerPath.parse(it) } ?: run {
                val b = explicitNowPlayingClientId ?: activeClientBundleId ?: return
                MrpPlayerPath(b, null, clients[b]?.activePlayerId ?: "MediaRemote-DefaultPlayer")
            }
            if (isIgnoredBundleId(path.clientBundleId)) return
            val client = ensureClientLocked(path.clientBundleId, null)
            val player = client.players.getOrPut(path.playerId) { TrackedPlayer() }
            for (u in updated) {
                u.artworkData?.takeIf { it.isNotEmpty() }?.let { cachedArtworkByItemId[u.identifier] = it }
                val existing = player.items.firstOrNull { it.identifier == u.identifier }
                if (existing != null) {
                    existing.metadata.mergeFrom(u.metadata)
                    if (u.artworkData != null && u.artworkData!!.isNotEmpty()) existing.artworkData = u.artworkData
                } else {
                    player.items.add(u)
                }
            }
        }
        emitNowPlaying()
    }

    fun buildNowPlayingSnapshot(): NowPlayingInfo = synchronized(stateLock) {
        val idle = NowPlayingInfo(connected = isConnected, deviceState = "Idle")
        fun resolve(c: TrackedClient): Triple<TrackedPlayer?, MrpContentItem?, Pair<MrpContentMetadata?, String>> {
            val p = c.players[c.activePlayerId] ?: c.players["MediaRemote-DefaultPlayer"] ?: c.players.values.firstOrNull()
            val item = p?.let { it.items.getOrNull(it.location) ?: it.items.firstOrNull() }
            val meta = item?.metadata?.copy()?.also { m ->
                p.fallbackMetadata?.let { fb ->
                    val merged = fb.copy()
                    merged.mergeFrom(m)
                    m.mergeFrom(merged)
                }
            } ?: p?.fallbackMetadata
            val state = when (p?.playbackState) {
                1L -> "Playing"
                2L -> if (c.bundleId == "com.apple.TVMusic") {
                    if (meta != null || p.hasBeenPlaying) "Paused" else "Idle"
                } else "Paused"
                3L -> "Stopped"
                4L -> "Loading"
                5L -> "Seeking"
                else -> "Idle"
            }
            return Triple(p, item, meta to state)
        }
        fun isActive(s: String) = s == "Playing" || s == "Loading" || s == "Seeking"

        val chosenBundle: String? = when {
            explicitNowPlayingClientId != null && explicitNowPlayingClientId != "com.apple.TVMusic" -> {
                val exp = clients[explicitNowPlayingClientId]
                val expState = exp?.let { resolve(it).third.second }
                when {
                    exp == null -> null
                    expState != null && (isActive(expState) || expState == "Paused") -> exp.bundleId
                    else -> clients.values.firstOrNull { it.bundleId != exp.bundleId && isActive(resolve(it).third.second) }?.bundleId
                        ?: if (exp.displayName == null && exp.players.isEmpty()) return@synchronized idle else exp.bundleId
                }
            }
            else -> {
                clients.values.firstOrNull { isActive(resolve(it).third.second) }?.bundleId
                    ?: activeClientBundleId?.takeIf { clients[it]?.let { c -> resolve(c).third.second == "Paused" } == true }
                    ?: clients.values.firstOrNull {
                        it.bundleId != "com.apple.TVMusic" && resolve(it).let { r -> r.third.second == "Paused" && (r.third.first != null || r.first?.hasBeenPlaying == true) }
                    }?.bundleId
                    ?: explicitNowPlayingClientId ?: activeClientBundleId
            }
        }
        val client = chosenBundle?.let { clients[it] } ?: return@synchronized idle
        val (_, item, metaState) = resolve(client)
        val (meta, stateStr) = metaState
        if ((stateStr == "Idle" || stateStr == "Stopped") && client.bundleId == "com.apple.TVMusic" && meta == null) {
            return@synchronized idle
        }
        val totalSec = meta?.duration?.takeIf { !it.isNaN() && it > 0 }?.toInt()
        val posSec = computeLivePosition(meta, stateStr, totalSec)
        val art = item?.artworkData ?: item?.let { cachedArtworkByItemId[it.identifier] }
        val artB64 = art?.takeIf { it.isNotEmpty() }?.let { Base64.getEncoder().encodeToString(it) }

        NowPlayingInfo(
            connected = true,
            title = meta?.title,
            artist = meta?.trackArtistName ?: meta?.seriesName ?: meta?.subtitle,
            album = meta?.albumName,
            mediaType = when (meta?.mediaType) {
                1L -> "Music"
                2L -> "Video"
                else -> "Unknown"
            },
            deviceState = stateStr,
            position = posSec,
            totalTime = totalSec,
            appName = client.displayName ?: client.bundleId,
            appId = client.bundleId,
            artworkBase64 = artB64,
        )
    }

    private fun computeLivePosition(meta: MrpContentMetadata?, stateStr: String, totalSec: Int?): Int? {
        if (meta == null) return null
        val base = meta.elapsedTime ?: return null
        val ts = meta.elapsedTimeTimestamp ?: 0.0
        val rate = (meta.playbackRate ?: 0f).toDouble()
        if (stateStr == "Playing" && ts > 0.0 && rate > 0.01) {
            // Apple CoreFoundation reference epoch is 2001-01-01T00:00:00Z (978307200s after Unix epoch)
            val nowCf = System.currentTimeMillis() / 1000.0 - 978307200.0
            val computed = maxOf(0.0, base + (nowCf - ts) * rate).toInt()
            return if (totalSec != null) minOf(totalSec, computed) else computed
        }
        return maxOf(0.0, base).toInt()
    }

    private fun emitNowPlaying() {
        onNowPlaying(buildNowPlayingSnapshot())
    }

    private fun ensureClientLocked(bundleId: String, displayName: String?): TrackedClient {
        val c = clients.getOrPut(bundleId) { TrackedClient(bundleId, displayName) }
        if (!displayName.isNullOrBlank()) c.displayName = displayName
        return c
    }

    private fun isIgnoredBundleId(id: String): Boolean =
        id.isEmpty() || id == "\$(PRODUCT_BUNDLE_IDENTIFIER)" || id.startsWith("\$(")

    // MARK: - Raw HTTP/RTSP Transport

    private data class RawHttpResponse(val statusCode: Int, val body: ByteArray)

    private fun openControlSocketLocked() {
        runCatching { ctrlSocket?.close() }
        val sock = Socket()
        sock.connect(InetSocketAddress(host, port), 4_000)
        sock.soTimeout = 8_000
        ctrlSocket = sock
        ctrlIn = sock.getInputStream()
        ctrlOut = sock.getOutputStream()
        ctrlReadBuf.reset()
    }

    private fun rtspExchangeLocked(method: String, uri: String?, bodyPlist: BPValue?): Map<String, Any?> {
        val localIp = ctrlSocket?.localAddress?.hostAddress ?: "127.0.0.1"
        val targetUri = uri ?: "rtsp://$localIp/$rtspSessionId"
        val headers = linkedMapOf(
            "User-Agent" to "AirPlay/550.10",
            "CSeq" to "${cseqGen.getAndIncrement()}",
            "DACP-ID" to dacpId,
            "Active-Remote" to "$activeRemote",
            "Client-Instance" to dacpId,
        )
        val body = if (bodyPlist != null) {
            headers["Content-Type"] = "application/x-apple-binary-plist"
            BPlistWriter.write(bodyPlist)
        } else {
            ByteArray(0)
        }
        val resp = httpExchangeLocked(method, targetUri, "RTSP/1.0", headers, body)
        if (resp.statusCode != 200) throw Exception("RTSP $method failed (${resp.statusCode})")
        return if (resp.body.isNotEmpty()) BPlistReader.parseDictionary(resp.body).orEmpty() else emptyMap()
    }

    private fun httpExchangeLocked(
        method: String,
        uri: String,
        proto: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): RawHttpResponse {
        val out = ctrlOut ?: throw Exception("AirPlay control socket closed")
        val inp = ctrlIn ?: throw Exception("AirPlay control socket closed")
        val sb = StringBuilder("$method $uri $proto\r\n")
        val merged = linkedMapOf<String, String>().apply {
            putAll(headers)
            if (body.isNotEmpty() || method == "POST") put("Content-Length", body.size.toString())
        }
        for ((k, v) in merged) sb.append("$k: $v\r\n")
        sb.append("\r\n")
        val rawReq = sb.toString().toByteArray(Charsets.UTF_8) + body
        val wire = if (ctrlSession.isEnabled) ctrlSession.encrypt(rawReq) else rawReq
        out.write(wire)
        out.flush()

        val tmp = ByteArray(4096)
        while (true) {
            val parsed = tryParseNextHttpResponseLocked()
            if (parsed != null) return parsed
            val n = inp.read(tmp)
            if (n <= 0) throw Exception("AirPlay closed connection")
            val chunk = tmp.copyOf(n)
            val plain = if (ctrlSession.isEnabled) ctrlSession.decrypt(chunk) else chunk
            ctrlReadBuf.write(plain)
        }
    }

    private fun tryParseNextHttpResponseLocked(): RawHttpResponse? {
        val raw = ctrlReadBuf.toByteArray()
        val sep = indexOfHeaderEnd(raw)
        if (sep < 0) return null
        val headerStr = String(raw, 0, sep, Charsets.UTF_8)
        val lines = headerStr.split("\r\n")
        val statusCode = lines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: 0
        var contentLen = 0
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).trim().equals("content-length", ignoreCase = true)) {
                contentLen = line.substring(idx + 1).trim().toIntOrNull() ?: 0
            }
        }
        val bodyStart = sep + 4
        val total = bodyStart + contentLen
        if (raw.size < total) return null
        val body = raw.copyOfRange(bodyStart, total)
        ctrlReadBuf.reset()
        if (raw.size > total) ctrlReadBuf.write(raw, total, raw.size - total)
        return RawHttpResponse(statusCode, body)
    }

    companion object {
        private val AIRPLAY_HEADERS = mapOf(
            "User-Agent" to "AirPlay/320.20",
            "Connection" to "keep-alive",
            "X-Apple-HKP" to "3",
            "Content-Type" to "application/octet-stream",
        )

        fun formatHapError(code: Int): String = when (code) {
            0x01 -> "0x01 Unknown"
            0x02 -> "0x02 Authentication"
            0x03 -> "0x03 Backoff"
            0x04 -> "0x04 MaxPeers"
            0x05 -> "0x05 MaxTries"
            0x06 -> "0x06 Unavailable"
            0x07 -> "0x07 Busy"
            else -> "0x%02X".format(code)
        }

        private fun indexOfHeaderEnd(data: ByteArray): Int {
            for (i in 0..data.size - 4) {
                if (data[i] == 0x0D.toByte() && data[i + 1] == 0x0A.toByte() &&
                    data[i + 2] == 0x0D.toByte() && data[i + 3] == 0x0A.toByte()
                ) return i
            }
            return -1
        }

        fun splitVarintProtobufs(blob: ByteArray): List<ByteArray> {
            val out = mutableListOf<ByteArray>()
            var pos = 0
            while (pos < blob.size) {
                if (blob[pos] == 0x08.toByte()) {
                    out.add(blob.copyOfRange(pos, blob.size))
                    break
                }
                val (len, next) = ProtoVarint.decode(blob, pos) ?: break
                val end = next + len.toInt()
                if (len <= 0 || end > blob.size) break
                out.add(blob.copyOfRange(next, end))
                pos = end
            }
            return out
        }
    }
}
