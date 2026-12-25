package com.americandigitalservices.danstvremote.protocol.samsung

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64

data class SamsungDeviceInfo(
    val id: String,
    val name: String,
    val modelName: String,
    val os: String,
    val wifiMac: String?,
    val tokenAuthSupport: Boolean,
    val isLegacyEncrypted: Boolean = false,
)

/**
 * Samsung Smart TV client for Tizen (2016+, WebSocket :8001/:8002) and legacy D/E/F (2011–2013, TCP :55000).
 */
class SamsungTvClient(
    val host: String,
    val port: Int = 8002,
) {
    private val wsClient = OkHttpLanClient.webSocketClient(connectTimeoutMs = 5_000)

    @Volatile
    private var ws: WebSocket? = null
    @Volatile
    var isConnected: Boolean = false
        private set

    suspend fun connect(token: String?, timeoutMs: Long = 25_000): String {
        disconnect()
        val scheme = if (port == 8002) "wss" else "ws"
        val appNameB64 = Base64.getEncoder().encodeToString("Dan's TV Remote".toByteArray(Charsets.UTF_8))
        val tokQuery = if (!token.isNullOrBlank()) "&token=$token" else ""
        val url = "$scheme://$host:$port/api/v2/channels/samsung.remote.control?name=$appNameB64$tokQuery"

        val connectedDeferred = CompletableDeferred<String>()
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (obj["event"]?.jsonPrimitive?.contentOrNull) {
                    "ms.channel.connect" -> {
                        val newToken = obj["data"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
                        isConnected = true
                        connectedDeferred.complete(newToken ?: token ?: "approved")
                    }
                    "ms.channel.unauthorized" -> {
                        connectedDeferred.completeExceptionally(Exception("Denied on Samsung TV — select Allow on the TV prompt."))
                    }
                    "ms.channel.timeOut" -> {
                        connectedDeferred.completeExceptionally(Exception("Timed out waiting for Allow on Samsung TV."))
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                connectedDeferred.completeExceptionally(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
            }
        }

        ws = wsClient.newWebSocket(Request.Builder().url(url).build(), listener)
        return try {
            withTimeout(timeoutMs) { connectedDeferred.await() }
        } catch (t: Throwable) {
            disconnect()
            val msg = t.message.orEmpty()
            val isExplicitAuthError = msg.contains("Denied", ignoreCase = true) || msg.contains("Timed out", ignoreCase = true)
            if (port == 8002 && !isExplicitAuthError) {
                // Fallback to unencrypted ws://:8001 for older Tizen TVs that reject TLS on 8002
                return connectOnPort(8001, token, timeoutMs)
            }
            throw t
        }
    }

    private suspend fun connectOnPort(targetPort: Int, token: String?, timeoutMs: Long): String {
        val scheme = if (targetPort == 8002) "wss" else "ws"
        val appNameB64 = Base64.getEncoder().encodeToString("Dan's TV Remote".toByteArray(Charsets.UTF_8))
        val tokQuery = if (!token.isNullOrBlank()) "&token=$token" else ""
        val url = "$scheme://$host:$targetPort/api/v2/channels/samsung.remote.control?name=$appNameB64$tokQuery"
        val connectedDeferred = CompletableDeferred<String>()
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (obj["event"]?.jsonPrimitive?.contentOrNull) {
                    "ms.channel.connect" -> {
                        val newToken = obj["data"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
                        isConnected = true
                        connectedDeferred.complete(newToken ?: token ?: "approved")
                    }
                    "ms.channel.unauthorized" -> {
                        connectedDeferred.completeExceptionally(Exception("Denied on Samsung TV — select Allow on the TV prompt."))
                    }
                    "ms.channel.timeOut" -> {
                        connectedDeferred.completeExceptionally(Exception("Timed out waiting for Allow on Samsung TV."))
                    }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                connectedDeferred.completeExceptionally(t)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
            }
        }
        ws = wsClient.newWebSocket(Request.Builder().url(url).build(), listener)
        return try {
            withTimeout(timeoutMs) { connectedDeferred.await() }
        } catch (t: Throwable) {
            disconnect()
            throw t
        }
    }

    fun sendCommand(command: String) {
        val key = mapCommandToKey(command) ?: return
        val socket = ws ?: throw Exception("Samsung TV not connected")
        if (!socket.send(makeKeyPayload(key))) {
            throw Exception("Failed to send key $key to Samsung TV")
        }
    }

    fun sendText(text: String) {
        val socket = ws ?: return
        val b64 = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        val payload = buildJsonObject {
            put("method", "ms.remote.control")
            put(
                "params",
                buildJsonObject {
                    put("Cmd", b64)
                    put("DataOfCmd", "base64")
                    put("TypeOfRemote", "SendInputString")
                },
            )
        }.toString()
        socket.send(payload)
    }

    fun launchApp(appId: String) {
        val socket = ws ?: throw Exception("Samsung TV not connected")
        val payload = buildJsonObject {
            put("method", "ms.channel.emit")
            put(
                "params",
                buildJsonObject {
                    put("event", "ed.apps.launch")
                    put("to", "host")
                    put(
                        "data",
                        buildJsonObject {
                            put("appId", appId)
                            put("action_type", "DEEP_LINK")
                        },
                    )
                },
            )
        }.toString()
        socket.send(payload)
    }

    fun disconnect() {
        isConnected = false
        runCatching { ws?.close(1000, "closed") }
        ws = null
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val curatedApps = listOf(
            TVApp("3201907018807", "Netflix"),
            TVApp("111299001912", "YouTube"),
            TVApp("3201807016597", "Apple TV"),
            TVApp("3201901017640", "Disney+"),
            TVApp("3201910019365", "Prime Video"),
            TVApp("3201601007625", "Hulu"),
            TVApp("3201606009684", "Spotify"),
            TVApp("3201512006963", "Plex"),
        )

        fun makeKeyPayload(key: String, cmd: String = "Click"): String = buildJsonObject {
            put("method", "ms.remote.control")
            put(
                "params",
                buildJsonObject {
                    put("Cmd", cmd)
                    put("DataOfCmd", key)
                    put("Option", "false")
                    put("TypeOfRemote", "SendRemoteKey")
                },
            )
        }.toString()

        fun mapCommandToKey(command: String): String? = when (command) {
            "up" -> "KEY_UP"
            "down" -> "KEY_DOWN"
            "left" -> "KEY_LEFT"
            "right" -> "KEY_RIGHT"
            "select" -> "KEY_ENTER"
            "menu" -> "KEY_RETURN"
            "home", "home_hold" -> "KEY_HOME"
            "play_pause", "play" -> "KEY_PLAY"
            "pause" -> "KEY_PAUSE"
            "skip_forward" -> "KEY_FF"
            "skip_backward", "rewind" -> "KEY_REWIND"
            "volume_up" -> "KEY_VOLUP"
            "volume_down" -> "KEY_VOLDOWN"
            "mute" -> "KEY_MUTE"
            "turn_off", "turn_on" -> "KEY_POWER"
            "input_source" -> "KEY_SOURCE"
            "channel_up" -> "KEY_CHUP"
            "channel_down" -> "KEY_CHDOWN"
            "channel_prev" -> "KEY_PRECH"
            "guide" -> "KEY_GUIDE"
            "info" -> "KEY_INFO"
            "settings_menu" -> "KEY_MENU"
            "tools" -> "KEY_TOOLS"
            "search" -> "KEY_SEARCH"
            "aspect_ratio" -> "KEY_PICTURE_SIZE"
            "sleep_timer" -> "KEY_SLEEP"
            "tv_tuner" -> "KEY_TV"
            "num_dash" -> "KEY_MINUS"
            "stop" -> "KEY_STOP"
            "captions" -> "KEY_CAPTION"
            "exit" -> "KEY_EXIT"
            "hdmi1" -> "KEY_HDMI1"
            "hdmi2" -> "KEY_HDMI2"
            "hdmi3" -> "KEY_HDMI3"
            "hdmi4" -> "KEY_HDMI4"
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

        suspend fun probeDeviceInfo(host: String, port: Int = 8001, timeoutMs: Long = 1_500): SamsungDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$port/api/v2/").get().build()
                    val parsed = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string() ?: return@use null
                        parseDeviceInfoJson(body)
                    } ?: return@withContext null

                    if (!parsed.isLegacyEncrypted && !parsed.tokenAuthSupport && !parsed.os.contains("Tizen", ignoreCase = true)) {
                        val sioReq = Request.Builder().url("http://$host:8000/socket.io/1/?t=${System.currentTimeMillis()}").get().build()
                        val hasSio = runCatching {
                            client.newCall(sioReq).execute().use { r ->
                                r.isSuccessful && (r.body?.string()?.contains(":") == true)
                            }
                        }.getOrDefault(false)
                        if (hasSio) {
                            return@withContext parsed.copy(os = "Orsay (SmartView)", isLegacyEncrypted = true)
                        }
                    }
                    parsed
                }.getOrNull()
            }

        fun parseDeviceInfoJson(raw: String): SamsungDeviceInfo? = runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val dev: JsonObject? = root["device"]?.jsonObject
            val type = dev?.get("type")?.jsonPrimitive?.contentOrNull
                ?: root["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (!type.contains("Samsung", ignoreCase = true)) return null

            val id = dev?.get("id")?.jsonPrimitive?.contentOrNull
                ?: root["id"]?.jsonPrimitive?.contentOrNull
                ?: return null
            val name = dev?.get("name")?.jsonPrimitive?.contentOrNull
                ?: root["name"]?.jsonPrimitive?.contentOrNull
                ?: "Samsung TV"
            val model = dev?.get("modelName")?.jsonPrimitive?.contentOrNull ?: "Samsung Smart TV"
            val os = dev?.get("OS")?.jsonPrimitive?.contentOrNull
            val tokenAuth = dev?.get("TokenAuthSupport")?.jsonPrimitive?.contentOrNull.equals("true", ignoreCase = true)
            val isLegacyHJ = os == null && !tokenAuth &&
                (dev?.get("msfVersion") != null || root["version"] != null)
            val wifiMac = dev?.get("wifiMac")?.jsonPrimitive?.contentOrNull
                ?: extractMacFromUuid(id)

            SamsungDeviceInfo(
                id = id,
                name = name,
                modelName = model,
                os = os ?: if (isLegacyHJ) "Orsay (SmartView)" else "Tizen",
                wifiMac = wifiMac,
                tokenAuthSupport = tokenAuth,
                isLegacyEncrypted = isLegacyHJ,
            )
        }.getOrNull()

        private fun extractMacFromUuid(id: String): String? {
            val tail = id.substringAfterLast('-')
            if (tail.length != 12 || !tail.all { it.digitToIntOrNull(16) != null }) return null
            return tail.lowercase().chunked(2).joinToString(":")
        }
    }
}

