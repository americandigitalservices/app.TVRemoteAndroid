package com.americandigitalservices.danstvremote.sync

import com.americandigitalservices.danstvremote.protocol.common.LocalLanTrustManager
import com.americandigitalservices.danstvremote.storage.WatchSyncBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Zero-Play-Services local-LAN sync between Dan's TV Remote (Phone/Tablet) and Wear OS Watch.
 *
 * Security model:
 * 1. Phone generates a 6-digit ephemeral PIN and encrypts [WatchSyncBundle] with AES-256-GCM
 *    using a key derived via PBKDF2-HMAC-SHA256 (100,000 iterations, random 16-byte salt).
 * 2. Phone broadcasts a small UDP LAN beacon on [BEACON_PORT] advertising only its ephemeral port,
 *    friendly device name, and paired TV count (never any credentials).
 * 3. Watch discovers the beacon on local Wi-Fi, fetches the encrypted envelope over LAN TCP/HTTP,
 *    and decrypts it locally once the user enters the 6-digit PIN on the watch.
 */
object LocalWatchSync {
    const val BEACON_PORT = 49876
    private const val BEACON_PREFIX = "DANSTV_SYNC_V1"
    private const val PBKDF2_ITERATIONS = 100_000
    private const val AES_KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    data class EncryptedSyncEnvelope(
        val version: Int = 1,
        val saltBase64: String,
        val ivBase64: String,
        val ciphertextBase64: String,
    )

    data class DiscoveredSyncHost(
        val host: String,
        val port: Int,
        val deviceName: String,
        val tvCount: Int,
    )

    fun generatePin(random: SecureRandom = SecureRandom()): String =
        "%06d".format(random.nextInt(1_000_000))

    fun encryptBundle(
        bundle: WatchSyncBundle,
        pin: String,
        random: SecureRandom = SecureRandom(),
    ): EncryptedSyncEnvelope {
        val cleanPin = pin.trim()
        require(cleanPin.length >= 4) { "Sync PIN must be at least 4 characters" }
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = deriveAesKey(cleanPin, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintext = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)
        val encoder = Base64.getEncoder()
        return EncryptedSyncEnvelope(
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext),
        )
    }

    fun decryptBundle(envelope: EncryptedSyncEnvelope, pin: String): WatchSyncBundle {
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(envelope.saltBase64)
        val iv = decoder.decode(envelope.ivBase64)
        val ciphertext = decoder.decode(envelope.ciphertextBase64)
        val key = deriveAesKey(pin.trim(), salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintext = cipher.doFinal(ciphertext)
        return json.decodeFromString(plaintext.toString(Charsets.UTF_8))
    }

    fun formatBeaconMessage(port: Int, tvCount: Int, deviceName: String): String {
        val safeName = deviceName.replace("|", " ").replace("\n", " ").trim().ifEmpty { "Android Phone" }
        return "$BEACON_PREFIX|$port|$tvCount|$safeName"
    }

    fun parseBeaconMessage(raw: String, sourceHost: String): DiscoveredSyncHost? {
        if (!LocalLanTrustManager.isPrivateLanHost(sourceHost)) return null
        val parts = raw.trim().split("|")
        if (parts.size < 4 || parts[0] != BEACON_PREFIX) return null
        val port = parts[1].toIntOrNull()?.takeIf { it in 1024..65535 } ?: return null
        val tvCount = parts[2].toIntOrNull()?.coerceAtLeast(0) ?: return null
        val name = parts.drop(3).joinToString("|").trim().ifEmpty { "Android Phone" }
        return DiscoveredSyncHost(
            host = sourceHost,
            port = port,
            deviceName = name,
            tvCount = tvCount,
        )
    }

    /** Listen for a nearby Phone/Tablet running [LocalWatchSyncServer] on the local Wi-Fi network. */
    suspend fun discoverSyncHost(timeoutMs: Long = 5_000L): DiscoveredSyncHost? = withContext(Dispatchers.IO) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(BEACON_PORT))
                soTimeout = 700
            }
            val buffer = ByteArray(512)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val host = packet.address?.hostAddress ?: continue
                    val parsed = parseBeaconMessage(msg, host)
                    if (parsed != null) return@withContext parsed
                } catch (_: SocketTimeoutException) {
                    // keep listening until deadline
                }
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            runCatching { socket?.close() }
        }
    }

    /** Fetch the encrypted sync envelope from a discovered LAN phone/tablet and decrypt it with [pin]. */
    suspend fun fetchAndDecrypt(host: DiscoveredSyncHost, pin: String): WatchSyncBundle = withContext(Dispatchers.IO) {
        require(LocalLanTrustManager.isPrivateLanHost(host.host)) {
            "Refusing to sync from non-LAN host: ${host.host}"
        }
        val url = URL("http://${host.host}:${host.port}/sync")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4_000
            readTimeout = 4_000
            useCaches = false
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Sync server returned HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val envelope = json.decodeFromString<EncryptedSyncEnvelope>(body)
            decryptBundle(envelope, pin)
        } finally {
            conn.disconnect()
        }
    }

    private fun deriveAesKey(pin: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, AES_KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    internal fun lanBroadcastAddresses(): List<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                nif.interfaceAddresses.forEach { ifAddr ->
                    ifAddr.broadcast?.let { targets.add(it) }
                }
            }
        }
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        return targets.toList()
    }
}

