package com.americandigitalservices.danstvremote.protocol.common

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

class AdbAuthorizationPendingException : Exception(
    "Accept the \"Allow USB debugging\" prompt on your TV screen."
)

object AdbCommand {
    const val CNXN: Int = 0x4E584E43 // "CNXN"
    const val AUTH: Int = 0x48545541 // "AUTH"
    const val OPEN: Int = 0x4E45504F // "OPEN"
    const val OKAY: Int = 0x59414B4F // "OKAY"
    const val CLSE: Int = 0x45534C43 // "CLSE"
    const val WRTE: Int = 0x45545257 // "WRTE"

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3
}

data class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray = ByteArray(0),
) {
    fun serialize(): ByteArray {
        val buf = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(payload.size)
        buf.putInt(checksum(payload))
        buf.putInt(command xor -1)
        buf.put(payload)
        return buf.array()
    }

    data class Header(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLen: Int,
        val checksum: Int,
    )

    companion object {
        fun checksum(data: ByteArray): Int {
            var sum = 0
            for (b in data) {
                sum += (b.toInt() and 0xFF)
            }
            return sum
        }

        fun parseHeader(data: ByteArray): Header? {
            if (data.size < 24) return null
            val buf = ByteBuffer.wrap(data, 0, 24).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = buf.int
            val arg0 = buf.int
            val arg1 = buf.int
            val len = buf.int
            val csum = buf.int
            val magic = buf.int
            if (magic != (cmd xor -1) || len < 0 || len > 1_048_576) return null
            return Header(cmd, arg0, arg1, len, csum)
        }
    }
}

class AdbKeyPair private constructor(
    private val privateKey: PrivateKey,
    val adbPublicKeyString: String,
) {
    /** Signs the 20-byte ADB AUTH token using raw SHA-1 PKCS#1 v1.5 DigestInfo + NONEwithRSA. */
    fun signToken(token: ByteArray): ByteArray {
        val sha1DigestInfoPrefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14,
        )
        val sig = Signature.getInstance("NONEwithRSA")
        sig.initSign(privateKey)
        sig.update(sha1DigestInfoPrefix)
        sig.update(token)
        return sig.sign()
    }

    companion object {
        fun loadOrCreate(configDir: File): AdbKeyPair {
            val keyFile = File(configDir, "adb_key.pkcs8")
            val kf = KeyFactory.getInstance("RSA")
            val privKey: RSAPrivateCrtKey = if (keyFile.exists()) {
                runCatching {
                    kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) as RSAPrivateCrtKey
                }.getOrNull() ?: generateAndSave(keyFile)
            } else {
                generateAndSave(keyFile)
            }

            val pubSpec = RSAPublicKeySpec(privKey.modulus, privKey.publicExponent)
            val pubKey = kf.generatePublic(pubSpec) as RSAPublicKey
            val formatted = encodeAndroidAdbPublicKey(pubKey)
            return AdbKeyPair(privKey, formatted)
        }

        private fun generateAndSave(keyFile: File): RSAPrivateCrtKey {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val kp = kpg.generateKeyPair()
            keyFile.parentFile?.mkdirs()
            keyFile.writeBytes(kp.private.encoded)
            return kp.private as RSAPrivateCrtKey
        }

        /** Encodes a 2048-bit RSA public key into Android ADB's 524-byte RSAPublicKey struct. */
        fun encodeAndroidAdbPublicKey(publicKey: RSAPublicKey): String {
            val n = publicKey.modulus
            val e = publicKey.publicExponent.toInt()
            val wordCount = 64 // 2048 / 32

            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0 = n.mod(r32).toLong()
            val n0inv = (-BigInteger.valueOf(n0).modInverse(r32).toLong()).toInt()
            val rr = BigInteger.ONE.shiftLeft(4096).mod(n)

            val out = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(wordCount)
            out.putInt(n0inv)
            writeLittleEndianWords(out, n, wordCount)
            writeLittleEndianWords(out, rr, wordCount)
            out.putInt(e)

            return Base64.getEncoder().encodeToString(out.array()) + " DansTVRemote"
        }

        private fun writeLittleEndianWords(out: ByteBuffer, value: BigInteger, words: Int) {
            var cur = value
            val mask = BigInteger.valueOf(0xFFFFFFFFL)
            repeat(words) {
                out.putInt(cur.and(mask).toInt())
                cur = cur.shiftRight(32)
            }
        }
    }
}

