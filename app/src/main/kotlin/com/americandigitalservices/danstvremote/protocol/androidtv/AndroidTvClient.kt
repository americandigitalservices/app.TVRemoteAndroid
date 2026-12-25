package com.americandigitalservices.danstvremote.protocol.androidtv

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.apple.ProtoReader
import com.americandigitalservices.danstvremote.protocol.apple.ProtoVarint
import com.americandigitalservices.danstvremote.protocol.apple.ProtoWriter
import com.americandigitalservices.danstvremote.protocol.common.AdbClient
import com.americandigitalservices.danstvremote.protocol.common.LocalLanTrustManager
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class AndroidTvDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String = "Google TV",
    val remotePort: Int = 6466,
    val adbAvailable: Boolean = false,
)

/** Pure-Kotlin ASN.1 DER builder for self-signed RSA-2048 X.509 client certificates (mTLS on :6466/:6467). */
object AndroidTvIdentity {
    data class ClientIdentity(
        val privateKey: PrivateKey,
        val certificate: X509Certificate,
        val modulusBytes: ByteArray,
        val exponentBytes: ByteArray,
    )

    fun loadOrCreate(keyDir: File): ClientIdentity {
        keyDir.mkdirs()
        val keyFile = File(keyDir, "androidtv_key.pkcs8")
        val certFile = File(keyDir, "androidtv_cert.der")
        val cf = CertificateFactory.getInstance("X.509")

        if (keyFile.exists() && certFile.exists()) {
            val loaded = runCatching {
                val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                val rsa = cert.publicKey as RSAPublicKey
                ClientIdentity(priv, cert, rsa.modulus.toUnsignedBytes(), rsa.publicExponent.toUnsignedBytes())
            }.getOrNull()
            if (loaded != null) return loaded
        }

        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
        val kp = kpg.generateKeyPair()
        val certDer = buildSelfSignedX509Der(kp.private, kp.public.encoded, commonName = "DansTVRemote")
        val cert = cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

        runCatching {
            keyFile.writeBytes(kp.private.encoded)
            certFile.writeBytes(certDer)
        }
        val rsa = cert.publicKey as RSAPublicKey
        return ClientIdentity(kp.private, cert, rsa.modulus.toUnsignedBytes(), rsa.publicExponent.toUnsignedBytes())
    }

    fun createMutualTlsSocketFactory(id: ClientIdentity): SSLSocketFactory {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("atv", id.privateKey, charArrayOf(), arrayOf(id.certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, charArrayOf())
        }
        val (_, trustManager) = LocalLanTrustManager.createLanSocketFactoryAndTrustManager()
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, arrayOf(trustManager), SecureRandom())
        return ctx.socketFactory
    }

    /** Computes Android TV Remote v2 secret `SHA256(clientMod || clientExp || serverMod || serverExp || nonce)` and verifies check byte. */
    fun computePairingSecret(
        clientModulus: ByteArray,
        clientExponent: ByteArray,
        serverModulus: ByteArray,
        serverExponent: ByteArray,
        pinHex: String,
    ): ByteArray {
        val cleaned = pinHex.trim().uppercase(Locale.US)
        if (cleaned.length != 6) {
            throw IllegalArgumentException("Enter the 6-character hex code shown on your TV (0–9, A–F).")
        }
        val pinBytes = ByteArray(3) { i ->
            cleaned.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte()
                ?: throw IllegalArgumentException("PIN must contain only hex characters (0–9, A–F).")
        }
        val checkByte = pinBytes[0]
        val nonce = pinBytes.copyOfRange(1, 3)

        val md = MessageDigest.getInstance("SHA-256")
        md.update(clientModulus)
        md.update(clientExponent)
        md.update(serverModulus)
        md.update(serverExponent)
        md.update(nonce)
        val digest = md.digest()
        if (digest[0] != checkByte) {
            throw IllegalArgumentException("PIN mismatch — double-check the 6-character code on your TV.")
        }
        return digest
    }

    fun buildSelfSignedX509Der(privateKey: PrivateKey, spkiDer: ByteArray, commonName: String): ByteArray {
        val oidSha256WithRsa = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)
        val oidCommonName = byteArrayOf(0x55, 0x04, 0x03)

        val sigAlg = derSeq(derOid(oidSha256WithRsa), byteArrayOf(0x05, 0x00))
        val name = derSeq(derSet(derSeq(derOid(oidCommonName), derTlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))

        val now = System.currentTimeMillis()
        val validity = derSeq(
            derUtcTime(Date(now - 3_600_000L)),
            derUtcTime(Date(now + 10L * 365 * 24 * 3600 * 1000L)),
        )
        val serial = ByteArray(8).also { SecureRandom().nextBytes(it); it[0] = (it[0].toInt() and 0x7F).toByte().let { b -> if (b == 0.toByte()) 1 else b } }

        val tbs = derSeq(
            derTlv(0xA0, derInt(byteArrayOf(2))), // v3
            derInt(serial),
            sigAlg,
            name,
            validity,
            name,
            spkiDer,
        )

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(tbs)
        }.sign()

        return derSeq(tbs, sigAlg, derBitString(sig))
    }

    fun BigInteger.toUnsignedBytes(): ByteArray {
        val raw = toByteArray()
        return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
    }

    private fun derLength(len: Int): ByteArray {
        if (len < 0x80) return byteArrayOf(len.toByte())
        val bytes = mutableListOf<Byte>()
        var rem = len
        while (rem > 0) {
            bytes.add(0, (rem and 0xFF).toByte())
            rem = rem ushr 8
        }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun derTlv(tag: Int, value: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + derLength(value.size) + value

    private fun derSeq(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return derTlv(0x30, out.toByteArray())
    }

    private fun derSet(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return derTlv(0x31, out.toByteArray())
    }

    private fun derOid(bytes: ByteArray): ByteArray = derTlv(0x06, bytes)

    private fun derInt(rawBigEndian: ByteArray): ByteArray {
        var start = 0
        while (start < rawBigEndian.size - 1 && rawBigEndian[start] == 0.toByte()) start++
        val trimmed = rawBigEndian.copyOfRange(start, rawBigEndian.size)
        val prefixed = if ((trimmed[0].toInt() and 0x80) != 0) byteArrayOf(0x00) + trimmed else trimmed
        return derTlv(0x02, prefixed)
    }

    private fun derBitString(bytes: ByteArray): ByteArray = derTlv(0x03, byteArrayOf(0x00) + bytes)

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }
}