/**
 * Ephemeral Phone/Tablet-side LAN server that serves one PIN-encrypted [WatchSyncBundle]
 * over local Wi-Fi and advertises itself via UDP beacon until stopped or timed out.
 */
class LocalWatchSyncServer(
    private val bundle: WatchSyncBundle,
    private val deviceName: String,
    private val pin: String = LocalWatchSync.generatePin(),
    private val onSynced: () -> Unit = {},
) {
    private val json = Json { encodeDefaults = true }
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var beaconJob: Job? = null

    val activePin: String get() = pin
    val port: Int get() = serverSocket?.localPort ?: 0

    fun start(scope: CoroutineScope, timeoutMs: Long = 120_000L): Int {
        stop()
        val envelopeJson = json.encodeToString(LocalWatchSync.encryptBundle(bundle, pin))
        val envelopeBytes = envelopeJson.toByteArray(Charsets.UTF_8)
        val srv = ServerSocket(0).apply {
            reuseAddress = true
            soTimeout = 1_000
        }
        serverSocket = srv
        val boundPort = srv.localPort
        val tvCount = bundle.cachedDevices.size

        serverJob = scope.launch(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + timeoutMs
            try {
                while (isActive && System.currentTimeMillis() < deadline && !srv.isClosed) {
                    val client = try {
                        srv.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    runCatching {
                        client.soTimeout = 3_000
                        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = client.getOutputStream()
                        if (requestLine.startsWith("GET /sync")) {
                            val header = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: application/json; charset=utf-8\r\n")
                                append("Content-Length: ${envelopeBytes.size}\r\n")
                                append("Connection: close\r\n\r\n")
                            }.toByteArray(Charsets.US_ASCII)
                            out.write(header)
                            out.write(envelopeBytes)
                            out.flush()
                            onSynced()
                        } else {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                        }
                    }
                    runCatching { client.close() }
                }
            } finally {
                stop()
            }
        }

        beaconJob = scope.launch(Dispatchers.IO) {
            val payload = LocalWatchSync.formatBeaconMessage(boundPort, tvCount, deviceName).toByteArray(Charsets.UTF_8)
            val deadline = System.currentTimeMillis() + timeoutMs
            val udp = runCatching { DatagramSocket().apply { broadcast = true } }.getOrNull() ?: return@launch
            try {
                while (isActive && System.currentTimeMillis() < deadline && !srv.isClosed) {
                    LocalWatchSync.lanBroadcastAddresses().forEach { addr ->
                        runCatching {
                            udp.send(DatagramPacket(payload, payload.size, addr, LocalWatchSync.BEACON_PORT))
                        }
                    }
                    delay(1_200L)
                }
            } finally {
                runCatching { udp.close() }
            }
        }

        return boundPort
    }

    fun stop() {
        beaconJob?.cancel()
        beaconJob = null
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}
