package com.americandigitalservices.danstvremote.protocol.lg

import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure-Kotlin client for legacy LG NetCast 3.0 / 4.0 Smart TVs (2012–2014) using ROAP/UDAP XML over HTTP `:8080`.
 */
class LgNetCastClient(
    val host: String,
    val port: Int = 8080,
) {
    private val client = OkHttpLanClient.sessionClient(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
    private var pairingKey: String? = null
    private var sessionId: String? = null
    private var useUdap: Boolean = false

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        if (postXml("/roap/api/auth", buildAuthKeyRequestXml(udap = false), udap = false)) {
            useUdap = false
            return@withContext
        }
        if (postXml("/udap/api/pairing", buildAuthKeyRequestXml(udap = true), udap = true)) {
            useUdap = true
            return@withContext
        }
        throw Exception("LG NetCast TV did not respond to pairing request")
    }

    suspend fun finishPairing(pin: String): String = withContext(Dispatchers.IO) {
        val cleaned = pin.trim()
        if (cleaned.isEmpty()) throw Exception("Enter the 6-digit pairing key shown on your LG TV.")
        establishSession(cleaned)
        cleaned
    }

    suspend fun connect(pairingKey: String) = withContext(Dispatchers.IO) {
        establishSession(pairingKey)
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val code = mapCommandToKeyCode(command) ?: return@withContext
        val key = pairingKey ?: throw Exception("LG NetCast TV not paired")
        val path = if (useUdap) "/udap/api/command" else "/roap/api/command"
        val ok = postXml(path, buildKeyCommandXml(code, sessionId, useUdap), useUdap)
        if (!ok) {
            establishSession(key)
            postXml(path, buildKeyCommandXml(code, sessionId, useUdap), useUdap)
        }
    }

    private fun establishSession(key: String) {
        val attempts = if (useUdap) {
            listOf("/udap/api/pairing" to true, "/roap/api/auth" to false)
        } else {
            listOf("/roap/api/auth" to false, "/udap/api/pairing" to true)
        }
        for ((path, udap) in attempts) {
            val xml = buildAuthSessionRequestXml(key, udap)
            val ct = if (udap) "text/xml; charset=utf-8" else "application/atom+xml"
            val req = Request.Builder()
                .url("http://$host:$port$path")
                .header("User-Agent", "UDAP/2.0")
                .post(xml.toRequestBody(ct.toMediaType()))
                .build()
            val text = runCatching {
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else null
                }
            }.getOrNull()
            if (text != null) {
                useUdap = udap
                pairingKey = key
                sessionId = parseSessionId(text)
                return
            }
        }
        throw Exception("LG NetCast TV rejected pairing key")
    }

    private fun postXml(path: String, xml: String, udap: Boolean): Boolean = runCatching {
        val ct = if (udap) "text/xml; charset=utf-8" else "application/atom+xml"
        val req = Request.Builder()
            .url("http://$host:$port$path")
            .header("User-Agent", "UDAP/2.0")
            .post(xml.toRequestBody(ct.toMediaType()))
            .build()
        client.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    companion object {
        fun buildAuthKeyRequestXml(udap: Boolean = false): String =
            if (udap) """<?xml version="1.0" encoding="utf-8"?><envelope><api type="pairing"><name>showKey</name></api></envelope>"""
            else """<?xml version="1.0" encoding="utf-8"?><auth><type>AuthKeyReq</type></auth>"""

        fun buildAuthSessionRequestXml(pin: String, udap: Boolean = false): String {
            val esc = pin.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            return if (udap) """<?xml version="1.0" encoding="utf-8"?><envelope><api type="pairing"><name>hello</name><value>$esc</value><port>8080</port></api></envelope>"""
            else """<?xml version="1.0" encoding="utf-8"?><auth><type>AuthReq</type><value>$esc</value></auth>"""
        }

        fun buildKeyCommandXml(code: Int, sessionId: String? = null, udap: Boolean = false): String =
            if (udap) """<?xml version="1.0" encoding="utf-8"?><envelope><api type="command"><name>HandleKeyInput</name><value>$code</value></api></envelope>"""
            else {
                val sess = sessionId?.let { "<session>$it</session>" }.orEmpty()
                """<?xml version="1.0" encoding="utf-8"?><command>$sess<name>HandleKeyInput</name><value>$code</value></command>"""
            }

        fun parseSessionId(xml: String): String? =
            Regex("<session>([^<]+)</session>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()

        fun parseSsdpDescriptionXml(xml: String, host: String): LgDeviceInfo? {
            val isLg = xml.contains("LG Electronics", ignoreCase = true) ||
                xml.contains("LGE", ignoreCase = true) ||
                xml.contains("NetCast", ignoreCase = true) ||
                xml.contains("UDAP", ignoreCase = true)
            if (!isLg || xml.contains("webOS", ignoreCase = true)) return null
            fun tag(n: String) = Regex("<$n>([^<]+)</$n>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
            return LgDeviceInfo(
                id = tag("UDN") ?: "lg-netcast-$host",
                name = tag("friendlyName") ?: "LG NetCast TV",
                modelName = tag("modelName") ?: "LG NetCast TV",
                os = "NetCast",
                port = 8080,
                macAddress = null,
            )
        }

        suspend fun probeHttp(host: String, port: Int = 8080, timeoutMs: Long = 1_200): LgDeviceInfo? =
            withContext(Dispatchers.IO) {
                val probe = OkHttpLanClient.probeClient(timeoutMs)
                for (path in listOf("/roap/api/data?target=context_ui", "/udap/api/data?target=context_ui")) {
                    val hit = runCatching {
                        val req = Request.Builder()
                            .url("http://$host:$port$path")
                            .header("User-Agent", "UDAP/2.0")
                            .get().build()
                        probe.newCall(req).execute().use { resp ->
                            if (resp.code !in listOf(200, 401, 403)) return@use null
                            val body = resp.body?.string().orEmpty()
                            val srv = resp.header("Server").orEmpty()
                            if (body.contains("roap", ignoreCase = true) ||
                                body.contains("udap", ignoreCase = true) ||
                                body.contains("envelope", ignoreCase = true) ||
                                srv.contains("UDAP", ignoreCase = true) ||
                                srv.contains("LG", ignoreCase = true)
                            ) {
                                LgDeviceInfo("lg-netcast-$host", "LG NetCast TV ($host)", "LG NetCast TV", "NetCast", port, null)
                            } else null
                        }
                    }.getOrNull()
                    if (hit != null) return@withContext hit
                }
                null
            }

        fun mapCommandToKeyCode(command: String): Int? = when (command) {
            "turn_off", "turn_on" -> 1
            "num_0" -> 2
            "num_1" -> 3
            "num_2" -> 4
            "num_3" -> 5
            "num_4" -> 6
            "num_5" -> 7
            "num_6" -> 8
            "num_7" -> 9
            "num_8" -> 10
            "num_9" -> 11
            "up" -> 12
            "down" -> 13
            "left" -> 14
            "right" -> 15
            "select" -> 20
            "home" -> 21
            "menu" -> 23
            "volume_up" -> 24
            "volume_down" -> 25
            "mute" -> 26
            "channel_up" -> 27
            "channel_down" -> 28
            "color_blue" -> 29
            "color_green" -> 30
            "color_red" -> 31
            "color_yellow" -> 32
            "play", "play_pause" -> 33
            "pause" -> 34
            "stop" -> 35
            "skip_forward" -> 36
            "skip_backward" -> 37
            "captions" -> 39
            "guide" -> 44
            "info" -> 45
            "input_source" -> 47
            "channel_prev" -> 403
            "settings_menu", "home_hold" -> 405
            "exit" -> 412
            else -> null
        }
    }
}