object AndroidTvProto {
    fun pairingRequest(clientName: String = "Dan's TV Remote"): ByteArray = ProtoWriter().apply {
        writeVarintField(1, 2)
        writeVarintField(2, 200)
        writeMessage(10) {
            writeString(1, "com.americandigitalservices.DansTVRemote")
            writeString(2, clientName)
        }
    }.toByteArray()

    fun pairingOption(): ByteArray = ProtoWriter().apply {
        writeVarintField(1, 2)
        writeVarintField(2, 200)
        writeMessage(20) {
            writeMessage(1) {
                writeVarintField(1, 3) // HEXADECIMAL
                writeVarintField(2, 6) // 6 hex chars
            }
            writeVarintField(3, 1) // ROLE_TYPE_INPUT
        }
    }.toByteArray()

    fun pairingConfiguration(): ByteArray = ProtoWriter().apply {
        writeVarintField(1, 2)
        writeVarintField(2, 200)
        writeMessage(30) {
            writeMessage(1) {
                writeVarintField(1, 3)
                writeVarintField(2, 6)
            }
            writeVarintField(2, 1)
        }
    }.toByteArray()

    fun pairingSecret(secret: ByteArray): ByteArray = ProtoWriter().apply {
        writeVarintField(1, 2)
        writeVarintField(2, 200)
        writeMessage(40) { writeBytes(1, secret) }
    }.toByteArray()

    fun remoteConfigure(): ByteArray = ProtoWriter().apply {
        writeMessage(1) {
            writeVarintField(1, 622)
            writeMessage(2) {
                writeString(1, "Android")
                writeString(2, "Dan's TV Remote")
                writeVarintField(3, 1)
                writeString(4, "1")
                writeString(5, "com.americandigitalservices.DansTVRemote")
                writeString(6, "1.0.0")
            }
        }
    }.toByteArray()

    fun remoteSetActive(): ByteArray = ProtoWriter().apply {
        writeMessage(2) { writeVarintField(1, 622) }
    }.toByteArray()

    fun remotePingResponse(val1: Long): ByteArray = ProtoWriter().apply {
        writeMessage(9) { writeVarintField(1, val1) }
    }.toByteArray()

    fun remoteKeyInject(keyCode: Int, direction: Int = 3): ByteArray = ProtoWriter().apply {
        writeMessage(10) {
            writeVarintField(1, keyCode.toLong())
            writeVarintField(2, direction.toLong())
        }
    }.toByteArray()

    fun remoteAppLinkLaunch(url: String): ByteArray = ProtoWriter().apply {
        writeMessage(90) { writeString(1, url) }
    }.toByteArray()

    fun frame(payload: ByteArray): ByteArray = ProtoVarint.encode(payload.size.toLong()) + payload
}

/**
 * Android TV / Google TV client supporting BOTH:
 * - Native Android TV Remote Protocol v2 (mTLS `:6467` 6-hex-char PIN + `:6466` Protobuf remote — no ADB needed!)
 * - Optional ADB (`:5555`) mode for installed package enumeration, text entry, and Now Playing.
 */
