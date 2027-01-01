package com.americandigitalservices.danstvremote.protocol.samsung

import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin implementation of Samsung SmartView2 Secure Pairing Protocol (SPC)
 * and 3-round Rijndael / AES-128-ECB Socket.IO command encryption for 2014–2015 H & J series TVs
 * (e.g. UN50H6350, Orsay / early Tizen using `:8080/ws/pairing` and `:8000/socket.io/1/`).
 */
object SamsungSmartCrypto {
    const val PUBLIC_KEY_HEX =
        "2cb12bb2cbf7cec713c0fff7b59ae68a96784ae517f41d259a45d20556177c0ffe951ca60ec03a990c9412619d1bee30adc7773088c5721664cffcedacf6d251cb4b76e2fd7aef09b3ae9f9496ac8d94ed2b262eee37291c8b237e880cc7c021fb1be0881f3d0bffa4234d3b8e6a61530c00473ce169c025f47fcc001d9b8051"
    const val PRIVATE_KEY_HEX =
        "2fd6334713816fae018cdee4656c5033a8d6b00e8eaea07b3624999242e96247112dcd019c4191f4643c3ce1605002b2e506e7f1d1ef8d9b8044e46d37c0d5263216a87cd783aa185490436c4a0cb2c524e15bc1bfeae703bcbc4b74a0540202e8d79cadaae85c6f9c218bc1107d1f5b4b9bd87160e782f4e436eeb17485ab4d"
    const val WB_KEY_HEX = "abbb120c09e7114243d1fa0102163b27"
    const val TRANS_KEY_HEX = "6c9474469ddf7578f3e5ad8a4c703d99"
    const val PRIME_HEX =
        "b361eb0ab01c3439f2c16ffda7b05e3e320701ebee3e249123c3586765fd5bf6c1dfa88bb6bb5da3fde74737cd88b6a26c5ca31d81d18e3515533d08df619317063224cf0943a2f29a5fe60c1c31ddf28334ed76a6478a1122fb24c4a94c8711617ddfe90cf02e643cd82d4748d6d4a7ca2f47d88563aa2baf6482e124acd7dd"

    data class ServerHelloResult(val serverHello: ByteArray, val dataHash: ByteArray, val aesKey: ByteArray)
    data class ClientHelloResult(val ctx: ByteArray, val skPrime: ByteArray)

    fun sha1(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)

    fun hexToBytes(hex: String): ByteArray? {
        val cleaned = hex.trim()
        if (cleaned.length % 2 != 0) return null
        val out = ByteArray(cleaned.length / 2)
        for (i in out.indices) {
            val b = cleaned.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
            out[i] = b.toByte()
        }
        return out
    }

    fun bytesToHexUpper(data: ByteArray): String =
        data.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

    private fun aesEcb(encrypt: Boolean, padding: Boolean, key: ByteArray, input: ByteArray): ByteArray {
        val mode = if (padding) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding"
        val cipher = Cipher.getInstance(mode)
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(input)
    }

