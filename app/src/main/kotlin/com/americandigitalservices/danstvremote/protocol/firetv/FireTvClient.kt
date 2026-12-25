package com.americandigitalservices.danstvremote.protocol.firetv

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.AdbClient
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder

data class FireTvDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String = "Fire OS",
    val nativePort: Int = 8080,
    val dialPort: Int = 8009,
    val macAddress: String? = null,
    val adbAvailable: Boolean = false,
)

/**
 * Amazon Fire TV client supporting Native Lightning HTTPS (:8080, 4-digit PIN),
 * Fire OS 7+ DIAL auto-wake (:8009/apps/FireTVRemote), and optional pure-Kotlin ADB (:5555).
 */
class FireTvClient(
    val host: String,
    val nativePort: Int = 8080,
    val dialPort: Int = 8009,
    val adbPort: Int = 5555,
    private val keyDir: File,
) {
    private val httpClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 4_000, readTimeoutMs = 7_000)
    private var clientToken: String? = null
    private var adbClient: AdbClient? = null
    var useAdb: Boolean = false
        private set

    fun connectNative(token: String) {
        clientToken = token
        useAdb = false
    }

    suspend fun connectAdb() {
        val adb = AdbClient(host, adbPort, keyDir)
        adb.connect()
        adbClient = adb
        useAdb = true
    }

    fun disconnect() {
        adbClient?.disconnect()
        adbClient = null
    }

    suspend fun startNativePairing() = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("friendlyName", "Dan's TV Remote") }.toString()
        val req = Request.Builder()
            .url("https://$host:$nativePort/v1/FireTV/pin/display")
            .header("X-Api-Key", FIRE_TV_API_KEY)
            .header("User-Agent", FIRE_TV_USER_AGENT)
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        executeWithWakeRetry(req).use { resp ->
            if (!resp.isSuccessful) {
                throw Exception("Fire TV pairing failed: HTTP ${resp.code} ${resp.body?.string().orEmpty()}")
            }
        }
    }

    suspend fun finishNativePairing(pin: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("pin", pin) }.toString()
        val req = Request.Builder()
            .url("https://$host:$nativePort/v1/FireTV/pin/verify")
            .header("X-Api-Key", FIRE_TV_API_KEY)
            .header("User-Agent", FIRE_TV_USER_AGENT)
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        executeWithWakeRetry(req).use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw Exception("Fire TV PIN rejected ($raw)")
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            val token = obj?.get("description")?.jsonPrimitive?.contentOrNull
                ?: obj?.get("clientToken")?.jsonPrimitive?.contentOrNull
                ?: obj?.get("token")?.jsonPrimitive?.contentOrNull
                ?: resp.header("X-Client-Token")
            if (token.isNullOrBlank()) throw Exception("Fire TV did not return a client token")
            clientToken = token
            useAdb = false
            token
        }
    }

    suspend fun sendCommand(command: String) {
        if (useAdb) {
            adbClient?.sendCommand(command)
            return
        }
        val token = clientToken ?: throw Exception("Fire TV is not paired")
        val (path, action) = mapNativeCommand(command) ?: return
        val url = "https://$host:$nativePort$path?action=$action"
        val req = Request.Builder()
            .url(url)
            .header("X-Api-Key", FIRE_TV_API_KEY)
            .header("X-Client-Token", token)
            .header("User-Agent", FIRE_TV_USER_AGENT)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        withContext(Dispatchers.IO) {
            executeWithWakeRetry(req).use { resp ->
                if (!resp.isSuccessful) {
                    throw Exception("Fire TV command failed (HTTP ${resp.code})")
                }
            }
        }
    }

    suspend fun sendText(text: String) {
        if (useAdb) {
            adbClient?.sendText(text)
            return
        }
        val token = clientToken ?: return
        val encoded = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("https://$host:$nativePort/v1/FireTV/text?text=$encoded")
            .header("X-Api-Key", FIRE_TV_API_KEY)
            .header("X-Client-Token", token)
            .header("User-Agent", FIRE_TV_USER_AGENT)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        withContext(Dispatchers.IO) {
            executeWithWakeRetry(req).close()
        }
    }

    suspend fun sendBackspace() {
        if (useAdb) {
            adbClient?.sendBackspace()
            return
        }
        sendCommand("backspace")
    }

    suspend fun fetchApps(): List<TVApp> {
        if (useAdb) return adbClient?.fetchApps().orEmpty()
        val token = clientToken ?: return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("https://$host:$nativePort/v1/FireTV/appsV2")
                    .header("X-Api-Key", FIRE_TV_API_KEY)
                    .header("X-Client-Token", token)
                    .header("User-Agent", FIRE_TV_USER_AGENT)
                    .get()
                    .build()
                executeWithWakeRetry(req).use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val raw = resp.body?.string() ?: return@use emptyList()
                    parseAppsV2Json(raw)
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun launchApp(appId: String) {
        if (useAdb) {
            adbClient?.launchApp(appId)
            return
        }
        val token = clientToken ?: throw Exception("Fire TV is not paired")
        val req = Request.Builder()
            .url("https://$host:$nativePort/v1/FireTV/app/$appId")
            .header("X-Api-Key", FIRE_TV_API_KEY)
            .header("X-Client-Token", token)
            .header("User-Agent", FIRE_TV_USER_AGENT)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        withContext(Dispatchers.IO) {
            executeWithWakeRetry(req).use { resp ->
                if (!resp.isSuccessful) throw Exception("Launch failed (HTTP ${resp.code})")
            }
        }
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo {
        if (useAdb) return adbClient?.fetchNowPlaying() ?: NowPlayingInfo(connected = true, deviceState = "Idle")
        return NowPlayingInfo(connected = true, deviceState = "Idle")
    }

    private suspend fun executeWithWakeRetry(req: Request): okhttp3.Response {
        try {
            return httpClient.newCall(req).execute()
        } catch (e: IOException) {
            if (!wakeNativeRemoteService(host, dialPort)) throw e
            var lastErr: IOException = e
            for (waitMs in listOf(500L, 900L)) {
                delay(waitMs)
                try {
                    return httpClient.newCall(req).execute()
                } catch (retryErr: IOException) {
                    lastErr = retryErr
                }
            }
            throw lastErr
        }
    }

    companion object {
        private const val FIRE_TV_API_KEY = "0987654321"
        private const val FIRE_TV_USER_AGENT = "okhttp/4.10.0"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        fun mapNativeCommand(command: String): Pair<String, String>? = when (command) {
            "up" -> "/v1/FireTV" to "dpad_up"
            "down" -> "/v1/FireTV" to "dpad_down"
            "left" -> "/v1/FireTV" to "dpad_left"
            "right" -> "/v1/FireTV" to "dpad_right"
            "select" -> "/v1/FireTV" to "select"
            "menu" -> "/v1/FireTV" to "back"
            "home", "exit" -> "/v1/FireTV" to "home"
            "home_hold", "info", "settings_menu" -> "/v1/FireTV" to "menu"
            "play_pause", "play", "pause" -> "/v1/FireTV" to "play"
            "skip_forward" -> "/v1/media" to "scan_forward"
            "skip_backward", "rewind" -> "/v1/media" to "scan_backward"
            "volume_up" -> "/v1/FireTV" to "volume_up"
            "volume_down" -> "/v1/FireTV" to "volume_down"
            "mute" -> "/v1/FireTV" to "mute"
            "turn_off" -> "/v1/FireTV" to "sleep"
            "turn_on" -> "/v1/FireTV" to "wake"
            "guide" -> "/v1/FireTV" to "epg"
            "backspace" -> "/v1/FireTV" to "backspace"
            else -> null
        }

        suspend fun wakeNativeRemoteService(host: String, dialPort: Int = 8009, timeoutMs: Long = 2_000): Boolean =
            withContext(Dispatchers.IO) {
                runCatching {
                    val client = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder()
                        .url("http://$host:$dialPort/apps/FireTVRemote")
                        .post(ByteArray(0).toRequestBody("text/plain; charset=utf-8".toMediaType()))
                        .build()
                    client.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
            }

        suspend fun probeDeviceInfo(
            host: String,
            ssdpLocations: Set<String> = emptySet(),
            timeoutMs: Long = 1_500,
        ): FireTvDeviceInfo? = withContext(Dispatchers.IO) {
            val nativeHit = probeNativeEndpoint(host, 8080, timeoutMs)
            val dialHit = probeDialEndpoint(host, ssdpLocations, timeoutMs)
            val adbOpen = AdbClient.probePort(host, 5555, timeoutMs.toInt().coerceAtMost(900))

            if (nativeHit != null) {
                return@withContext FireTvDeviceInfo(
                    id = dialHit?.id ?: nativeHit.id,
                    name = dialHit?.name ?: nativeHit.name,
                    model = dialHit?.model ?: nativeHit.model,
                    dialPort = dialHit?.dialPort ?: 8009,
                    adbAvailable = adbOpen,
                )
            }
            if (dialHit != null) {
                return@withContext dialHit.copy(adbAvailable = adbOpen)
            }
            if (adbOpen) {
                return@withContext FireTvDeviceInfo(
                    id = "firetv-adb-$host",
                    name = "Fire TV ($host)",
                    model = "Fire TV (ADB)",
                    adbAvailable = true,
                )
            }
            null
        }

        private fun probeNativeEndpoint(host: String, port: Int, timeoutMs: Long): FireTvDeviceInfo? = runCatching {
            val client = OkHttpLanClient.probeClient(timeoutMs)
            val req = Request.Builder()
                .url("https://$host:$port/v1/FireTV")
                .header("X-Api-Key", FIRE_TV_API_KEY)
                .header("User-Agent", FIRE_TV_USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 200 || resp.code == 401 || resp.code == 403) {
                    FireTvDeviceInfo(
                        id = "firetv-$host",
                        name = "Fire TV ($host)",
                        model = "Amazon Fire TV",
                        nativePort = port,
                    )
                } else {
                    null
                }
            }
        }.getOrNull()

        private fun probeDialEndpoint(host: String, ssdpLocations: Set<String>, timeoutMs: Long): FireTvDeviceInfo? {
            val client = OkHttpLanClient.probeClient(timeoutMs)
            val descUrls = linkedSetOf<String>()
            ssdpLocations.filter {
                val l = it.lowercase()
                l.contains(".xml") || l.contains(":60000") || l.contains(":8008")
            }.forEach { descUrls.add(it) }
            descUrls.add("http://$host:60000/dd.xml")
            descUrls.add("http://$host:60000/upnp/dev/desc.xml")

            var parsedDesc: Triple<String, String, String>? = null
            var isExplicitAmazon = false
            var appBaseUrl: String? = null

            for (u in descUrls) {
                runCatching {
                    client.newCall(Request.Builder().url(u).get().build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            resp.header("Application-URL")?.trim()?.let { appBaseUrl = it }
                            val xml = resp.body?.string().orEmpty()
                            parseDialDescriptionXml(xml, host)?.let { p ->
                                parsedDesc = Triple(p.id, p.name, p.model)
                                isExplicitAmazon = p.isExplicitAmazon
                            }
                        }
                    }
                }
                if (parsedDesc != null) break
            }

            val remoteUrls = linkedSetOf<String>()
            appBaseUrl?.let { base ->
                val prefix = if (base.endsWith("/")) base else "$base/"
                remoteUrls.add("${prefix}FireTVRemote")
            }
            remoteUrls.add("http://$host:8009/apps/FireTVRemote")

            var confirmedFireRemote = false
            var confirmedDialPort = 8009
            for (u in remoteUrls) {
                runCatching {
                    client.newCall(Request.Builder().url(u).get().build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val xml = resp.body?.string().orEmpty()
                            if (isFireTvRemoteDialResponse(xml)) {
                                confirmedFireRemote = true
                                confirmedDialPort = resp.request.url.port
                            }
                        }
                    }
                }
                if (confirmedFireRemote) break
            }

            if (!confirmedFireRemote && !isExplicitAmazon) return null
            val desc = parsedDesc
            return if (desc != null) {
                FireTvDeviceInfo(
                    id = desc.first,
                    name = desc.second,
                    model = desc.third,
                    dialPort = confirmedDialPort,
                )
            } else {
                FireTvDeviceInfo(
                    id = "firetv-$host",
                    name = "Fire TV ($host)",
                    model = "Amazon Fire TV",
                    dialPort = confirmedDialPort,
                )
            }
        }

        data class ParsedDialDesc(val id: String, val name: String, val model: String, val isExplicitAmazon: Boolean)

        fun parseDialDescriptionXml(xml: String, host: String): ParsedDialDesc? {
            if (!xml.contains("<device", ignoreCase = true)) return null
            fun tag(name: String) =
                Regex("<$name>([^<]+)</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
            val name = tag("friendlyName")
            val mfg = tag("manufacturer")
            val mod = tag("modelName")
            val udn = tag("UDN")
            if (name == null && mod == null && udn == null) return null
            val model = when {
                mfg != null && mod != null -> if (mod.contains(mfg, ignoreCase = true)) mod else "$mfg $mod"
                else -> mod ?: mfg ?: "Amazon Fire TV"
            }
            val explicitAmazon = xml.contains("Amazon", ignoreCase = true) ||
                xml.contains("Fire TV", ignoreCase = true) ||
                xml.contains("FireTV", ignoreCase = true) ||
                xml.contains("AFT", ignoreCase = true)
            return ParsedDialDesc(udn ?: "firetv-$host", name ?: "Fire TV", model, explicitAmazon)
        }

        fun isFireTvRemoteDialResponse(xml: String): Boolean {
            val appName = Regex("<name>([^<]+)</name>", RegexOption.IGNORE_CASE)
                .find(xml)?.groupValues?.get(1)?.trim()
            return appName.equals("FireTVRemote", ignoreCase = true)
        }

        fun parseSsdpWakeupMac(ssdpResponse: String): String? {
            val match = Regex("WAKEUP:[^\\r\\n]*MAC=([0-9a-fA-F:]{17})", RegexOption.IGNORE_CASE)
                .find(ssdpResponse)
            return match?.groupValues?.get(1)?.lowercase()
        }

        fun parseAppsV2Json(raw: String): List<TVApp> = runCatching {
            val arr = json.parseToJsonElement(raw).jsonArray
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["appId"]?.jsonPrimitive?.contentOrNull
                    ?: obj["packageName"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull
                    ?: obj["displayName"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapNotNull null
                val icon = obj["iconUrl"]?.jsonPrimitive?.contentOrNull
                    ?: obj["iconArtUrl"]?.jsonPrimitive?.contentOrNull
                TVApp(id = id, name = name, iconUrl = icon)
            }.sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }
}
