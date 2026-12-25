package com.americandigitalservices.danstvremote.protocol.lg

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class LgDeviceInfo(
    val id: String,
    val name: String,
    val modelName: String,
    val os: String,
    val port: Int,
    val macAddress: String? = null,
)

/** LG webOS SSAP WebSocket client (2014+, ports 3001 WSS / 3000 WS). */
class LgTvClient(
    val host: String,
    val port: Int = 3001,
) {
    private val wsClient = OkHttpLanClient.webSocketClient(connectTimeoutMs = 5_000)
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

    @Volatile
    private var ws: WebSocket? = null
    @Volatile
    private var pointerWs: WebSocket? = null
    @Volatile
    var isConnected: Boolean = false
        private set

    suspend fun connect(clientKey: String?, timeoutMs: Long = 25_000): String {
        disconnect()
        val scheme = if (port == 3001) "wss" else "ws"
        val regDeferred = CompletableDeferred<String>()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(buildRegisterPayload(clientKey))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val type = obj["type"]?.jsonPrimitive?.contentOrNull
                val id = obj["id"]?.jsonPrimitive?.contentOrNull
                if (type == "registered") {
                    val key = obj["payload"]?.jsonObject?.get("client-key")?.jsonPrimitive?.contentOrNull
                    isConnected = true
                    regDeferred.complete(key ?: clientKey ?: "accepted")
                } else if (type == "error" && id == "register_0") {
                    val msg = obj["error"]?.jsonPrimitive?.contentOrNull ?: "Rejected on LG TV"
                    regDeferred.completeExceptionally(Exception(msg))
                } else if (id != null) {
                    pending.remove(id)?.complete(text)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                regDeferred.completeExceptionally(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
            }
        }

        ws = wsClient.newWebSocket(Request.Builder().url("$scheme://$host:$port").build(), listener)
        return try {
            withTimeout(timeoutMs) { regDeferred.await() }
        } catch (t: Throwable) {
            disconnect()
            throw t
        }
    }

    suspend fun sendCommand(command: String) {
        when (command) {
            "volume_up" -> sendSsap("ssap://audio/volumeUp")
            "volume_down" -> sendSsap("ssap://audio/volumeDown")
            "mute" -> sendSsap("ssap://audio/setMute", buildJsonObject { put("mute", true) })
            "turn_off" -> sendSsap("ssap://system/turnOff")
            "play_pause", "play" -> sendSsap("ssap://media.controls/play")
            "pause" -> sendSsap("ssap://media.controls/pause")
            "skip_forward" -> sendSsap("ssap://media.controls/fastForward")
            "skip_backward", "rewind" -> sendSsap("ssap://media.controls/rewind")
            "channel_up" -> sendSsap("ssap://tv/channelUp")
            "channel_down" -> sendSsap("ssap://tv/channelDown")
            else -> {
                val btn = mapCommandToPointerButton(command) ?: return
                sendPointerButton(btn)
            }
        }
    }

    suspend fun sendText(text: String) {
        sendSsap(
            "ssap://com.webos.service.ime/insertText",
            buildJsonObject {
                put("text", text)
                put("replace", 0)
            },
        )
    }

    suspend fun sendBackspace() {
        sendSsap("ssap://com.webos.service.ime/deleteCharacters", buildJsonObject { put("count", 1) })
    }

    suspend fun launchApp(appId: String) {
        sendSsap("ssap://system.launcher/launch", buildJsonObject { put("id", appId) })
    }

    suspend fun fetchApps(): List<TVApp> {
        val raw = runCatching { sendSsap("ssap://com.webos.applicationManager/listLaunchPoints") }.getOrNull()
            ?: return emptyList()
        return parseLaunchPointsJson(raw)
    }

    private suspend fun sendSsap(
        uri: String,
        payload: kotlinx.serialization.json.JsonObject? = null,
    ): String {
        val socket = ws ?: throw Exception("LG TV not connected")
        val id = "cmd_${nextId.getAndIncrement()}"
        val deferred = CompletableDeferred<String>()
        pending[id] = deferred

        val frame = buildJsonObject {
            put("id", id)
            put("type", "request")
            put("uri", uri)
            if (payload != null) put("payload", payload)
        }.toString()
        if (!socket.send(frame)) {
            pending.remove(id)
            throw Exception("Failed to send SSAP command")
        }
        return try {
            withTimeout(4_000) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun sendPointerButton(button: String) {
        val ptr = ensurePointerSocket()
        ptr.send("type:button\nname:$button\n\n")
    }

    private suspend fun ensurePointerSocket(): WebSocket {
        pointerWs?.let { return it }
        val raw = sendSsap("ssap://com.webos.service.networkinput/getPointerInputSocket")
        val socketPath = runCatching {
            json.parseToJsonElement(raw).jsonObject["payload"]?.jsonObject?.get("socketPath")?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: throw Exception("LG TV did not return pointer input socket")

        val openDeferred = CompletableDeferred<WebSocket>()
        val pws = wsClient.newWebSocket(
            Request.Builder().url(socketPath).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    openDeferred.complete(webSocket)
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    pointerWs = null
                    openDeferred.completeExceptionally(t)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    pointerWs = null
                }
            },
        )
        pointerWs = pws
        return withTimeout(4_000) { openDeferred.await() }
    }

    fun disconnect() {
        isConnected = false
        runCatching { pointerWs?.close(1000, "closed") }
        runCatching { ws?.close(1000, "closed") }
        pointerWs = null
        ws = null
        pending.clear()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun buildRegisterPayload(clientKey: String?): String = buildJsonObject {
            put("id", "register_0")
            put("type", "register")
            put(
                "payload",
                buildJsonObject {
                    put("pairingType", "PROMPT")
                    if (!clientKey.isNullOrBlank() && clientKey != "accepted") {
                        put("client-key", clientKey)
                    }
                    put(
                        "manifest",
                        buildJsonObject {
                            put("manifestVersion", 1)
                            put("appVersion", "1.0")
                            put(
                                "permissions",
                                buildJsonArray {
                                    listOf(
                                        "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE",
                                        "TEST_OPEN", "TEST_PROTECTED", "CONTROL_AUDIO",
                                        "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
                                        "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK",
                                        "CONTROL_INPUT_TV", "CONTROL_POWER", "READ_APP_STATUS",
                                        "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST",
                                        "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST",
                                        "WRITE_NOTIFICATION_TOAST", "READ_INSTALLED_APPS",
                                        "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
                                    ).forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                                },
                            )
                        },
                    )
                },
            )
        }.toString()

        fun mapCommandToPointerButton(command: String): String? = when (command) {
            "up" -> "UP"
            "down" -> "DOWN"
            "left" -> "LEFT"
            "right" -> "RIGHT"
            "select" -> "ENTER"
            "menu" -> "BACK"
            "home", "home_hold" -> "HOME"
            "exit" -> "EXIT"
            "info" -> "INFO"
            "guide" -> "GUIDE"
            "settings_menu" -> "MENU"
            "input_source" -> "EXTERNAL_INPUT"
            "captions" -> "CC"
            "search" -> "SEARCH"
            "aspect_ratio" -> "ASPECT_RATIO"
            "channel_prev" -> "BACK"
            "num_dash" -> "DASH"
            "color_red" -> "RED"
            "color_green" -> "GREEN"
            "color_yellow" -> "YELLOW"
            "color_blue" -> "BLUE"
            "num_0" -> "0"
            "num_1" -> "1"
            "num_2" -> "2"
            "num_3" -> "3"
            "num_4" -> "4"
            "num_5" -> "5"
            "num_6" -> "6"
            "num_7" -> "7"
            "num_8" -> "8"
            "num_9" -> "9"
            else -> null
        }

        fun parseSsdpDescriptionXml(xml: String, host: String): LgDeviceInfo? {
            val isLg = xml.contains("LG Electronics", ignoreCase = true) ||
                xml.contains("webOS", ignoreCase = true) ||
                xml.contains("LGE", ignoreCase = true)
            if (!isLg) return null
            fun tag(name: String) =
                Regex("<$name>([^<]+)</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
            return LgDeviceInfo(
                id = tag("UDN") ?: "lg-$host",
                name = tag("friendlyName") ?: "LG webOS TV",
                modelName = tag("modelName") ?: "LG Smart TV",
                os = if (xml.contains("webOS", ignoreCase = true)) "webOS" else "LG TV",
                port = 3001,
            )
        }

        fun parseLaunchPointsJson(raw: String): List<TVApp> = runCatching {
            val points: JsonArray = json.parseToJsonElement(raw).jsonObject["payload"]
                ?.jsonObject?.get("launchPoints")?.jsonArray ?: return emptyList()
            points.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val icon = obj["icon"]?.jsonPrimitive?.contentOrNull
                TVApp(id = id, name = title, iconUrl = icon)
            }.sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())

        suspend fun probeWebOSHandshake(host: String, port: Int, timeoutMs: Long = 1_000): Boolean =
            withContext(Dispatchers.IO) {
                runCatching {
                    val scheme = if (port == 3001) "wss" else "ws"
                    val client = OkHttpLanClient.probeClient(timeoutMs)
                    val ok = CompletableDeferred<Boolean>()
                    val socket = client.newWebSocket(
                        Request.Builder().url("$scheme://$host:$port").build(),
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                ok.complete(true)
                                webSocket.close(1000, "probe")
                            }
                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                ok.complete(false)
                            }
                        },
                    )
                    try {
                        withTimeout(timeoutMs) { ok.await() }
                    } finally {
                        socket.cancel()
                    }
                }.getOrDefault(false)
            }
    }
}