    private fun aesCbcNoPadding(encrypt: Boolean, key: ByteArray, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(ByteArray(16)),
        )
        return cipher.doFinal(input)
    }

    private val aesSBox = intArrayOf(
        0x63,0x7c,0x77,0x7b,0xf2,0x6b,0x6f,0xc5,0x30,0x01,0x67,0x2b,0xfe,0xd7,0xab,0x76,
        0xca,0x82,0xc9,0x7d,0xfa,0x59,0x47,0xf0,0xad,0xd4,0xa2,0xaf,0x9c,0xa4,0x72,0xc0,
        0xb7,0xfd,0x93,0x26,0x36,0x3f,0xf7,0xcc,0x34,0xa5,0xe5,0xf1,0x71,0xd8,0x31,0x15,
        0x04,0xc7,0x23,0xc3,0x18,0x96,0x05,0x9a,0x07,0x12,0x80,0xe2,0xeb,0x27,0xb2,0x75,
        0x09,0x83,0x2c,0x1a,0x1b,0x6e,0x5a,0xa0,0x52,0x3b,0xd6,0xb3,0x29,0xe3,0x2f,0x84,
        0x53,0xd1,0x00,0xed,0x20,0xfc,0xb1,0x5b,0x6a,0xcb,0xbe,0x39,0x4a,0x4c,0x58,0xcf,
        0xd0,0xef,0xaa,0xfb,0x43,0x4d,0x33,0x85,0x45,0xf9,0x02,0x7f,0x50,0x3c,0x9f,0xa8,
        0x51,0xa3,0x40,0x8f,0x92,0x9d,0x38,0xf5,0xbc,0xb6,0xda,0x21,0x10,0xff,0xf3,0xd2,
        0xcd,0x0c,0x13,0xec,0x5f,0x97,0x44,0x17,0xc4,0xa7,0x7e,0x3d,0x64,0x5d,0x19,0x73,
        0x60,0x81,0x4f,0xdc,0x22,0x2a,0x90,0x88,0x46,0xee,0xb8,0x14,0xde,0x5e,0x0b,0xdb,
        0xe0,0x32,0x3a,0x0a,0x49,0x06,0x24,0x5c,0xc2,0xd3,0xac,0x62,0x91,0x95,0xe4,0x79,
        0xe7,0xc8,0x37,0x6d,0x8d,0xd5,0x4e,0xa9,0x6c,0x56,0xf4,0xea,0x65,0x7a,0xae,0x08,
        0xba,0x78,0x25,0x2e,0x1c,0xa6,0xb4,0xc6,0xe8,0xdd,0x74,0x1f,0x4b,0xbd,0x8b,0x8a,
        0x70,0x3e,0xb5,0x66,0x48,0x03,0xf6,0x0e,0x61,0x35,0x57,0xb9,0x86,0xc1,0x1d,0x9e,
        0xe1,0xf8,0x98,0x11,0x69,0xd9,0x8e,0x94,0x9b,0x1e,0x87,0xe9,0xce,0x55,0x28,0xdf,
        0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16,
    )
    private val aesRcon = intArrayOf(0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36)

    private fun xtime(a: Int): Int = if ((a and 0x80) != 0) ((a shl 1) xor 0x1B) and 0xFF else (a shl 1) and 0xFF

    /** Pure-Kotlin AES-128 block encryption with configurable round count (Samsung uses 3 rounds). */
    fun aes128EncryptBlock(block16: ByteArray, key16: ByteArray, rounds: Int): ByteArray? {
        if (block16.size != 16 || key16.size != 16 || rounds !in 1..10) return null
        val rk = ArrayList<IntArray>(rounds + 1)
        rk.add(IntArray(16) { key16[it].toInt() and 0xFF })
        for (r in 0 until rounds) {
            val prev = rk[r]
            val next = IntArray(16)
            next[0] = prev[0] xor (aesSBox[prev[13]] xor aesRcon[r])
            next[1] = prev[1] xor aesSBox[prev[14]]
            next[2] = prev[2] xor aesSBox[prev[15]]
            next[3] = prev[3] xor aesSBox[prev[12]]
            for (i in 4 until 16) next[i] = prev[i] xor next[i - 4]
            rk.add(next)
        }
        var s = IntArray(16) { (block16[it].toInt() and 0xFF) xor rk[0][it] }
        for (r in 1..rounds) {
            for (i in 0 until 16) s[i] = aesSBox[s[i]]
            s = intArrayOf(
                s[0], s[5], s[10], s[15],
                s[4], s[9], s[14], s[3],
                s[8], s[13], s[2], s[7],
                s[12], s[1], s[6], s[11],
            )
            if (r < rounds) {
                val m = IntArray(16)
                for (c in 0 until 4) {
                    val a0 = s[4 * c]; val a1 = s[4 * c + 1]; val a2 = s[4 * c + 2]; val a3 = s[4 * c + 3]
                    val t = a0 xor a1 xor a2 xor a3
                    m[4 * c + 0] = a0 xor t xor xtime(a0 xor a1)
                    m[4 * c + 1] = a1 xor t xor xtime(a1 xor a2)
                    m[4 * c + 2] = a2 xor t xor xtime(a2 xor a3)
                    m[4 * c + 3] = a3 xor t xor xtime(a3 xor a0)
                }
                s = m
            }
            for (i in 0 until 16) s[i] = s[i] xor rk[r][i]
        }
        return ByteArray(16) { s[it].toByte() }
    }

    fun applyKeyTransform(input16: ByteArray): ByteArray? {
        val transKey = hexToBytes(TRANS_KEY_HEX) ?: return null
        return aes128EncryptBlock(input16, transKey, rounds = 3)
    }

    fun generateServerHello(userId: String, pin: String): ServerHelloResult? {
        val pubKey = hexToBytes(PUBLIC_KEY_HEX) ?: return null
        val wbKey = hexToBytes(WB_KEY_HEX) ?: return null
        val aesKey = sha1(pin.toByteArray(Charsets.UTF_8)).copyOfRange(0, 16)
        val encrypted = aesCbcNoPadding(true, aesKey, pubKey)
        val swapped = aesEcb(true, false, wbKey, encrypted)

        val userBytes = userId.toByteArray(Charsets.UTF_8)
        val data = ByteArrayOutputStream().apply {
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(userBytes.size).array())
            write(userBytes)
            write(swapped)
        }.toByteArray()
        val dataHash = sha1(data)

        val serverHello = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x01, 0x02, 0x00, 0x00, 0x00, 0x00, 0x00))
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(userBytes.size + 132).array())
            write(data)
            write(ByteArray(5))
        }.toByteArray()
        return ServerHelloResult(serverHello, dataHash, aesKey)
    }

    fun parseClientHello(clientHelloHex: String, aesKey: ByteArray, gUserId: String): ClientHelloResult? {
        val data = hexToBytes(clientHelloHex) ?: return null
        if (data.size < 15 + 128 + 20 + 5) return null
        val pubKey = hexToBytes(PUBLIC_KEY_HEX) ?: return null
        val prime = hexToBytes(PRIME_HEX) ?: return null
        val priv = hexToBytes(PRIVATE_KEY_HEX) ?: return null
        val wbKey = hexToBytes(WB_KEY_HEX) ?: return null

        val userIdLen = ByteBuffer.wrap(data, 11, 4).order(ByteOrder.BIG_ENDIAN).int
        val userIdPos = 15
        val flagPos = userIdPos + userIdLen + 128 + 20
        if (userIdLen < 0 || flagPos + 5 > data.size) return null

        val userId = data.copyOfRange(userIdPos, userIdPos + userIdLen)
        val encWbGx = data.copyOfRange(userIdPos + userIdLen, userIdPos + userIdLen + 128)
        val dataHash2 = data.copyOfRange(userIdPos + userIdLen + 128, flagPos)

        val encGx = aesEcb(false, false, wbKey, encWbGx)
        val pGx = aesCbcNoPadding(false, aesKey, encGx)

        val bnSecret = BigInteger(1, pGx).modPow(BigInteger(1, priv), BigInteger(1, prime))
        val secretRaw = bnSecret.toByteArray()
        val secret = if (secretRaw.size > 1 && secretRaw[0] == 0.toByte()) {
            secretRaw.copyOfRange(1, secretRaw.size)
        } else {
            secretRaw
        }

        val dataHash3 = sha1(userId + secret)
        if (!dataHash2.contentEquals(dataHash3)) return null
        if (data[flagPos] != 0.toByte()) return null
        if (ByteBuffer.wrap(data, flagPos + 1, 4).order(ByteOrder.BIG_ENDIAN).int != 0) return null

        val finalBuf = ByteArrayOutputStream().apply {
            write(userId)
            write(gUserId.toByteArray(Charsets.UTF_8))
            write(pGx)
            write(pubKey)
            write(secret)
        }.toByteArray()

        val skPrime = sha1(finalBuf)
        val skPrimeHash = sha1(skPrime + byteArrayOf(0x00))
        val ctx = applyKeyTransform(skPrimeHash.copyOfRange(0, 16)) ?: return null
        return ClientHelloResult(ctx, skPrime)
    }

    fun generateServerAcknowledge(skPrime: ByteArray): String =
        "0103000000000000000014" + bytesToHexUpper(sha1(skPrime + byteArrayOf(0x01))) + "0000000000"

    fun verifyClientAcknowledge(clientAckHex: String, skPrime: ByteArray): Boolean =
        clientAckHex.equals(
            "0104000000000000000014" + bytesToHexUpper(sha1(skPrime + byteArrayOf(0x02))) + "0000000000",
            ignoreCase = true,
        )

    fun buildEncryptedCommandFrame(keyCommand: String, sessionId: Int, ctxKey: ByteArray): String {
        val innerJson =
            """{"method":"POST","body":{"plugin":"RemoteControl","param1":"uuid:12345","param2":"Click","param3":"$keyCommand","param4":false,"api":"SendRemoteKey","version":"1.000"}}"""
        val encrypted = aesEcb(true, true, ctxKey, innerJson.toByteArray(Charsets.UTF_8))
        val intArray = encrypted.joinToString(",") { (it.toInt() and 0xFF).toString() }
        return """5::/com.samsung.companion:{"name":"callCommon","args":[{"Session_Id":$sessionId,"body":"[$intArray]"}]}"""
    }
}

