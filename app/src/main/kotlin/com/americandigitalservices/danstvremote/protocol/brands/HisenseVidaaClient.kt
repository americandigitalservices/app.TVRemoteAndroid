package com.americandigitalservices.danstvremote.protocol.brands

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.LocalLanTrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket

data class HisenseDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val port: Int = 36669,
)

/** Minimal pure-Kotlin MQTT 3.1.1 packet codec for Hisense VIDAA OS (:36669). */
object MqttPacketCodec {
    fun encodeRemainingLength(length: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var v = length.coerceAtLeast(0)
        do {
            var digit = v % 128
            v /= 128
            if (v > 0) digit = digit or 0x80
            out.write(digit)
        } while (v > 0)
        return out.toByteArray()
    }

    fun decodeRemainingLength(data: ByteArray, offset: Int = 1): Pair<Int, Int>? {
        var mult = 1
        var value = 0
        var idx = offset
        while (idx < data.size && (idx - offset) < 4) {
            val b = data[idx++].toInt() and 0xFF
            value += (b and 0x7F) * mult
            if ((b and 0x80) == 0) return value to (idx - offset)
            mult *= 128
        }
        return null
    }

    private fun encodeUtf8(str: String): ByteArray {
        val b = str.toByteArray(Charsets.UTF_8)
        val len = b.size.coerceAtMost(0xFFFF)
        return byteArrayOf(((len ushr 8) and 0xFF).toByte(), (len and 0xFF).toByte()) + b.copyOf(len)
    }

    fun buildConnect(clientId: String, username: String, password: String, keepAlive: Int = 60): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write(encodeUtf8("MQTT"))
            write(0x04) // MQTT 3.1.1
            write(0xC2) // Username + Password + CleanSession
            write((keepAlive ushr 8) and 0xFF)
            write(keepAlive and 0xFF)
            write(encodeUtf8(clientId))
            write(encodeUtf8(username))
            write(encodeUtf8(password))
        }.toByteArray()
        return byteArrayOf(0x10) + encodeRemainingLength(body.size) + body
    }

    fun buildSubscribe(packetId: Int, topicFilter: String): ByteArray {
        val body = ByteArrayOutputStream().apply {
            write((packetId ushr 8) and 0xFF)
            write(packetId and 0xFF)
            write(encodeUtf8(topicFilter))
            write(0x00)
        }.toByteArray()
        return byteArrayOf(0x82.toByte()) + encodeRemainingLength(body.size) + body
    }

    fun buildPublish(topic: String, payload: String): ByteArray {
        val body = encodeUtf8(topic) + payload.toByteArray(Charsets.UTF_8)
        return byteArrayOf(0x30) + encodeRemainingLength(body.size) + body
    }

    fun buildPingReq(): ByteArray = byteArrayOf(0xC0.toByte(), 0x00)
    fun buildDisconnect(): ByteArray = byteArrayOf(0xE0.toByte(), 0x00)

    fun parseConnAck(data: ByteArray): Int? {
        if (data.size < 4 || data[0] != 0x20.toByte() || data[1] != 0x02.toByte()) return null
        return data[3].toInt() and 0xFF
    }

    fun parsePublish(data: ByteArray): Pair<String, String>? {
        if (data.size < 4 || (data[0].toInt() and 0xF0) != 0x30) return null
        val (remLen, lenBytes) = decodeRemainingLength(data, 1) ?: return null
        val start = 1 + lenBytes
        if (data.size < start + remLen || remLen < 2) return null
        val topicLen = ((data[start].toInt() and 0xFF) shl 8) or (data[start + 1].toInt() and 0xFF)
        val topicStart = start + 2
        if (topicStart + topicLen > start + remLen) return null
        val topic = String(data, topicStart, topicLen, Charsets.UTF_8)
        val qos = (data[0].toInt() and 0x06) ushr 1
        val payloadStart = topicStart + topicLen + if (qos > 0) 2 else 0
        if (payloadStart > start + remLen) return null
        val payload = String(data, payloadStart, start + remLen - payloadStart, Charsets.UTF_8)
        return topic to payload
    }
}