class AndroidTvClient(
    val host: String,
    val remotePort: Int = 6466,
    val pairingPort: Int = 6467,
    val adbPort: Int = 5555,
    private val keyDir: File,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var identity: AndroidTvIdentity.ClientIdentity? = null
    private var pairingSocket: SSLSocket? = null
    private var remoteSocket: SSLSocket? = null
    private var remoteOut: OutputStream? = null
    private var remoteReaderJob: Job? = null
    private var adbClient: AdbClient? = null
    private val sendLock = Any()

    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var useAdb: Boolean = false
        private set

    // MARK: - Native Remote v2 Pairing (:6467, 6-char hex PIN)

    suspend fun startNativePairing() = withContext(Dispatchers.IO) {
        disconnect()
        val id = AndroidTvIdentity.loadOrCreate(keyDir)
        identity = id
        val factory = AndroidTvIdentity.createMutualTlsSocketFactory(id)
        val sock = (factory.createSocket() as SSLSocket).apply {
            connect(InetSocketAddress(host, pairingPort), 5_000)
            soTimeout = 8_000
            startHandshake()
        }
        pairingSocket = sock
        val out = sock.outputStream
        val inp = sock.inputStream

        out.write(AndroidTvProto.frame(AndroidTvProto.pairingRequest())); out.flush()
        readVarintFrame(inp) // pairing_request_ack

        out.write(AndroidTvProto.frame(AndroidTvProto.pairingOption())); out.flush()
        readVarintFrame(inp) // pairing_option

        out.write(AndroidTvProto.frame(AndroidTvProto.pairingConfiguration())); out.flush()
        readVarintFrame(inp) // pairing_configuration_ack -> 6-hex-char PIN now displayed on TV
    }

    suspend fun finishNativePairing(pinHex: String) = withContext(Dispatchers.IO) {
        val sock = pairingSocket ?: throw Exception("Android TV pairing not started")
        val id = identity ?: throw Exception("Missing client identity")
        val peerCert = sock.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw Exception("Could not inspect TV TLS certificate")
        val serverRsa = peerCert.publicKey as? RSAPublicKey
            ?: throw Exception("Unsupported TV certificate key type")

        val secret = with(AndroidTvIdentity) {
            computePairingSecret(
                clientModulus = id.modulusBytes,
                clientExponent = id.exponentBytes,
                serverModulus = serverRsa.modulus.toUnsignedBytes(),
                serverExponent = serverRsa.publicExponent.toUnsignedBytes(),
                pinHex = pinHex,
            )
        }
        sock.outputStream.write(AndroidTvProto.frame(AndroidTvProto.pairingSecret(secret)))
        sock.outputStream.flush()

        val resp = readVarintFrame(sock.inputStream)
        val status = ProtoReader(resp).firstInt(2) ?: 0L
        runCatching { sock.close() }
        pairingSocket = null
        if (status != 200L) throw Exception("Google TV rejected pairing (status $status)")
    }

    // MARK: - Connect (Native v2 :6466 or ADB :5555)

    suspend fun connectNative() = withContext(Dispatchers.IO) {
        disconnect()
        val id = AndroidTvIdentity.loadOrCreate(keyDir)
        identity = id
        val factory = AndroidTvIdentity.createMutualTlsSocketFactory(id)
        val sock = (factory.createSocket() as SSLSocket).apply {
            connect(InetSocketAddress(host, remotePort), 5_000)
            soTimeout = 0 // long-lived remote session
            startHandshake()
        }
        remoteSocket = sock
        remoteOut = sock.outputStream
        useAdb = false
        isConnected = true

        sendRemoteFrame(AndroidTvProto.remoteConfigure())
        sendRemoteFrame(AndroidTvProto.remoteSetActive())

        remoteReaderJob = scope.launch {
            val inp = sock.inputStream
            while (isActive && isConnected) {
                val frame = runCatching { readVarintFrame(inp) }.getOrNull() ?: break
                val r = ProtoReader(frame)
                // Answer remote_ping_request (field 8) immediately to keep session alive
                r.firstBytes(8)?.let { pingBytes ->
                    val val1 = ProtoReader(pingBytes).firstInt(1) ?: 0L
                    runCatching { sendRemoteFrame(AndroidTvProto.remotePingResponse(val1)) }
                }
            }
            isConnected = false
        }
    }

    suspend fun connectAdb() {
        disconnect()
        val adb = AdbClient(host, adbPort, keyDir)
        adb.connect()
        adbClient = adb
        useAdb = true
        isConnected = true
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        if (useAdb) {
            adbClient?.sendCommand(command)
            return@withContext
        }
        val keycode = AdbClient.mapCommandToKeyCode(command) ?: return@withContext
        sendRemoteFrame(AndroidTvProto.remoteKeyInject(keycode, direction = 3))
    }

    suspend fun sendText(text: String) {
        if (useAdb) adbClient?.sendText(text)
    }

    suspend fun sendBackspace() = withContext(Dispatchers.IO) {
        if (useAdb) {
            adbClient?.sendBackspace()
        } else {
            sendRemoteFrame(AndroidTvProto.remoteKeyInject(67, direction = 3))
        }
    }

    suspend fun fetchApps(): List<TVApp> {
        if (useAdb) {
            val installed = adbClient?.fetchApps().orEmpty()
            if (installed.isNotEmpty()) return installed
        }
        return curatedAndroidTvApps
    }

    suspend fun launchApp(id: String) = withContext(Dispatchers.IO) {
        if (useAdb && !id.startsWith("http")) {
            adbClient?.launchApp(id)
            return@withContext
        }
        sendRemoteFrame(AndroidTvProto.remoteAppLinkLaunch(id))
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo =
        if (useAdb) adbClient?.fetchNowPlaying() ?: NowPlayingInfo(connected = true, deviceState = "Idle")
        else NowPlayingInfo(connected = isConnected, deviceState = "Idle")

    fun disconnect() {
        isConnected = false
        remoteReaderJob?.cancel(); remoteReaderJob = null
        runCatching { pairingSocket?.close() }; pairingSocket = null
        runCatching { remoteSocket?.close() }; remoteSocket = null; remoteOut = null
        adbClient?.disconnect(); adbClient = null
    }

    private fun sendRemoteFrame(payload: ByteArray) {
        synchronized(sendLock) {
            val out = remoteOut ?: throw Exception("Google TV not connected")
            out.write(AndroidTvProto.frame(payload))
            out.flush()
        }
    }

    private fun readVarintFrame(inp: InputStream): ByteArray {
        var len = 0
        var shift = 0
        while (shift < 35) {
            val b = inp.read()
            if (b < 0) throw Exception("Google TV closed connection")
            len = len or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        if (len <= 0 || len > 1_048_576) return ByteArray(0)
        val dst = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = inp.read(dst, off, len - off)
            if (n <= 0) throw Exception("Google TV closed connection")
            off += n
        }
        return dst
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val curatedAndroidTvApps = listOf(
            TVApp(id = "https://www.youtube.com", name = "YouTube"),
            TVApp(id = "https://www.netflix.com/title", name = "Netflix"),
            TVApp(id = "https://www.disneyplus.com", name = "Disney+"),
            TVApp(id = "https://app.primevideo.com", name = "Prime Video"),
            TVApp(id = "https://tv.apple.com", name = "Apple TV"),
            TVApp(id = "https://play.max.com", name = "Max"),
            TVApp(id = "https://www.hulu.com", name = "Hulu"),
            TVApp(id = "https://open.spotify.com", name = "Spotify"),
            TVApp(id = "https://app.plex.tv", name = "Plex"),
            TVApp(id = "https://tv.youtube.com", name = "YouTube TV"),
        )

        suspend fun probeDeviceInfo(host: String, timeoutMs: Int = 1_200): AndroidTvDeviceInfo? =
            withContext(Dispatchers.IO) {
                val remoteTlsOpen = runCatching {
                    val (sslFactory, _) = LocalLanTrustManager.createLanSocketFactoryAndTrustManager()
                    (sslFactory.createSocket() as SSLSocket).use { sock ->
                        sock.connect(InetSocketAddress(host, 6466), timeoutMs)
                        sock.soTimeout = timeoutMs
                        sock.startHandshake()
                        true
                    }
                }.getOrDefault(false)
                if (!remoteTlsOpen) return@withContext null

                val adbOpen = AdbClient.probePort(host, 5555, timeoutMs.coerceAtMost(800))
                var name = "Google TV ($host)"
                var model = "Android / Google TV"
                var deviceId = "androidtv-$host"

                runCatching {
                    val probe = OkHttpLanClient.probeClient(timeoutMs.toLong())
                    val req = Request.Builder().url("http://$host:8008/setup/eureka_info").get().build()
                    probe.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val obj = json.parseToJsonElement(resp.body?.string() ?: return@use).jsonObject
                        obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { name = it }
                        obj["model_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { model = it }
                        obj["ssdp_udn"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { deviceId = it }
                    }
                }

                AndroidTvDeviceInfo(
                    id = deviceId,
                    name = name,
                    model = model,
                    remotePort = 6466,
                    adbAvailable = adbOpen,
                )
            }
    }
}
