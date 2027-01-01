package com.americandigitalservices.danstvremote.protocol.roku

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class RokuDeviceInfo(
    val id: String,
    val name: String,
    val modelName: String,
    val softwareVersion: String,
    val isTV: Boolean,
    val ecpMode: String? = null,
)

data class RokuMediaState(
    val state: String,
    val positionSec: Int?,
    val durationSec: Int?,
    val pluginId: String?,
    val pluginName: String?,
)

class RokuLimitedModeException : Exception(
    "Roku is in Limited Mode. On your Roku, open Settings → System → Advanced system settings → Control by mobile apps → Network access → Enabled."
)

/**
 * Pure-Kotlin Roku ECP-2 WebSocket + classic HTTP ECP client.
 * Uses authenticated `ws://<host>:8060/ecp-session` (Sec-WebSocket-Protocol: ecp-2) so Roku OS
 * 14.1–16+ works even in `<ecp-setting-mode>limited</ecp-setting-mode>` with zero TV changes.
 */
class RokuTvClient(
    val host: String,
    val port: Int = 8060,
) {
    private val httpClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 3_000, readTimeoutMs = 5_000)
    private val wsClient = OkHttpLanClient.webSocketClient(connectTimeoutMs = 4_000)
    private val connectMutex = Mutex()
    private val nextRequestId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Map<String, String>>>()

    @Volatile
    private var ws: WebSocket? = null
    @Volatile
    private var isAuthenticated = false

    suspend fun connect() {
        ensureEcp2Connected()
    }

    fun disconnect() {
        resetWebSocket(Exception("Disconnected"))
    }

    private suspend fun ensureEcp2Connected() {
        if (isAuthenticated && ws != null) return
        connectMutex.withLock {
            if (isAuthenticated && ws != null) return
            performEcp2Handshake()
        }
    }

    private suspend fun performEcp2Handshake() {
        resetWebSocket(Exception("Reconnecting"))
        val challengeDeferred = CompletableDeferred<String>()
        val authDeferred = CompletableDeferred<Map<String, String>>()
        pending["0"] = authDeferred

        val req = Request.Builder()
            .url("ws://$host:$port/ecp-session")
            .header("Sec-WebSocket-Protocol", "ecp-2")
            .header("Origin", "Android")
            .build()

        var openedSocket: WebSocket? = null
        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = parseEcp2Message(text)
                if (msg["notify"] == "authenticate" && !msg["param-challenge"].isNullOrEmpty()) {
                    challengeDeferred.complete(msg["param-challenge"]!!)
                    return
                }
                val respId = msg["response-id"]
                if (respId != null) {
                    pending.remove(respId)?.complete(msg)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                challengeDeferred.completeExceptionally(t)
                if (ws === webSocket) resetWebSocket(t)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val err = Exception("Roku ECP-2 closed ($code)")
                challengeDeferred.completeExceptionally(err)
                if (ws === webSocket) resetWebSocket(err)
            }
        }

        openedSocket = wsClient.newWebSocket(req, listener)
        ws = openedSocket

        try {
            val challenge = withTimeout(3_500) { challengeDeferred.await() }
            val authJson = ecp2CommandJson(
                request = "authenticate",
                requestId = "0",
                parameters = mapOf(
                    "param-response" to ecp2AuthResponse(challenge),
                    "param-client-friendly-name" to "Dan's TV Remote",
                    "param-has-microphone" to "false",
                ),
            )
            if (!openedSocket.send(authJson)) {
                throw Exception("Failed to send ECP-2 auth frame")
            }
            val authResp = withTimeout(3_500) { authDeferred.await() }
            if (authResp["status"] != "200") {
                throw Exception("Roku ECP-2 auth rejected: ${authResp["status"]} ${authResp["status-msg"] ?: ""}")
            }
            isAuthenticated = true
        } catch (t: Throwable) {
            resetWebSocket(t)
            throw t
        }
    }

    private fun resetWebSocket(error: Throwable) {
        isAuthenticated = false
        val old = ws
        ws = null
        runCatching { old?.close(1000, "closed") }
        val keys = pending.keys.toList()
        for (k in keys) {
            pending.remove(k)?.completeExceptionally(error)
        }
    }

    private suspend fun sendEcp2Request(request: String, parameters: Map<String, String> = emptyMap()): Map<String, String> {
        ensureEcp2Connected()
        val socket = ws ?: throw Exception("Not connected to Roku")
        val reqId = nextRequestId.getAndIncrement().toString()
        val deferred = CompletableDeferred<Map<String, String>>()
        pending[reqId] = deferred

        val payload = ecp2CommandJson(request, reqId, parameters)
        if (!socket.send(payload)) {
            pending.remove(reqId)
            throw Exception("Failed to write ECP-2 frame")
        }
        val resp = try {
            withTimeout(3_000) { deferred.await() }
        } finally {
            pending.remove(reqId)
        }
        val status = resp["status"] ?: "200"
        if (!status.startsWith("2")) {
            throw Exception("Roku ECP-2 error: $status ${resp["status-msg"] ?: ""}")
        }
        return resp
    }

    private suspend fun sendWithFallback(
        ecp2Request: String,
        ecp2Params: Map<String, String>,
        httpFallbackPath: String,
    ) {
        val wasConnected = isAuthenticated && ws != null
        try {
            sendEcp2Request(ecp2Request, ecp2Params)
            return
        } catch (firstErr: Throwable) {
            if (wasConnected) {
                resetWebSocket(firstErr)
                runCatching {
                    sendEcp2Request(ecp2Request, ecp2Params)
                    return
                }
            }
        }
        postHttpPath(httpFallbackPath)
    }

    suspend fun sendCommand(command: String) {
        val key = mapCommandToKey(command) ?: return
        sendWithFallback("key-press", mapOf("param-key" to key), "/keypress/$key")
    }

    suspend fun sendText(text: String) {
        for (ch in text) {
            val lit = encodeLiteralKey(ch)
            sendWithFallback("key-press", mapOf("param-key" to lit), "/keypress/$lit")
        }
    }

    suspend fun sendBackspace() {
        sendWithFallback("key-press", mapOf("param-key" to "Backspace"), "/keypress/Backspace")
    }

    suspend fun launchApp(appId: String) {
        sendWithFallback("launch", mapOf("param-channel-id" to appId), "/launch/$appId")
    }

    suspend fun fetchApps(): List<TVApp> = withContext(Dispatchers.IO) {
        val xml = fetchQueryXml("/query/apps", "query-apps") ?: return@withContext emptyList()
        parseAppsXml(xml, host, port)
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo = withContext(Dispatchers.IO) {
        val activeXml = fetchQueryXml("/query/active-app", "query-active-app")
        val playerXml = fetchQueryXml("/query/media-player", "query-media-player")
        val active = activeXml?.let(::parseActiveAppFullXml)
        val media = playerXml?.let(::parseMediaPlayerXml)
        buildNowPlayingInfo(active, media)
    }

    private suspend fun fetchQueryXml(httpPath: String, ecp2Request: String): String? {
        fetchHttpString(httpPath)?.let { return it }
        return runCatching {
            val resp = sendEcp2Request(ecp2Request)
            val b64 = resp["content-data"] ?: return@runCatching null
            String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun fetchHttpString(path: String): String? = runCatching {
        val req = Request.Builder().url("http://$host:$port$path").get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private suspend fun postHttpPath(path: String) = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("http://$host:$port$path")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 403) throw RokuLimitedModeException()
            if (!resp.isSuccessful) throw Exception("Roku ECP returned HTTP ${resp.code}")
        }
    }

    companion object {
        private const val ECP2_KEY_SEED = "95E610D0-7C29-44EF-FB0F-97F1FCE4C297"
        private val json = Json { ignoreUnknownKeys = true }

        fun ecp2TransformKey(seed: String = ECP2_KEY_SEED): String {
            val hex = "0123456789ABCDEF"
            return buildString(seed.length) {
                for (ch in seed) {
                    val v = ch.digitToIntOrNull(16)
                    if (v != null) {
                        append(hex[(15 - v + 9) and 15])
                    } else {
                        append(ch)
                    }
                }
            }
        }

        fun ecp2AuthResponse(challenge: String): String {
            val input = (challenge + ecp2TransformKey()).toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-1").digest(input)
            return Base64.getEncoder().encodeToString(digest)
        }

        fun ecp2CommandJson(
            request: String,
            requestId: String,
            parameters: Map<String, String> = emptyMap(),
        ): String {
            val obj = buildJsonObject {
                put("request", request)
                put("request-id", requestId)
                parameters.toSortedMap().forEach { (k, v) -> put(k, v) }
            }
            return obj.toString()
        }

        fun parseEcp2Message(text: String): Map<String, String> = runCatching {
            val obj: JsonObject = json.parseToJsonElement(text).jsonObject
            buildMap {
                for ((k, v) in obj) {
                    (v as? JsonPrimitive)?.contentOrNull?.let { put(k, it) }
                }
            }
        }.getOrDefault(emptyMap())

        fun mapCommandToKey(command: String): String? = when (command) {
            "up" -> "Up"
            "down" -> "Down"
            "left" -> "Left"
            "right" -> "Right"
            "select" -> "Select"
            "menu" -> "Back"
            "home", "exit" -> "Home"
            "home_hold", "settings_menu", "info" -> "Info"
            "play_pause", "play", "pause", "stop" -> "Play"
            "skip_backward", "instant_replay" -> "InstantReplay"
            "skip_forward" -> "Fwd"
            "rewind" -> "Rev"
            "search" -> "Search"
            "volume_up" -> "VolumeUp"
            "volume_down" -> "VolumeDown"
            "mute" -> "VolumeMute"
            "turn_off" -> "PowerOff"
            "turn_on" -> "PowerOn"
            "input_source", "tv_tuner" -> "InputTuner"
            "channel_up" -> "ChannelUp"
            "channel_down" -> "ChannelDown"
            "hdmi1" -> "InputHDMI1"
            "hdmi2" -> "InputHDMI2"
            "hdmi3" -> "InputHDMI3"
            "hdmi4" -> "InputHDMI4"
            else -> null
        }

        fun encodeLiteralKey(ch: Char): String {
            val encoded = URLEncoder.encode(ch.toString(), "UTF-8").replace("+", "%20")
            return "Lit_$encoded"
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 8060, timeoutMs: Long = 1_500): RokuDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$port/query/device-info").get().build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string() ?: return@use null
                        parseDeviceInfoXml(body)
                    }
                }.getOrNull()
            }

        fun parseDeviceInfoXml(xml: String): RokuDeviceInfo? {
            fun tag(name: String): String? =
                Regex("<$name>([^<]+)</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()

            val udn = tag("udn") ?: tag("serial-number") ?: return null
            val vendor = tag("vendor-name")
            if (vendor?.contains("Roku", ignoreCase = true) != true &&
                tag("software-version") == null &&
                tag("model-name") == null
            ) {
                return null
            }
            val name = tag("user-device-name")
                ?: tag("friendly-device-name")
                ?: tag("friendly-model-name")
                ?: tag("default-device-name")
                ?: "Roku"
            val model = tag("friendly-model-name") ?: tag("model-name") ?: "Roku"
            val ver = tag("software-version").orEmpty()
            return RokuDeviceInfo(
                id = udn,
                name = name,
                modelName = model,
                softwareVersion = if (ver.isEmpty()) "Roku OS" else "Roku OS $ver",
                isTV = tag("is-tv").equals("true", ignoreCase = true),
                ecpMode = tag("ecp-setting-mode")?.lowercase(),
            )
        }

        fun parseAppsXml(xml: String, host: String, port: Int = 8060): List<TVApp> {
            val regex = Regex("""<app\s+[^>]*id="([^"]+)"[^>]*>([^<]+)</app>""", RegexOption.IGNORE_CASE)
            return regex.findAll(xml).map { m ->
                val id = m.groupValues[1].trim()
                val name = m.groupValues[2].trim()
                TVApp(id = id, name = name, iconUrl = "http://$host:$port/query/icon/$id")
            }.toList()
        }

        data class RokuActiveAppInfo(
            val appId: String? = null,
            val appName: String? = null,
            val screensaverId: String? = null,
            val screensaverName: String? = null,
        )

        fun parseActiveAppXml(xml: String): Pair<String?, String?> {
            val full = parseActiveAppFullXml(xml)
            return full.appId to full.appName
        }

        fun parseActiveAppFullXml(xml: String): RokuActiveAppInfo {
            val withId = Regex("""<app\s+[^>]*id="([^"]+)"[^>]*>([^<]+)</app>""", RegexOption.IGNORE_CASE).find(xml)
            val plain = if (withId == null) Regex("""<app[^>]*>([^<]+)</app>""", RegexOption.IGNORE_CASE).find(xml) else null
            val appId = withId?.groupValues?.get(1)?.trim()
            val appName = (withId?.groupValues?.get(2) ?: plain?.groupValues?.get(1))?.trim()

            val ssWithId = Regex("""<screensaver\s+[^>]*id="([^"]+)"[^>]*>([^<]+)</screensaver>""", RegexOption.IGNORE_CASE).find(xml)
            val ssPlain = if (ssWithId == null) Regex("""<screensaver[^>]*>([^<]+)</screensaver>""", RegexOption.IGNORE_CASE).find(xml) else null
            val ssId = ssWithId?.groupValues?.get(1)?.trim()
            val ssName = (ssWithId?.groupValues?.get(2) ?: ssPlain?.groupValues?.get(1))?.trim()
            return RokuActiveAppInfo(appId, appName, ssId, ssName)
        }

        fun buildNowPlayingInfo(active: RokuActiveAppInfo?, media: RokuMediaState?): NowPlayingInfo {
            val appName = media?.pluginName ?: active?.appName
            val appId = media?.pluginId ?: active?.appId
            val isRokuHome = appName == null || (appName == "Roku" && appId == null)
            val isMediaPlayer = appId == "2213" || (appName?.contains("Media Player", ignoreCase = true) == true)

            val rawState = media?.state?.lowercase() ?: "none"
            var mediaType = "Video"
            var subtitle: String? = null
            val state = when (rawState) {
                "play", "ff", "rew" -> "Playing"
                "photo", "slideshow" -> {
                    mediaType = "Photo"
                    subtitle = "Photo Slideshow"
                    "Playing"
                }
                "pause" -> "Paused"
                "buffer", "startup", "open" -> "Loading"
                "stop" -> "Stopped"
                else -> {
                    if (isRokuHome && active?.screensaverName != null) {
                        return NowPlayingInfo(
                            connected = true,
                            title = active.screensaverName,
                            artist = "Screensaver",
                            mediaType = "Photo",
                            deviceState = "Playing",
                            appName = active.screensaverName,
                            appId = active.screensaverId,
                        )
                    } else if (!isRokuHome) {
                        if (isMediaPlayer) {
                            mediaType = "Photo"
                            subtitle = "USB / Local Media"
                        } else {
                            subtitle = "Open on Roku"
                        }
                        "Active"
                    } else {
                        "Idle"
                    }
                }
            }

            return NowPlayingInfo(
                connected = true,
                title = if (isRokuHome) null else appName,
                artist = subtitle,
                mediaType = mediaType,
                deviceState = state,
                position = media?.positionSec,
                totalTime = media?.durationSec?.takeIf { it > 0 },
                appName = if (isRokuHome) null else appName,
                appId = appId,
            )
        }

        fun parseMediaPlayerXml(xml: String): RokuMediaState {
            val state = Regex("""<player[^>]*state="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.get(1)?.lowercase() ?: "none"
            val pluginTag = Regex("""<plugin\s+([^>]+)/?>""", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)
            val pluginId = pluginTag?.let { Regex("""id="([^"]+)"""").find(it)?.groupValues?.get(1) }
            val pluginName = pluginTag?.let { Regex("""name="([^"]+)"""").find(it)?.groupValues?.get(1) }
            val posMs = Regex("""<position>\s*(\d+)""", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.toIntOrNull()
            val durMs = Regex("""<duration>\s*(\d+)""", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.toIntOrNull()
            return RokuMediaState(
                state = state,
                positionSec = posMs?.div(1000),
                durationSec = durMs?.div(1000),
                pluginId = pluginId,
                pluginName = pluginName,
            )
        }
    }
}