/** 2011–2013 Samsung D/E/F-series binary TCP client on port 55000. */
class SamsungLegacyClient(val host: String, val port: Int = 55000) {
    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val key = SamsungTvClient.mapCommandToKey(command) ?: return@withContext
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 3_000)
            sock.soTimeout = 3_000
            val out = sock.getOutputStream()
            out.write(buildAuthPacket())
            out.write(buildKeyPacket(key))
            out.flush()
        }
    }

    companion object {
        private const val APP_STRING = "iphone.iapp.samsung"

        fun buildAuthPacket(clientIp: String = "127.0.0.1", clientName: String = "Dan's TV Remote"): ByteArray {
            val payload = ByteArrayOutputStream().apply {
                write(0x64); write(0x00)
                writeLenB64(clientIp)
                writeLenB64("00:00:00:00:00:00")
                writeLenB64(clientName)
            }.toByteArray()
            return wrapFrame(payload)
        }

        fun buildKeyPacket(key: String): ByteArray {
            val payload = ByteArrayOutputStream().apply {
                write(0x00); write(0x00); write(0x00)
                writeLenB64(key)
            }.toByteArray()
            return wrapFrame(payload)
        }

        private fun wrapFrame(payload: ByteArray): ByteArray {
            val appBytes = APP_STRING.toByteArray(Charsets.UTF_8)
            return ByteArrayOutputStream().apply {
                write(0x00)
                write(appBytes.size and 0xFF); write((appBytes.size shr 8) and 0xFF)
                write(appBytes)
                write(payload.size and 0xFF); write((payload.size shr 8) and 0xFF)
                write(payload)
            }.toByteArray()
        }

        private fun ByteArrayOutputStream.writeLenB64(str: String) {
            val b64 = Base64.getEncoder().encode(str.toByteArray(Charsets.UTF_8))
            write(b64.size and 0xFF); write((b64.size shr 8) and 0xFF)
            write(b64)
        }
    }
}