class AdbClient(
    val host: String,
    val port: Int = 5555,
    private val keyDir: File,
) {
    private val mutex = Mutex()
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: OutputStream? = null
    private var nextLocalId = 1

    @Volatile
    var isConnected: Boolean = false
        private set

    suspend fun connect(timeoutMs: Int = 18_000) = mutex.withLock {
        withContext(Dispatchers.IO) {
            disconnectLocked()
            val keyPair = AdbKeyPair.loadOrCreate(keyDir)
            val sock = Socket()
            sock.connect(InetSocketAddress(host, port), 4_000)
            sock.soTimeout = timeoutMs
            val inp = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()

            socket = sock
            input = inp
            output = out

            val banner = "host::DansTVRemote\u0000".toByteArray(Charsets.UTF_8)
            out.write(AdbPacket(AdbCommand.CNXN, 0x0100_0000, 262_144, banner).serialize())
            out.flush()

            var sentSignature = false
            while (true) {
                val pkt = readPacket(inp) ?: throw Exception("ADB connection closed during handshake")
                when (pkt.command) {
                    AdbCommand.CNXN -> {
                        isConnected = true
                        sock.soTimeout = 5_000
                        return@withContext
                    }
                    AdbCommand.AUTH -> {
                        if (pkt.arg0 == AdbCommand.AUTH_TOKEN) {
                            if (!sentSignature) {
                                sentSignature = true
                                val signed = keyPair.signToken(pkt.payload)
                                out.write(AdbPacket(AdbCommand.AUTH, AdbCommand.AUTH_SIGNATURE, 0, signed).serialize())
                                out.flush()
                            } else {
                                val pubPayload = (keyPair.adbPublicKeyString + "\u0000").toByteArray(Charsets.UTF_8)
                                out.write(AdbPacket(AdbCommand.AUTH, AdbCommand.AUTH_RSAPUBLICKEY, 0, pubPayload).serialize())
                                out.flush()
                                // Wait briefly for TV user to tap Allow, or report authorization pending
                                sock.soTimeout = 15_000
                                val next = runCatching { readPacket(inp) }.getOrNull()
                                if (next?.command == AdbCommand.CNXN) {
                                    isConnected = true
                                    sock.soTimeout = 5_000
                                    return@withContext
                                }
                                disconnectLocked()
                                throw AdbAuthorizationPendingException()
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun shell(command: String): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isConnected) throw Exception("ADB not connected")
            val inp = input ?: throw Exception("ADB not connected")
            val out = output ?: throw Exception("ADB not connected")
            val localId = nextLocalId++
            val openPayload = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            out.write(AdbPacket(AdbCommand.OPEN, localId, 0, openPayload).serialize())
            out.flush()

            val sb = StringBuilder()
            var remoteId = 0
            while (true) {
                val pkt = readPacket(inp) ?: break
                when (pkt.command) {
                    AdbCommand.OKAY -> if (pkt.arg1 == localId) remoteId = pkt.arg0
                    AdbCommand.WRTE -> if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                        sb.append(pkt.payload.toString(Charsets.UTF_8))
                        out.write(AdbPacket(AdbCommand.OKAY, localId, remoteId).serialize())
                        out.flush()
                    }
                    AdbCommand.CLSE -> if (pkt.arg1 == localId) {
                        out.write(AdbPacket(AdbCommand.CLSE, localId, pkt.arg0).serialize())
                        out.flush()
                        break
                    }
                }
            }
            sb.toString()
        }
    }

    suspend fun sendCommand(action: String) {
        val keyCode = mapCommandToKeyCode(action) ?: return
        shell("input keyevent $keyCode")
    }

    suspend fun sendText(text: String) {
        val escaped = text.replace(" ", "%s").replace("\"", "\\\"").replace("'", "\\'")
        shell("input text \"$escaped\"")
    }

    suspend fun sendBackspace() {
        shell("input keyevent 67")
    }

    suspend fun fetchApps(): List<TVApp> {
        val raw = runCatching { shell("pm list packages -3") }.getOrDefault("")
        return raw.lineSequence()
            .map { it.trim().removePrefix("package:") }
            .filter { it.isNotEmpty() }
            .map { pkg -> TVApp(id = pkg, name = prettifyPackageName(pkg)) }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    suspend fun launchApp(packageName: String) {
        shell("monkey -p $packageName -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p $packageName 1")
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo {
        val dump = runCatching { shell("dumpsys media_session") }.getOrDefault("")
        val state = when {
            dump.contains("state=3") || dump.contains("STATE_PLAYING") -> "Playing"
            dump.contains("state=2") || dump.contains("STATE_PAUSED") -> "Paused"
            else -> "Idle"
        }
        val pkgMatch = Regex("package=([a-zA-Z0-9_.]+)").find(dump)
        val pkg = pkgMatch?.groupValues?.getOrNull(1)
        val appName = pkg?.let(::prettifyPackageName)
        return NowPlayingInfo(
            connected = true,
            title = appName,
            deviceState = state,
            appName = appName,
            appId = pkg,
        )
    }

    fun disconnect() {
        disconnectLocked()
    }

    private fun disconnectLocked() {
        isConnected = false
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun readPacket(inp: BufferedInputStream): AdbPacket? {
        val hdrBytes = ByteArray(24)
        if (!readExact(inp, hdrBytes)) return null
        val hdr = AdbPacket.parseHeader(hdrBytes) ?: return null
        val payload = ByteArray(hdr.dataLen)
        if (hdr.dataLen > 0 && !readExact(inp, payload)) return null
        return AdbPacket(hdr.command, hdr.arg0, hdr.arg1, payload)
    }

    private fun readExact(inp: BufferedInputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size) {
            val n = inp.read(dst, offset, dst.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    companion object {
        /** Validates that a raw 24-byte reply is a real ADB `AUTH` or `CNXN` header (rejects PTZ cameras / non-ADB ports). */
        fun isValidAdbProbeResponse(data: ByteArray): Boolean {
            val header = AdbPacket.parseHeader(data) ?: return false
            return header.command == AdbCommand.AUTH || header.command == AdbCommand.CNXN
        }

        /** Sends a read-only ADB `CNXN` header (never sends RSA pubkey -> never triggers TV popup) and verifies ADB reply. */
        suspend fun probePort(host: String, port: Int = 5555, timeoutMs: Int = 900): Boolean =
            withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(host, port), timeoutMs)
                        sock.soTimeout = timeoutMs
                        val cnxn = AdbPacket(
                            command = AdbCommand.CNXN,
                            arg0 = 0x0100_0000,
                            arg1 = 262_144,
                            payload = "host::DansTVRemote\u0000".toByteArray(Charsets.UTF_8),
                        )
                        sock.getOutputStream().write(cnxn.serialize())
                        sock.getOutputStream().flush()
                        val reply = ByteArray(24)
                        var off = 0
                        val inp = sock.getInputStream()
                        while (off < 24) {
                            val n = inp.read(reply, off, 24 - off)
                            if (n <= 0) return@use false
                            off += n
                        }
                        isValidAdbProbeResponse(reply)
                    }
                }.getOrDefault(false)
            }

        fun mapCommandToKeyCode(action: String): Int? = when (action) {
            "up" -> 19
            "down" -> 20
            "left" -> 21
            "right" -> 22
            "select" -> 23
            "menu" -> 4
            "home", "exit" -> 3
            "play_pause" -> 85
            "play" -> 126
            "pause" -> 127
            "stop" -> 86
            "skip_forward" -> 90
            "skip_backward", "rewind", "instant_replay" -> 89
            "search" -> 84
            "tv_tuner" -> 170
            "channel_prev" -> 229
            "num_dash" -> 69
            "volume_up" -> 24
            "volume_down" -> 25
            "mute" -> 164
            "turn_on" -> 224
            "turn_off" -> 223
            "input_source" -> 178
            "channel_up" -> 166
            "channel_down" -> 167
            "guide" -> 172
            "info" -> 165
            "settings_menu" -> 82
            "captions" -> 175
            "num_0" -> 7
            "num_1" -> 8
            "num_2" -> 9
            "num_3" -> 10
            "num_4" -> 11
            "num_5" -> 12
            "num_6" -> 13
            "num_7" -> 14
            "num_8" -> 15
            "num_9" -> 16
            else -> null
        }

        private fun prettifyPackageName(pkg: String): String {
            val tail = pkg.substringAfterLast('.')
            return tail.replaceFirstChar { it.uppercase() }
        }
    }
}
