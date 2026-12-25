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

data class SonyDeviceInfo(val id: String, val name: String, val model: String, val macAddress: String?)

/** Sony Bravia IRCC SOAP + REST client (port 80, Pre-Shared Key auth). */
class SonyBraviaClient(val host: String, val port: Int = 80) {
    private val client = OkHttpLanClient.sessionClient()
    private var psk: String? = null

    fun configureAuth(psk: String?) { this.psk = psk }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val ircc = mapCommandToIrcc(command) ?: return@withContext
        val soap = buildIrccSoap(ircc)
        val reqBuilder = Request.Builder()
            .url("http://$host:$port/sony/IRCC")
            .header("SOAPACTION", "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")
            .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
        psk?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("X-Auth-PSK", it) }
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
                .apply { psk?.takeIf { it.isNotBlank() }?.let { header("X-Auth-PSK", it) } }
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
            .apply { psk?.takeIf { it.isNotBlank() }?.let { header("X-Auth-PSK", it) } }
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Sony Bravia launch failed (HTTP ${resp.code})")
        }
    }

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
            "play_pause", "play" -> "AAAAAgAAAJcAAAAaAw=="
            "pause" -> "AAAAAgAAAJcAAAAZAw=="
            "skip_forward" -> "AAAAAgAAAJcAAAAcAw=="
            "skip_backward", "rewind" -> "AAAAAgAAAJcAAAAbAw=="
            "volume_up" -> "AAAAAQAAAAEAAAASAw=="
            "volume_down" -> "AAAAAQAAAAEAAAATAw=="
            "mute" -> "AAAAAQAAAAEAAAAUAw=="
            "turn_on", "turn_off" -> "AAAAAQAAAAEAAAAVAw=="
            "input_source" -> "AAAAAQAAAAEAAAAlAw=="
            "channel_up" -> "AAAAAQAAAAEAAAAQAw=="
            "channel_down" -> "AAAAAQAAAAEAAAARAw=="
            "guide" -> "AAAAAgAAAKQAAABbAw=="
            "info" -> "AAAAAQAAAAEAAAA6Aw=="
            "exit" -> "AAAAAQAAAAEAAABjAw=="
            "hdmi1" -> "AAAAAgAAABoAAABaAw=="
            "hdmi2" -> "AAAAAgAAABoAAABbAw=="
            "hdmi3" -> "AAAAAgAAABoAAABcAw=="
            "hdmi4" -> "AAAAAgAAABoAAABdAw=="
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