class SamsungEncryptedClient(
    val host: String,
    val pairingPort: Int = 8080,
    val controlPort: Int = 8000,
) {
    private val httpClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
    private val wsClient = OkHttpLanClient.webSocketClient(connectTimeoutMs = 5_000)

    @Volatile private var ws: WebSocket? = null
    @Volatile var isConnected: Boolean = false
        private set
    private var sessionId: Int? = null
    private var ctxKey: ByteArray? = null

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        val checkReq = Request.Builder().url("http://$host:$pairingPort/ws/apps/CloudPINPage").get().build()
        val running = runCatching {
            httpClient.newCall(checkReq).execute().use { resp ->
                resp.body?.string()?.contains("<state>running</state>", ignoreCase = true) == true
            }
        }.getOrDefault(false)
        if (!running) {
            val showReq = Request.Builder()
                .url("http://$host:$pairingPort/ws/apps/CloudPINPage")
                .post("pin4".toRequestBody("text/plain".toMediaType()))
                .build()
            httpClient.newCall(showReq).execute().close()
        }
    }

    suspend fun finishPairing(pin: String): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        val cleanPin = pin.trim()
        if (cleanPin.length < 4) throw Exception("Enter the 4-digit PIN displayed on your Samsung TV.")

        // Step 0
        val step0 = Request.Builder()
            .url("http://$host:$pairingPort/ws/pairing?step=0&app_id=$APP_ID&device_id=$DEVICE_ID&type=1")
            .get().build()
        httpClient.newCall(step0).execute().close()

        // Step 1
        val hello = SamsungSmartCrypto.generateServerHello(USER_ID, cleanPin)
            ?: throw Exception("Failed to generate SmartView handshake.")
        val step1Body = """{"auth_Data":{"auth_type":"SPC","GeneratorServerHello":"${SamsungSmartCrypto.bytesToHexUpper(hello.serverHello)}"}}"""
        val step1Req = Request.Builder()
            .url("http://$host:$pairingPort/ws/pairing?step=1&app_id=$APP_ID&device_id=$DEVICE_ID")
            .post(step1Body.toRequestBody("application/json".toMediaType()))
            .build()
        val resp1 = httpClient.newCall(step1Req).execute().use { it.body?.string().orEmpty() }
        val (requestId, clientHelloHex) = parseStep1Response(resp1)
            ?: throw Exception("Unexpected pairing response from Samsung TV.")
        val parsed = SamsungSmartCrypto.parseClientHello(clientHelloHex, hello.aesKey, USER_ID)
            ?: throw Exception("Incorrect PIN — check the 4-digit PIN on your Samsung TV.")

        // Step 2
        val serverAck = SamsungSmartCrypto.generateServerAcknowledge(parsed.skPrime)
        val step2Body = """{"auth_Data":{"auth_type":"SPC","request_id":"$requestId","ServerAckMsg":"$serverAck"}}"""
        val step2Req = Request.Builder()
            .url("http://$host:$pairingPort/ws/pairing?step=2&app_id=$APP_ID&device_id=$DEVICE_ID")
            .post(step2Body.toRequestBody("application/json".toMediaType()))
            .build()
        val resp2 = httpClient.newCall(step2Req).execute().use { it.body?.string().orEmpty() }
        val (clientAckHex, sid) = parseStep2Response(resp2)
            ?: throw Exception("Failed to read session ID from Samsung TV.")
        if (!SamsungSmartCrypto.verifyClientAcknowledge(clientAckHex, parsed.skPrime)) {
            throw Exception("TV acknowledgement verification failed.")
        }

        closePinPage()
        sessionId = sid
        ctxKey = parsed.ctx
        sid to parsed.ctx
    }

    suspend fun closePinPage() = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("http://$host:$pairingPort/ws/apps/CloudPINPage/run")
                .delete()
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    suspend fun connect(sessionId: Int, ctxKey: ByteArray) = withContext(Dispatchers.IO) {
        disconnect()
        this@SamsungEncryptedClient.sessionId = sessionId
        this@SamsungEncryptedClient.ctxKey = ctxKey

        val ts = System.currentTimeMillis()
        val hsReq = Request.Builder().url("http://$host:$controlPort/socket.io/1/?t=$ts").get().build()
        val hsText = httpClient.newCall(hsReq).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Samsung Socket.IO handshake failed (HTTP ${resp.code})")
            resp.body?.string().orEmpty()
        }
        val socketToken = hsText.substringBefore(":").trim()
        if (socketToken.isEmpty()) throw Exception("Invalid Samsung Socket.IO session token")

        val ready = CompletableDeferred<Unit>()
        val socket = wsClient.newWebSocket(
            Request.Builder().url("ws://$host:$controlPort/socket.io/1/websocket/$socketToken").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("1::/com.samsung.companion")
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    when {
                        text.startsWith("1::/com.samsung.companion") -> {
                            isConnected = true
                            ready.complete(Unit)
                        }
                        text == "2::" -> webSocket.send("2::")
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    isConnected = false
                    ready.completeExceptionally(t)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    isConnected = false
                }
            },
        )
        ws = socket
        withTimeout(6_000) { ready.await() }
    }

    fun sendCommand(command: String) {
        val key = SamsungTvClient.mapCommandToKey(command) ?: return
        val sid = sessionId ?: throw Exception("Samsung H/J session not initialized")
        val ctx = ctxKey ?: throw Exception("Samsung H/J key not initialized")
        val socket = ws ?: throw Exception("Samsung H/J not connected")
        val frame = SamsungSmartCrypto.buildEncryptedCommandFrame(key, sid, ctx)
        if (!socket.send(frame)) throw Exception("Failed to send encrypted Samsung key")
    }

    fun disconnect() {
        isConnected = false
        runCatching { ws?.close(1000, "closed") }
        ws = null
    }

    companion object {
        private const val APP_ID = "12345"
        private const val DEVICE_ID = "7e509404-9d7c-46b4-8f6a-e2a9668ad184"
        private const val USER_ID = "654321"

        fun encodeStoredCredential(sessionId: Int, ctxKey: ByteArray): String =
            "hj3:$sessionId:${SamsungSmartCrypto.bytesToHexUpper(ctxKey)}"

        fun isEncryptedToken(token: String?): Boolean =
            token != null && (token.startsWith("hj3:") || token.startsWith("hj:"))

        fun decodeStoredCredential(token: String?): Pair<Int, ByteArray>? {
            if (token == null) return null
            val parts = token.split(":")
            if (parts.size != 3 || parts[0] != "hj3") return null
            val sid = parts[1].toIntOrNull() ?: return null
            val key = SamsungSmartCrypto.hexToBytes(parts[2])?.takeIf { it.size == 16 } ?: return null
            return sid to key
        }

        fun parseStep1Response(text: String): Pair<String, String>? {
            val m = Regex(
                """request_id[^0-9]*([0-9]+).*?GeneratorClientHello[^0-9a-fA-F]*([0-9a-fA-F]+)""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(text) ?: return null
            return m.groupValues[1] to m.groupValues[2]
        }

        fun parseStep2Response(text: String): Pair<String, Int>? {
            val m = Regex(
                """ClientAckMsg[^0-9a-fA-F]*([0-9a-fA-F]+).*?session_id[^0-9]*([0-9]+)""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(text) ?: return null
            val sid = m.groupValues[2].toIntOrNull() ?: return null
            return m.groupValues[1] to sid
        }
    }
}
