package com.americandigitalservices.danstvremote.protocol.brands

import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

// MARK: - Philips JointSpace (HTTP :1925 & HTTPS :1926)

data class PhilipsDeviceInfo(val id: String, val name: String, val model: String, val os: String, val port: Int)

class PhilipsTvClient(val host: String, val port: Int = 1925, val apiVersion: Int = 1) {
    private val client = OkHttpLanClient.sessionClient()

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val key = mapKey(command) ?: return@withContext
        val scheme = if (port == 1926) "https" else "http"
        val req = Request.Builder()
            .url("$scheme://$host:$port/$apiVersion/input/key")
            .post("""{"key":"$key"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Philips JointSpace returned HTTP ${resp.code}")
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun mapKey(command: String): String? = when (command) {
            "up" -> "CursorUp"
            "down" -> "CursorDown"
            "left" -> "CursorLeft"
            "right" -> "CursorRight"
            "select" -> "Confirm"
            "menu" -> "Back"
            "home" -> "Home"
            "play_pause", "play" -> "Play"
            "pause" -> "Pause"
            "skip_forward" -> "FastForward"
            "skip_backward", "rewind" -> "Rewind"
            "volume_up" -> "VolumeUp"
            "volume_down" -> "VolumeDown"
            "mute" -> "Mute"
            "turn_off", "turn_on" -> "Standby"
            "input_source" -> "Source"
            "channel_up" -> "ChannelStepUp"
            "channel_down" -> "ChannelStepDown"
            "guide" -> "TVGuide"
            "info" -> "Info"
            "exit" -> "Exit"
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, timeoutMs: Long = 1_400): PhilipsDeviceInfo? =
            withContext(Dispatchers.IO) {
                val probe = OkHttpLanClient.probeClient(timeoutMs)
                for ((scheme, port, ver) in listOf(Triple("http", 1925, 1), Triple("https", 1926, 6))) {
                    val hit = runCatching {
                        val req = Request.Builder().url("$scheme://$host:$port/$ver/system").get().build()
                        probe.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use null
                            val obj = json.parseToJsonElement(resp.body?.string() ?: return@use null).jsonObject
                            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "Philips TV"
                            val model = obj["model"]?.jsonPrimitive?.contentOrNull ?: "Philips Smart TV"
                            val id = obj["serialnumber_encrypted"]?.jsonPrimitive?.contentOrNull ?: "philips-$host"
                            PhilipsDeviceInfo(id, name, model, "JointSpace v$ver", port)
                        }
                    }.getOrNull()
                    if (hit != null) return@withContext hit
                }
                null
            }
    }
}

// MARK: - Panasonic VIERA (UPnP SOAP :55000)

data class PanasonicDeviceInfo(val id: String, val name: String, val model: String, val os: String, val port: Int = 55000)

class PanasonicVieraClient(val host: String, val port: Int = 55000) {
    private val client = OkHttpLanClient.sessionClient()

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val code = mapKey(command) ?: return@withContext
        val soap = buildSoapCommand(code)
        val req = Request.Builder()
            .url("http://$host:$port/nrc/control_0")
            .header("SOAPACTION", "\"urn:panasonic-com:service:p00NetworkControl:1#X_SendKey\"")
            .post(soap.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Panasonic VIERA returned HTTP ${resp.code}")
        }
    }

    companion object {
        fun buildSoapCommand(key: String): String =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:X_SendKey xmlns:u="urn:panasonic-com:service:p00NetworkControl:1"><X_KeyEvent>$key</X_KeyEvent></u:X_SendKey></s:Body></s:Envelope>"""

        fun mapKey(command: String): String? = when (command) {
            "up" -> "NRC_UP-ONOFF"
            "down" -> "NRC_DOWN-ONOFF"
            "left" -> "NRC_LEFT-ONOFF"
            "right" -> "NRC_RIGHT-ONOFF"
            "select" -> "NRC_ENTER-ONOFF"
            "menu" -> "NRC_RETURN-ONOFF"
            "home" -> "NRC_HOME-ONOFF"
            "play_pause", "play" -> "NRC_PLAY-ONOFF"
            "pause" -> "NRC_PAUSE-ONOFF"
            "skip_forward" -> "NRC_FF-ONOFF"
            "skip_backward", "rewind" -> "NRC_REW-ONOFF"
            "volume_up" -> "NRC_VOLUP-ONOFF"
            "volume_down" -> "NRC_VOLDOWN-ONOFF"
            "mute" -> "NRC_MUTE-ONOFF"
            "turn_off", "turn_on" -> "NRC_POWER-ONOFF"
            "input_source" -> "NRC_CHG_INPUT-ONOFF"
            "channel_up" -> "NRC_CH_UP-ONOFF"
            "channel_down" -> "NRC_CH_DOWN-ONOFF"
            "guide" -> "NRC_EPG-ONOFF"
            "info" -> "NRC_INFO-ONOFF"
            "exit" -> "NRC_CANCEL-ONOFF"
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 55000, timeoutMs: Long = 1_400): PanasonicDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val probe = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$port/nrc/ddd.xml").get().build()
                    probe.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val xml = resp.body?.string() ?: return@use null
                        if (!xml.contains("p00NetworkControl", ignoreCase = true) && !xml.contains("Panasonic", ignoreCase = true)) {
                            return@use null
                        }
                        fun tag(n: String) = Regex("<$n>([^<]+)</$n>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
                        PanasonicDeviceInfo(
                            id = tag("UDN") ?: "panasonic-$host",
                            name = tag("friendlyName") ?: "Panasonic VIERA",
                            model = tag("modelName") ?: "Panasonic VIERA",
                            os = "VIERA",
                            port = port,
                        )
                    }
                }.getOrNull()
            }
    }
}