/** Hisense VIDAA OS MQTTS (:36669) client with 4-digit PIN pairing, commands, and app launching. */
class HisenseVidaaClient(
    val host: String,
    val port: Int = 36669,
    val clientId: String = "RemoteApp_android01",
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendLock = Any()
    private var socket: Socket? = null
    private var out: OutputStream? = null
    private var keepAliveJob: Job? = null
    private var packetId = 1

    @Volatile var isConnected: Boolean = false
        private set

    suspend fun connect(timeoutMs: Int = 5_000) = withContext(Dispatchers.IO) {
        if (!LocalLanTrustManager.isPrivateLanHost(host)) throw Exception("Hisense VIDAA requires a local LAN host")
        disconnect()
        for (tls in listOf(true, false)) {
            val ok = runCatching {
                openMqttSocket(tls, timeoutMs)
                true
            }.getOrDefault(false)
            if (ok) {
                isConnected = true
                runCatching {
                    sendRaw(MqttPacketCodec.buildSubscribe(packetId++, "/remoteapp/mobile/$clientId/#"))
                }
                startKeepAlive()
                return@withContext
            }
            disconnect()
        }
        throw Exception("Could not connect to Hisense VIDAA TV at $host:$port")
    }

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        if (!isConnected) connect()
        sendRaw(MqttPacketCodec.buildPublish("/remoteapp/tv/ui_service/$clientId/actions/gettvstate", ""))
    }

    suspend fun finishPairing(pin: String): String = withContext(Dispatchers.IO) {
        val cleaned = pin.trim()
        if (cleaned.isEmpty()) throw Exception("Enter the 4-digit PIN displayed on your Hisense TV.")
        if (!isConnected) connect()
        sendRaw(
            MqttPacketCodec.buildPublish(
                "/remoteapp/tv/ui_service/$clientId/actions/authenticationcode",
                """{"authNum":"$cleaned"}""",
            )
        )
        clientId
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val key = mapCommandToKey(command) ?: return@withContext
        if (!isConnected) connect()
        sendRaw(MqttPacketCodec.buildPublish("/remoteapp/tv/remote_service/$clientId/actions/sendkey", key))
    }

    suspend fun launchApp(appId: String) = withContext(Dispatchers.IO) {
        if (!isConnected) connect()
        sendRaw(
            MqttPacketCodec.buildPublish(
                "/remoteapp/tv/ui_service/$clientId/actions/launchapp",
                """{"appId":"$appId","name":"$appId","url":"$appId"}""",
            )
        )
    }

    fun disconnect() {
        isConnected = false
        keepAliveJob?.cancel(); keepAliveJob = null
        runCatching { out?.write(MqttPacketCodec.buildDisconnect()); out?.flush() }
        runCatching { socket?.close() }
        socket = null
        out = null
    }

    private fun openMqttSocket(useTls: Boolean, timeoutMs: Int) {
        val sock: Socket = if (useTls) {
            val (sslFactory, _) = LocalLanTrustManager.createLanSocketFactoryAndTrustManager()
            (sslFactory.createSocket() as SSLSocket).apply {
                connect(InetSocketAddress(host, port), timeoutMs)
                soTimeout = timeoutMs
                startHandshake()
            }
        } else {
            Socket().apply {
                connect(InetSocketAddress(host, port), timeoutMs)
                soTimeout = timeoutMs
            }
        }
        val output = sock.getOutputStream()
        val input = sock.getInputStream()
        output.write(MqttPacketCodec.buildConnect(clientId, DEFAULT_USER, DEFAULT_PASS, keepAlive = 60))
        output.flush()

        val resp = ByteArray(16)
        val n = input.read(resp)
        if (n < 4 || MqttPacketCodec.parseConnAck(resp.copyOf(n)) != 0) {
            sock.close()
            throw Exception("Hisense MQTT broker rejected connection")
        }
        socket = sock
        out = output
    }

    private fun sendRaw(packet: ByteArray) {
        synchronized(sendLock) {
            val output = out ?: throw Exception("Hisense TV not connected")
            output.write(packet)
            output.flush()
        }
    }

    private fun startKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive && isConnected) {
                delay(45_000)
                runCatching { sendRaw(MqttPacketCodec.buildPingReq()) }
            }
        }
    }

    companion object {
        private const val DEFAULT_USER = "hisenseservice"
        private const val DEFAULT_PASS = "multimqttservice"

        val curatedApps = listOf(
            TVApp(id = "netflix", name = "Netflix"),
            TVApp(id = "youtube", name = "YouTube"),
            TVApp(id = "amazon", name = "Prime Video"),
            TVApp(id = "disneyplus", name = "Disney+"),
            TVApp(id = "appletv", name = "Apple TV"),
            TVApp(id = "plex", name = "Plex"),
        )

        fun mapCommandToKey(command: String): String? = when (command) {
            "up" -> "KEY_UP"
            "down" -> "KEY_DOWN"
            "left" -> "KEY_LEFT"
            "right" -> "KEY_RIGHT"
            "select" -> "KEY_OK"
            "menu" -> "KEY_RETURNS"
            "home" -> "KEY_HOME"
            "home_hold", "settings_menu" -> "KEY_MENU"
            "exit" -> "KEY_EXIT"
            "volume_up" -> "KEY_VOLUMEUP"
            "volume_down" -> "KEY_VOLUMEDOWN"
            "mute" -> "KEY_MUTE"
            "turn_off", "turn_on" -> "KEY_POWER"
            "play", "play_pause" -> "KEY_PLAY"
            "pause" -> "KEY_PAUSE"
            "stop" -> "KEY_STOP"
            "skip_backward" -> "KEY_BACKS"
            "skip_forward" -> "KEY_FORWARDS"
            "channel_up" -> "KEY_CHANNELUP"
            "channel_down" -> "KEY_CHANNELDOWN"
            "channel_prev" -> "KEY_LAST"
            "input_source" -> "KEY_SOURCE"
            "guide" -> "KEY_EPG"
            "info" -> "KEY_INFO"
            "captions" -> "KEY_SUBTITLE"
            "color_red" -> "KEY_RED"
            "color_green" -> "KEY_GREEN"
            "color_yellow" -> "KEY_YELLOW"
            "color_blue" -> "KEY_BLUE"
            "num_0" -> "KEY_0"
            "num_1" -> "KEY_1"
            "num_2" -> "KEY_2"
            "num_3" -> "KEY_3"
            "num_4" -> "KEY_4"
            "num_5" -> "KEY_5"
            "num_6" -> "KEY_6"
            "num_7" -> "KEY_7"
            "num_8" -> "KEY_8"
            "num_9" -> "KEY_9"
            else -> null
        }

        fun parseSsdpDescriptionXml(xml: String, host: String): HisenseDeviceInfo? {
            if (!xml.contains("Hisense", ignoreCase = true) && !xml.contains("VIDAA", ignoreCase = true)) return null
            fun tag(n: String) = Regex("<$n>([^<]+)</$n>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
            return HisenseDeviceInfo(
                id = tag("UDN") ?: "hisense-$host",
                name = tag("friendlyName") ?: "Hisense VIDAA TV",
                model = tag("modelName") ?: "Hisense VIDAA",
            )
        }

        suspend fun probeMqtt(host: String, port: Int = 36669, timeoutMs: Int = 1_400): HisenseDeviceInfo? =
            withContext(Dispatchers.IO) {
                if (!LocalLanTrustManager.isPrivateLanHost(host)) return@withContext null
                val probeClient = HisenseVidaaClient(host, port, "DansTVProbe_${System.currentTimeMillis() % 9999}")
                val ok = runCatching {
                    probeClient.connect(timeoutMs)
                    true
                }.getOrDefault(false)
                probeClient.disconnect()
                if (ok) HisenseDeviceInfo("hisense-$host", "Hisense VIDAA TV ($host)", "Hisense VIDAA", port) else null
            }
    }
}
