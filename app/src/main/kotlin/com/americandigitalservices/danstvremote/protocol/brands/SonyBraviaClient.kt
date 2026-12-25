package com.americandigitalservices.danstvremote.protocol.brands

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64

data class SonyDeviceInfo(val id: String, val name: String, val model: String, val macAddress: String?)

/** Sony Bravia IRCC SOAP + REST client (port 80, supports both 4-digit PIN cookie auth and Pre-Shared Key). */
class SonyBraviaClient(val host: String, val port: Int = 80) {
    private val client = OkHttpLanClient.sessionClient()
    private var authCookie: String? = null
    private var psk: String? = null

    fun configureAuth(cookie: String?, psk: String?) {
        this.authCookie = cookie
        this.psk = psk
    }

    /** Triggers the 4-digit PIN prompt on Sony Bravia TVs configured for Normal/PIN IP Control. */
    suspend fun startPairing() = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("http://$host:$port/sony/accessControl")
            .post(actRegisterBody().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching { client.newCall(req).execute().close() }
    }

    /** Authenticates with either a 4-digit TV PIN (obtaining an `auth=...` cookie) or a Pre-Shared Key (PSK). */
    suspend fun finishPairing(pinOrPsk: String): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val cleaned = pinOrPsk.trim()
        if (cleaned.isEmpty()) throw Exception("Enter the 4-digit PIN or Pre-Shared Key")

        // 1. Try PIN registration via HTTP Basic (username empty, password = PIN)
        val basic = Base64.getEncoder().encodeToString(":$cleaned".toByteArray(Charsets.UTF_8))
        val pinReq = Request.Builder()
            .url("http://$host:$port/sony/accessControl")
            .header("Authorization", "Basic $basic")
            .post(actRegisterBody().toRequestBody("application/json".toMediaType()))
            .build()
        val pinHit = runCatching {
            client.newCall(pinReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val setCookie = resp.headers("Set-Cookie")
                    .firstOrNull { it.contains("auth=", ignoreCase = true) }
                    ?.substringBefore(";")
                    ?: "authorized"
                setCookie
            }
        }.getOrNull()
        if (pinHit != null) {
            authCookie = pinHit
            return@withContext pinHit to null
        }