// MARK: - Vestel Smart Center (HTTP XML :56789)

data class VestelDeviceInfo(val id: String, val name: String, val model: String, val port: Int = 56789)

class VestelTvClient(val host: String, val port: Int = 56789) {
    private val client = OkHttpLanClient.sessionClient()

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val code = mapKeyCode(command) ?: return@withContext
        val xml = """<?xml version="1.0"?><remote><key code="$code"/></remote>"""
        val req = Request.Builder()
            .url("http://$host:$port/apps/vr/remote")
            .post(xml.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Vestel TV returned HTTP ${resp.code}")
        }
    }

    companion object {
        fun mapKeyCode(command: String): Int? = when (command) {
            "up" -> 1020
            "down" -> 1019
            "left" -> 1021
            "right" -> 1022
            "select" -> 1053
            "menu" -> 1010
            "home" -> 1048
            "play_pause", "play" -> 1025
            "pause" -> 1049
            "volume_up" -> 1016
            "volume_down" -> 1017
            "mute" -> 1013
            "turn_off", "turn_on" -> 1012
            "input_source" -> 1056
            "channel_up" -> 1032
            "channel_down" -> 1033
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 56789, timeoutMs: Long = 1_200): VestelDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val probe = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$port/dd.xml").get().build()
                    probe.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val xml = resp.body?.string() ?: return@use null
                        if (!xml.contains("Vestel", ignoreCase = true) && !xml.contains("MB", ignoreCase = true)) return@use null
                        fun tag(n: String) = Regex("<$n>([^<]+)</$n>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
                        VestelDeviceInfo(
                            id = tag("UDN") ?: "vestel-$host",
                            name = tag("friendlyName") ?: "Vestel Smart TV",
                            model = tag("modelName") ?: "Vestel Smart TV",
                            port = port,
                        )
                    }
                }.getOrNull()
            }
    }
}

// MARK: - Sharp Aquos (ASCII TCP :10002)

data class SharpDeviceInfo(val id: String, val name: String, val model: String, val port: Int = 10002)

class SharpAquosClient(val host: String, val port: Int = 10002) {
    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val raw = mapCommand(command) ?: return@withContext
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 2_500)
            sock.soTimeout = 2_500
            sock.getOutputStream().write("$raw\r".toByteArray(Charsets.US_ASCII))
            sock.getOutputStream().flush()
            runCatching { BufferedReader(InputStreamReader(sock.getInputStream())).readLine() }
        }
    }

    companion object {
        fun mapCommand(command: String): String? = when (command) {
            "turn_on" -> "POWR1   "
            "turn_off" -> "POWR0   "
            "mute" -> "MUTE0   "
            "up" -> "RCKY41  "
            "down" -> "RCKY42  "
            "left" -> "RCKY43  "
            "right" -> "RCKY44  "
            "select" -> "RCKY40  "
            "menu" -> "RCKY45  "
            "exit" -> "RCKY46  "
            "volume_up" -> "RCKY33  "
            "volume_down" -> "RCKY32  "
            "channel_up" -> "CHUP1   "
            "channel_down" -> "CHDW1   "
            "hdmi1" -> "IAVD1   "
            "hdmi2" -> "IAVD2   "
            "hdmi3" -> "IAVD3   "
            "hdmi4" -> "IAVD4   "
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 10002, timeoutMs: Int = 1_200): SharpDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(host, port), timeoutMs)
                        sock.soTimeout = timeoutMs
                        sock.getOutputStream().write("POWR?   \r".toByteArray(Charsets.US_ASCII))
                        sock.getOutputStream().flush()
                        val line = BufferedReader(InputStreamReader(sock.getInputStream())).readLine()?.trim()
                        if (line != null && (line == "0" || line == "1" || line == "OK" || line == "ERR" || line.contains("Login", ignoreCase = true))) {
                            SharpDeviceInfo("sharp-$host", "Sharp Aquos ($host)", "Sharp Aquos TV", port)
                        } else null
                    }
                }.getOrNull()
            }
    }
}

// MARK: - Hisense VIDAA (SSDP + MQTTS :36669)

data class HisenseDeviceInfo(val id: String, val name: String, val model: String, val port: Int = 36669)

object HisenseVidaaDiscovery {
    fun parseSsdpDescriptionXml(xml: String, host: String): HisenseDeviceInfo? {
        if (!xml.contains("Hisense", ignoreCase = true) && !xml.contains("VIDAA", ignoreCase = true)) return null
        fun tag(n: String) = Regex("<$n>([^<]+)</$n>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()
        return HisenseDeviceInfo(
            id = tag("UDN") ?: "hisense-$host",
            name = tag("friendlyName") ?: "Hisense VIDAA TV",
            model = tag("modelName") ?: "Hisense VIDAA",
        )
    }
}
