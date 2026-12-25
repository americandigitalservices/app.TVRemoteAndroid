package com.americandigitalservices.danstvremote.protocol.brands

import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class VizioDeviceInfo(val id: String, val name: String, val modelName: String, val port: Int)

/** Vizio SmartCast HTTPS REST client (ports 7345 / 9000, 4-digit PIN pairing). */
class VizioTvClient(val host: String, val port: Int = 7345) {
    private val client = OkHttpLanClient.sessionClient()
    private var authToken: String? = null
    private var pairingToken: Int? = null

    fun setAuthToken(token: String) { authToken = token }

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("DEVICE_ID", "danstvremote-android")
            put("DEVICE_NAME", "Dan's TV Remote")
        }.toString()
        val req = Request.Builder()
            .url("https://$host:$port/pairing/start")
            .put(body.toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val item = runCatching { json.parseToJsonElement(raw).jsonObject["ITEM"]?.jsonObject }.getOrNull()
            pairingToken = item?.get("PAIRING_REQ_TOKEN")?.jsonPrimitive?.intOrNull
                ?: throw Exception("Vizio did not start pairing ($raw)")
        }
    }

    suspend fun finishPairing(pin: String): String = withContext(Dispatchers.IO) {
        val reqTok = pairingToken ?: throw Exception("Pairing not started")
        val body = buildJsonObject {
            put("DEVICE_ID", "danstvremote-android")
            put("CHALLENGE_TYPE", 1)
            put("RESPONSE_VALUE", pin.trim())
            put("PAIRING_REQ_TOKEN", reqTok)
        }.toString()
        val req = Request.Builder()
            .url("https://$host:$port/pairing/pair")
            .put(body.toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val item = runCatching { json.parseToJsonElement(raw).jsonObject["ITEM"]?.jsonObject }.getOrNull()
            val token = item?.get("AUTH_TOKEN")?.jsonPrimitive?.contentOrNull
                ?: throw Exception("Vizio PIN rejected")
            authToken = token
            token
        }
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val tok = authToken ?: throw Exception("Vizio TV not paired")
        val (codeset, code) = mapCommand(command) ?: return@withContext
        val body = buildJsonObject {
            put(
                "KEYLIST",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("CODESET", codeset)
                            put("CODE", code)
                            put("ACTION", "KEYPRESS")
                        }
                    )
                },
            )
        }.toString()
        val req = Request.Builder()
            .url("https://$host:$port/key_command/")
            .header("AUTH", tok)
            .put(body.toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Vizio command failed (HTTP ${resp.code})")
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }

        fun mapCommand(command: String): Pair<Int, Int>? = when (command) {
            "up" -> 3 to 8
            "down" -> 3 to 0
            "left" -> 3 to 1
            "right" -> 3 to 7
            "select" -> 3 to 2
            "menu" -> 4 to 0
            "home" -> 4 to 3
            "exit" -> 9 to 0
            "info" -> 4 to 6
            "play_pause", "play" -> 2 to 3
            "pause" -> 2 to 2
            "skip_forward" -> 2 to 0
            "skip_backward", "rewind" -> 2 to 1
            "volume_up" -> 5 to 1
            "volume_down" -> 5 to 0
            "mute" -> 5 to 4
            "channel_up" -> 8 to 1
            "channel_down" -> 8 to 0
            "input_source" -> 7 to 1
            "turn_off" -> 11 to 0
            "turn_on" -> 11 to 1
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, timeoutMs: Long = 1_400): VizioDeviceInfo? =
            withContext(Dispatchers.IO) {
                val probe = OkHttpLanClient.probeClient(timeoutMs)
                for (port in listOf(7345, 9000)) {
                    val hit = runCatching {
                        val req = Request.Builder().url("https://$host:$port/state/device/deviceinfo").get().build()
                        probe.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val raw = resp.body?.string() ?: return@use null
                            if (!raw.contains("STATUS", ignoreCase = true)) return@use null
                            val root = json.parseToJsonElement(raw).jsonObject
                            val item = root["ITEMS"]?.let { null } ?: root["ITEM"]?.jsonObject
                            val valObj = item?.get("VALUE")?.jsonObject
                            val name = valObj?.get("NAME")?.jsonPrimitive?.contentOrNull ?: "Vizio SmartCast TV"
                            val model = valObj?.get("MODEL_NAME")?.jsonPrimitive?.contentOrNull ?: "Vizio SmartCast"
                            val serial = valObj?.get("SERIAL_NUMBER")?.jsonPrimitive?.contentOrNull ?: "vizio-$host"
                            VizioDeviceInfo(serial, name, model, port)
                        }
                    }.getOrNull()
                    if (hit != null) return@withContext hit
                }
                null
            }
    }
}