        // 2. Fallback: verify Pre-Shared Key (PSK) via /sony/system getPowerStatus
        val pskReq = Request.Builder()
            .url("http://$host:$port/sony/system")
            .header("X-Auth-PSK", cleaned)
            .post("""{"method":"getPowerStatus","id":2,"params":[],"version":"1.0"}""".toRequestBody("application/json".toMediaType()))
            .build()
        val pskOk = runCatching {
            client.newCall(pskReq).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (pskOk) {
            psk = cleaned
            return@withContext null to cleaned
        }
        throw Exception("Sony Bravia rejected PIN / Pre-Shared Key")
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        if (command == "turn_on") {
            val req = Request.Builder()
                .url("http://$host:$port/sony/system")
                .post("""{"method":"setPowerStatus","id":55,"params":[{"status":true}],"version":"1.0"}""".toRequestBody("application/json".toMediaType()))
                .apply { applyAuth(this) }
                .build()
            runCatching { client.newCall(req).execute().close() }
            return@withContext
        }
        val ircc = mapCommandToIrcc(command) ?: return@withContext
        val soap = buildIrccSoap(ircc)
        val reqBuilder = Request.Builder()
            .url("http://$host:$port/sony/IRCC")
            .header("SOAPACTION", "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")
            .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
        applyAuth(reqBuilder)
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Sony Bravia command failed (HTTP ${resp.code})")
        }
    }

    suspend fun fetchApps(): List<TVApp> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """{"method":"getApplicationList","id":60,"params":[],"version":"1.0"}"""
            val req = Request.Builder()
                .url("http://$host:$port/sony/appControl")
                .post(body.toRequestBody("application/json".toMediaType()))
                .apply { applyAuth(this) }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val raw = resp.body?.string() ?: return@use emptyList()
                val arr = json.parseToJsonElement(raw).jsonObject["result"]
                    ?.jsonArray?.firstOrNull()?.jsonArray ?: return@use emptyList()
                arr.mapNotNull { el ->
                    val o = el.jsonObject
                    val uri = o["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val icon = o["icon"]?.jsonPrimitive?.contentOrNull
                    TVApp(id = uri, name = title, iconUrl = icon)
                }.sortedBy { it.name.lowercase() }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun launchApp(uri: String) = withContext(Dispatchers.IO) {
        val body = """{"method":"setActiveApp","id":601,"params":[{"uri":"$uri"}],"version":"1.0"}"""
        val req = Request.Builder()
            .url("http://$host:$port/sony/appControl")
            .post(body.toRequestBody("application/json".toMediaType()))
            .apply { applyAuth(this) }
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Sony Bravia launch failed (HTTP ${resp.code})")
        }
    }

    private fun applyAuth(builder: Request.Builder) {
        psk?.takeIf { it.isNotBlank() }?.let { builder.header("X-Auth-PSK", it) }
        authCookie?.takeIf { it.contains("=") }?.let { builder.header("Cookie", it) }
    }

    private fun actRegisterBody(): String =
        """{"method":"actRegister","id":8,"params":[{"clientid":"DansTVRemote:android","nickname":"Dan's TV Remote","level":"private"},[{"value":"yes","function":"WOL"}]],"version":"1.0"}"""

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun buildIrccSoap(code: String): String =
            """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1"><IRCCCode>$code</IRCCCode></u:X_SendIRCC></s:Body></s:Envelope>"""

        fun mapCommandToIrcc(command: String): String? = when (command) {
            "up" -> "AAAAAQAAAAEAAAB0Aw=="
            "down" -> "AAAAAQAAAAEAAAB1Aw=="
            "left" -> "AAAAAQAAAAEAAAA0Aw=="
            "right" -> "AAAAAQAAAAEAAAAzAw=="
            "select" -> "AAAAAQAAAAEAAABlAw=="
            "menu" -> "AAAAAgAAAJcAAAAjAw=="
            "home" -> "AAAAAQAAAAEAAABgAw=="
            "home_hold", "settings_menu" -> "AAAAAgAAAJcAAAA2Aw=="
            "play_pause", "play" -> "AAAAAgAAAJcAAAAaAw=="
            "pause" -> "AAAAAgAAAJcAAAAZAw=="
            "stop" -> "AAAAAgAAAJcAAAAYAw=="
            "skip_forward" -> "AAAAAgAAAJcAAAAcAw=="
            "skip_backward", "rewind" -> "AAAAAgAAAJcAAAAbAw=="
            "volume_up" -> "AAAAAQAAAAEAAAASAw=="
            "volume_down" -> "AAAAAQAAAAEAAAATAw=="
            "mute" -> "AAAAAQAAAAEAAAAUAw=="
            "turn_off" -> "AAAAAQAAAAEAAAAvAw=="
            "turn_on" -> "AAAAAQAAAAEAAAAuAw=="
            "input_source" -> "AAAAAQAAAAEAAAAlAw=="
            "channel_up" -> "AAAAAQAAAAEAAAAQAw=="
            "channel_down" -> "AAAAAQAAAAEAAAARAw=="
            "channel_prev" -> "AAAAAQAAAAEAAAA7Aw=="
            "guide" -> "AAAAAQAAAAEAAAAOAw=="
            "info" -> "AAAAAQAAAAEAAAA6Aw=="
            "exit" -> "AAAAAQAAAAEAAABjAw=="
            "captions" -> "AAAAAgAAAJcAAAAoAw=="
            "hdmi1" -> "AAAAAgAAABoAAABaAw=="
            "hdmi2" -> "AAAAAgAAABoAAABbAw=="
            "hdmi3" -> "AAAAAgAAABoAAABcAw=="
            "hdmi4" -> "AAAAAgAAABoAAABdAw=="
            "color_red" -> "AAAAAgAAAJcAAAAlAw=="
            "color_green" -> "AAAAAgAAAJcAAAAmAw=="
            "color_yellow" -> "AAAAAgAAAJcAAAAnAw=="
            "color_blue" -> "AAAAAgAAAJcAAAAkAw=="
            "num_0" -> "AAAAAQAAAAEAAAAJAw=="
            "num_1" -> "AAAAAQAAAAEAAAAAAw=="
            "num_2" -> "AAAAAQAAAAEAAAABAw=="
            "num_3" -> "AAAAAQAAAAEAAAACAw=="
            "num_4" -> "AAAAAQAAAAEAAAADAw=="
            "num_5" -> "AAAAAQAAAAEAAAAEAw=="
            "num_6" -> "AAAAAQAAAAEAAAAFAw=="
            "num_7" -> "AAAAAQAAAAEAAAAGAw=="
            "num_8" -> "AAAAAQAAAAEAAAAHAw=="
            "num_9" -> "AAAAAQAAAAEAAAAIAw=="
            "num_dash" -> "AAAAAgAAAJcAAAAdAw=="
            "aspect_ratio" -> "AAAAAgAAAKQAAAA9Aw=="
            "sleep_timer" -> "AAAAAQAAAAEAAAA2Aw=="
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 80, timeoutMs: Long = 1_400): SonyDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val probe = OkHttpLanClient.probeClient(timeoutMs)
                    val body = """{"method":"getSystemInformation","id":1,"params":[],"version":"1.0"}"""
                    val req = Request.Builder()
                        .url("http://$host:$port/sony/system")
                        .post(body.toRequestBody("application/json".toMediaType()))
                        .build()
                    probe.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val raw = resp.body?.string() ?: return@use null
                        val res = json.parseToJsonElement(raw).jsonObject["result"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?: return@use null
                        val model = res["model"]?.jsonPrimitive?.content ?: "Sony Bravia"
                        val name = res["name"]?.jsonPrimitive?.content ?: model
                        val mac = res["macAddr"]?.jsonPrimitive?.content
                        val serial = res["serial"]?.jsonPrimitive?.content ?: mac ?: "sony-$host"
                        SonyDeviceInfo(serial, name, model, mac)
                    }
                }.getOrNull()
            }
    }
}
