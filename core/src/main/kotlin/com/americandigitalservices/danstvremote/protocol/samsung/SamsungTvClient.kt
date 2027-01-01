package com.americandigitalservices.danstvremote.protocol.samsung

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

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
    private val httpClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 2_500, readTimeoutMs = 3_000)
    private val appTypeById = ConcurrentHashMap<String, Int>()

    @Volatile
    private var ws: WebSocket? = null
    @Volatile
    private var pendingAppsDeferred: CompletableDeferred<List<TVApp>>? = null
    @Volatile
    var isConnected: Boolean = false
        private set

    private fun handleSocketMessage(text: String, connectedDeferred: CompletableDeferred<String>, fallbackToken: String?) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        when (obj["event"]?.jsonPrimitive?.contentOrNull) {
            "ms.channel.connect" -> {
                val newToken = obj["data"]?.jsonObject?.get("token")?.jsonPrimitive?.contentOrNull
                isConnected = true
                if (!connectedDeferred.isCompleted) {
                    connectedDeferred.complete(newToken ?: fallbackToken ?: "approved")
                }
            }
            "ms.channel.unauthorized" -> {
                if (!connectedDeferred.isCompleted) {
                    connectedDeferred.completeExceptionally(Exception("Denied on Samsung TV — select Allow on the TV prompt."))
                }
            }
            "ms.channel.timeOut" -> {
                if (!connectedDeferred.isCompleted) {
                    connectedDeferred.completeExceptionally(Exception("Timed out waiting for Allow on Samsung TV."))
                }
            }
            "ed.installedApp.get" -> {
                val parsed = parseInstalledApps(obj)
                parsed.appTypes.forEach { (id, appType) -> appTypeById[id] = appType }
                pendingAppsDeferred?.complete(parsed.apps)
                pendingAppsDeferred = null
            }
        }
    }

    suspend fun connect(token: String?, timeoutMs: Long = 25_000): String {
        disconnect()
        val scheme = if (port == 8002) "wss" else "ws"
        val appNameB64 = Base64.getEncoder().encodeToString("Dan's TV Remote".toByteArray(Charsets.UTF_8))
        val tokQuery = if (!token.isNullOrBlank()) "&token=$token" else ""
        val url = "$scheme://$host:$port/api/v2/channels/samsung.remote.control?name=$appNameB64$tokQuery"

        val connectedDeferred = CompletableDeferred<String>()
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                handleSocketMessage(text, connectedDeferred, token)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                pendingAppsDeferred?.complete(emptyList())
                pendingAppsDeferred = null
                if (!connectedDeferred.isCompleted) connectedDeferred.completeExceptionally(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                pendingAppsDeferred?.complete(emptyList())
                pendingAppsDeferred = null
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
                handleSocketMessage(text, connectedDeferred, token)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                pendingAppsDeferred?.complete(emptyList())
                pendingAppsDeferred = null
                if (!connectedDeferred.isCompleted) connectedDeferred.completeExceptionally(t)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                pendingAppsDeferred?.complete(emptyList())
                pendingAppsDeferred = null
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

    /**
     * Fetches installed apps from the Samsung Tizen TV:
     * 1. WebSocket `ed.installedApp.get` (returns exact TV app IDs + `app_type` on most Tizen TVs)
     * 2. REST `GET :8001/api/v2/applications/<id>` probe across curated apps + known alternate IDs
     *    (handles 2020+ models like TU690T where `ed.installedApp.get` may be restricted or empty)
     * 3. Curated fallback list
     */
    suspend fun fetchApps(): List<TVApp> = withContext(Dispatchers.IO) {
        val socket = ws
        if (socket != null && isConnected) {
            val deferred = CompletableDeferred<List<TVApp>>()
            pendingAppsDeferred = deferred
            val reqPayload = buildJsonObject {
                put("method", "ms.channel.emit")
                put(
                    "params",
                    buildJsonObject {
                        put("event", "ed.installedApp.get")
                        put("to", "host")
                    },
                )
            }.toString()
            if (socket.send(reqPayload)) {
                val live = withTimeoutOrNull(2_500) { deferred.await() }.orEmpty()
                if (live.isNotEmpty()) return@withContext live
            }
            pendingAppsDeferred = null
        }

        // Probe curated apps + alternate Tizen IDs via REST GET :8001/api/v2/applications/<id>
        val verified = probeInstalledCuratedApps()
        if (verified.isNotEmpty()) verified else curatedApps
    }

    private suspend fun probeInstalledCuratedApps(): List<TVApp> = coroutineScope {
        curatedApps.map { app ->
            async(Dispatchers.IO) {
                for (candidateId in candidateAppIds(app.id)) {
                    if (isAppInstalledViaRest(candidateId)) {
                        return@async app.copy(id = candidateId)
                    }
                }
                null
            }
        }.awaitAll().filterNotNull()
    }

    private fun isAppInstalledViaRest(appId: String): Boolean {
        for (url in listOf("http://$host:8001/api/v2/applications/$appId", "https://$host:8002/api/v2/applications/$appId")) {
            val ok = runCatching {
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp -> resp.code in 200..299 }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun launchViaRest(appId: String): Boolean {
        val emptyBody = ByteArray(0).toRequestBody(null)
        for (url in listOf("http://$host:8001/api/v2/applications/$appId", "https://$host:8002/api/v2/applications/$appId")) {
            val ok = runCatching {
                val req = Request.Builder().url(url).post(emptyBody).build()
                httpClient.newCall(req).execute().use { resp -> resp.code in 200..299 }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /**
     * Launches an app reliably on 2016–2026 Samsung Tizen TVs (including TU690T/TU7000/AU8000):
     * 1. REST `POST :8001/api/v2/applications/<id>` (and `:8002` HTTPS fallback) across primary + alternate IDs
     * 2. WebSocket `ed.apps.launch` using the TV-reported `app_type` (`2` → `DEEP_LINK`, `4` → `NATIVE_LAUNCH`),
     *    or trying both `DEEP_LINK` and `NATIVE_LAUNCH` when `app_type` is unknown.
     */
    suspend fun launchApp(appId: String) = withContext(Dispatchers.IO) {
        val candidates = candidateAppIds(appId)

        // Primary: SmartView REST POST (returns true 2xx on launch, ignores DEEP_LINK vs NATIVE_LAUNCH)
        for (candidate in candidates) {
            if (launchViaRest(candidate)) return@withContext
        }

        // Fallback: WebSocket ed.apps.launch
        val socket = ws ?: throw Exception("Samsung TV not connected")
        if (!isConnected) throw Exception("Samsung TV connection lost — reconnect and retry")

        val knownType = appTypeById[appId]
        if (knownType != null) {
            val actionType = actionTypeForApp(knownType)
            if (!socket.send(makeLaunchPayload(appId, actionType))) {
                throw Exception("Failed to send launch command to Samsung TV")
            }
        } else {
            // Unknown app_type (e.g. from curated list on a TV that blocked REST POST):
            // send both DEEP_LINK and NATIVE_LAUNCH across primary ID so Tizen accepts the matching type.
            var sentAny = false
            for (actionType in listOf("DEEP_LINK", "NATIVE_LAUNCH")) {
                if (socket.send(makeLaunchPayload(appId, actionType))) {
                    sentAny = true
                }
                delay(120)
            }
            if (!sentAny) {
                throw Exception("Failed to send launch command to Samsung TV")
            }
        }
    }

    fun disconnect() {
        isConnected = false
        pendingAppsDeferred?.complete(emptyList())
        pendingAppsDeferred = null
        runCatching { ws?.close(1000, "closed") }
        ws = null
    }

    data class InstalledAppsParseResult(
        val apps: List<TVApp>,
        val appTypes: Map<String, Int>,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val curatedApps = listOf(
            TVApp("111299001912", "YouTube"),
            TVApp("3201907018807", "Netflix"),
            TVApp("3201910019365", "Prime Video"),
            TVApp("3201901017640", "Disney+"),
            TVApp("3201807016597", "Apple TV"),
            TVApp("3201601007625", "Hulu"),
            TVApp("3202301029760", "Max"),
            TVApp("3201606009684", "Spotify"),
            TVApp("3201908019041", "Peacock"),
            TVApp("3201710014981", "Paramount+"),
            TVApp("3201512006963", "Plex"),
            TVApp("3201611010983", "YouTube TV"),
        )

        /** Known alternate Samsung Tizen app IDs across 2016–2026 models & regional firmwares (e.g. TU690T). */
        private val alternateAppIdsMap: Map<String, List<String>> = mapOf(
            "3201907018807" to listOf("11101200001", "org.tizen.netflix-app"),
            "11101200001" to listOf("3201907018807", "org.tizen.netflix-app"),
            "111299001912" to listOf("9Ur5IzDKqV.TizenYouTube"),
            "9Ur5IzDKqV.TizenYouTube" to listOf("111299001912"),
            "3201910019365" to listOf("3201512006785"),
            "3201512006785" to listOf("3201910019365"),
            "3202301029760" to listOf("3201601007230"),
            "3201601007230" to listOf("3202301029760"),
            "3201901017640" to listOf("MCmYXNxgcu.DisneyPlus"),
            "3201807016597" to listOf("org.tizen.appletv"),
        )

        fun candidateAppIds(appId: String): List<String> = buildList {
            add(appId)
            alternateAppIdsMap[appId]?.forEach { alt ->
                if (alt !in this) add(alt)
            }
        }

        fun actionTypeForApp(appType: Int?): String = when (appType) {
            2 -> "DEEP_LINK"
            4 -> "NATIVE_LAUNCH"
            else -> "DEEP_LINK"
        }

        fun makeLaunchPayload(appId: String, actionType: String = "DEEP_LINK"): String = buildJsonObject {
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
                            put("action_type", actionType)
                        },
                    )
                },
            )
        }.toString()

        fun parseInstalledApps(root: JsonObject): InstalledAppsParseResult {
            val list = root["data"]?.jsonObject?.get("data")?.jsonArray
                ?: return InstalledAppsParseResult(emptyList(), emptyMap())
            val apps = mutableListOf<TVApp>()
            val types = mutableMapOf<String, Int>()
            val seen = HashSet<String>()
            for (el in list) {
                val entry = runCatching { el.jsonObject }.getOrNull() ?: continue
                val appId = entry["appId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = entry["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (appId.isEmpty() || name.isEmpty() || !seen.add(appId)) continue
                entry["app_type"]?.jsonPrimitive?.intOrNull?.let { types[appId] = it }
                apps.add(TVApp(id = appId, name = name))
            }
            return InstalledAppsParseResult(
                apps = apps.sortedBy { it.name.lowercase() },
                appTypes = types,
            )
        }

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
            "play_pause" -> "KEY_PLAY_PAUSE"
            "play" -> "KEY_PLAY"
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
