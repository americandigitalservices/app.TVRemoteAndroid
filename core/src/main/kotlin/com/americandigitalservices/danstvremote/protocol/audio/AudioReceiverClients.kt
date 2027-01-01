package com.americandigitalservices.danstvremote.protocol.audio

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVDevice
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class AudioReceiverDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String,
    val platform: TVPlatform,
    val port: Int,
    val macAddress: String? = null,
)

private fun extractXmlTag(tag: String, xml: String): String? {
    val open = "<$tag>"
    val close = "</$tag>"
    val startIdx = xml.indexOf(open, ignoreCase = true)
    if (startIdx < 0) return null
    val contentStart = startIdx + open.length
    val endIdx = xml.indexOf(close, contentStart, ignoreCase = true)
    if (endIdx < 0) return null
    return xml.substring(contentStart, endIdx).trim().ifEmpty { null }
}

private fun httpGetText(url: String, timeoutMs: Long = 2_500L): String? = runCatching {
    val client = OkHttpLanClient.probeClient(timeoutMs)
    val req = Request.Builder().url(url).get().build()
    client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) null else resp.body?.string()
    }
}.getOrNull()

// MARK: - 1. Denon / Marantz AVR & HEOS (HTTP :8080/:80 + TCP :23)

class DenonMarantzClient(
    private val host: String,
    private val port: Int = 8080,
) {
    private var localMuted = false
    private var inputIndex = 0

    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        val avrCmd = when (command) {
            "mute" -> {
                val cur = queryMuteState() ?: localMuted
                localMuted = !cur
                if (localMuted) "MUON" else "MUOFF"
            }
            "input_source" -> {
                val c = INPUT_CYCLE[inputIndex % INPUT_CYCLE.size]
                inputIndex++
                c
            }
            else -> mapCommandToAvrCode(command) ?: return@withContext
        }

        if (sendHttpAppDirect(avrCmd)) return@withContext
        sendTelnetCommand(avrCmd)
    }

    private fun queryMuteState(): Boolean? {
        val ports = if (port == 80) listOf(80, 8080) else listOf(port, 80)
        for (p in ports) {
            val xml = httpGetText("http://$host:$p/goform/formMainZone_MainZoneXmlStatusLite.xml") ?: continue
            val muteBlock = extractXmlTag("Mute", xml) ?: continue
            val v = extractXmlTag("value", muteBlock) ?: muteBlock
            return v.equals("on", ignoreCase = true)
        }
        return null
    }

    private fun sendHttpAppDirect(cmd: String): Boolean {
        val encoded = URLEncoder.encode(cmd, "UTF-8").replace("+", "%20")
        val ports = if (port == 80) listOf(80, 8080) else listOf(port, 80)
        for (p in ports) {
            val ok = runCatching {
                val req = Request.Builder()
                    .url("http://$host:$p/goform/formiPhoneAppDirect.xml?$encoded")
                    .get()
                    .build()
                OkHttpLanClient.probeClient(2_500L).newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun sendTelnetCommand(cmd: String) {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, 23), 2_000)
            sock.soTimeout = 2_000
            sock.getOutputStream().write("$cmd\r".toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
        }
    }

    companion object {
        private val INPUT_CYCLE = listOf("SITV", "SICBL/SAT", "SIBD", "SIGAME", "SIMPLAY", "SIBT")

        fun mapCommandToAvrCode(command: String): String? = when (command) {
            "turn_on" -> "PWON"
            "turn_off" -> "PWSTANDBY"
            "volume_up" -> "MVUP"
            "volume_down" -> "MVDOWN"
            "hdmi_1" -> "SICBL/SAT"
            "hdmi_2" -> "SIDVD"
            "hdmi_3" -> "SIBD"
            "hdmi_4" -> "SIGAME"
            "tv_input" -> "SITV"
            "up" -> "MNCUP"
            "down" -> "MNCDN"
            "left" -> "MNCLT"
            "right" -> "MNCRT"
            "select" -> "MNENT"
            "menu", "exit" -> "MNRTN"
            "home", "settings_menu" -> "MNMEN ON"
            "play", "play_pause" -> "NS9A"
            "pause" -> "NS9B"
            "stop" -> "NS9C"
            "skip_forward", "next" -> "NS9D"
            "skip_backward", "previous" -> "NS9E"
            else -> null
        }

        fun parseSsdpOrDeviceXml(xml: String, host: String, port: Int = 8080): AudioReceiverDeviceInfo? {
            val match = xml.contains("Denon", ignoreCase = true) ||
                xml.contains("Marantz", ignoreCase = true) ||
                xml.contains("HEOS", ignoreCase = true) ||
                xml.contains("<Device_Info>", ignoreCase = true) ||
                xml.contains("<MasterVolume>", ignoreCase = true)
            if (!match) return null
            val brand = if (xml.contains("Marantz", ignoreCase = true)) "Marantz" else "Denon"
            val name = extractXmlTag("FriendlyName", xml)
                ?: extractXmlTag("ModelName", xml)
                ?: "$brand AVR"
            val model = extractXmlTag("ModelName", xml) ?: "$brand AVR"
            val mac = extractXmlTag("MacAddress", xml)
            val id = extractXmlTag("UDN", xml) ?: mac?.let { "denon-$it" } ?: "denon-$host"
            return AudioReceiverDeviceInfo(
                id = id,
                name = name,
                model = model,
                os = "$brand AVR / HEOS",
                platform = TVPlatform.DENON_MARANTZ,
                port = port,
                macAddress = mac,
            )
        }

        suspend fun probe(
            host: String,
            ssdpLocations: Set<String> = emptySet(),
            timeoutMs: Long = 1_400L,
        ): AudioReceiverDeviceInfo? = withContext(Dispatchers.IO) {
            for (loc in ssdpLocations) {
                val xml = httpGetText(loc, timeoutMs) ?: continue
                val parsed = parseSsdpOrDeviceXml(xml, host)
                if (parsed != null) return@withContext parsed
            }
            val urls = listOf(
                "http://$host:8080/goform/Deviceinfo.xml" to 8080,
                "http://$host/goform/formMainZone_MainZoneXmlStatusLite.xml" to 80,
                "http://$host:8080/goform/formMainZone_MainZoneXmlStatusLite.xml" to 8080,
            )
            for ((url, p) in urls) {
                val xml = httpGetText(url, timeoutMs) ?: continue
                val parsed = parseSsdpOrDeviceXml(xml, host, p)
                if (parsed != null) return@withContext parsed
            }
            null
        }
    }
}

// MARK: - 2. Yamaha MusicCast / YXC (HTTP JSON :80)

class YamahaMusicCastClient(
    private val host: String,
    private val port: Int = 80,
) {
    private var localMuted = false
    private var inputIndex = 0

    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        val path = when (command) {
            "mute" -> {
                val cur = queryMuteState() ?: localMuted
                localMuted = !cur
                "/YamahaExtendedControl/v1/main/setMute?enable=$localMuted"
            }
            "input_source" -> {
                val inp = INPUT_CYCLE[inputIndex % INPUT_CYCLE.size]
                inputIndex++
                "/YamahaExtendedControl/v1/main/setInput?input=$inp"
            }
            else -> mapCommandToYxcPath(command) ?: return@withContext
        }
        val req = Request.Builder().url("http://$host:$port$path").get().build()
        OkHttpLanClient.probeClient(2_500L).newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Yamaha HTTP ${resp.code}")
        }
    }

    private fun queryMuteState(): Boolean? = runCatching {
        val text = httpGetText("http://$host:$port/YamahaExtendedControl/v1/main/getStatus") ?: return null
        val obj = Json.parseToJsonElement(text).jsonObject
        obj["mute"]?.jsonPrimitive?.booleanOrNull
    }.getOrNull()

    companion object {
        private val INPUT_CYCLE = listOf("tv", "hdmi1", "hdmi2", "hdmi3", "optical1", "bluetooth", "airplay")

        fun mapCommandToYxcPath(command: String): String? = when (command) {
            "turn_on" -> "/YamahaExtendedControl/v1/main/setPower?power=on"
            "turn_off" -> "/YamahaExtendedControl/v1/main/setPower?power=standby"
            "volume_up" -> "/YamahaExtendedControl/v1/main/setVolume?volume=up&step=3"
            "volume_down" -> "/YamahaExtendedControl/v1/main/setVolume?volume=down&step=3"
            "hdmi_1" -> "/YamahaExtendedControl/v1/main/setInput?input=hdmi1"
            "hdmi_2" -> "/YamahaExtendedControl/v1/main/setInput?input=hdmi2"
            "hdmi_3" -> "/YamahaExtendedControl/v1/main/setInput?input=hdmi3"
            "hdmi_4" -> "/YamahaExtendedControl/v1/main/setInput?input=hdmi4"
            "tv_input" -> "/YamahaExtendedControl/v1/main/setInput?input=tv"
            "play" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=play"
            "pause" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=pause"
            "play_pause" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=play_pause"
            "stop" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=stop"
            "skip_forward", "next" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=next"
            "skip_backward", "previous" -> "/YamahaExtendedControl/v1/netusb/setPlayback?playback=previous"
            else -> null
        }

        fun parseDeviceInfoJson(jsonText: String, host: String, port: Int = 80): AudioReceiverDeviceInfo? = runCatching {
            val obj = Json.parseToJsonElement(jsonText).jsonObject
            if (obj["response_code"]?.jsonPrimitive?.intOrNull != 0) return null
            val model = obj["model_name"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (model.isEmpty()) return null
            val devId = obj["device_id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: host
            val apiVer = obj["api_version"]?.jsonPrimitive?.doubleOrNull?.let { String.format("%.2f", it) } ?: "YXC"
            AudioReceiverDeviceInfo(
                id = "yamaha-$devId",
                name = "Yamaha $model",
                model = model,
                os = "MusicCast $apiVer",
                platform = TVPlatform.YAMAHA,
                port = port,
            )
        }.getOrNull()

        suspend fun probe(host: String, port: Int = 80, timeoutMs: Long = 1_400L): AudioReceiverDeviceInfo? =
            withContext(Dispatchers.IO) {
                val text = httpGetText("http://$host:$port/YamahaExtendedControl/v1/system/getDeviceInfo", timeoutMs)
                    ?: return@withContext null
                parseDeviceInfoJson(text, host, port)
            }
    }
}

// MARK: - 3. Sonos Soundbars & Speakers (UPnP / SOAP :1400)

class SonosClient(
    private val host: String,
    private val port: Int = 1400,
    private val rinconId: String? = null,
) {
    private var localMuted = false
    private var localPlaying = true

    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        val rcService = "urn:schemas-upnp-org:service:RenderingControl:1"
        val rcPath = "/MediaRenderer/RenderingControl/Control"
        val avService = "urn:schemas-upnp-org:service:AVTransport:1"
        val avPath = "/MediaRenderer/AVTransport/Control"

        when (command) {
            "volume_up" -> postSoap(rcPath, rcService, "SetRelativeVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel><Adjustment>3</Adjustment>")
            "volume_down" -> postSoap(rcPath, rcService, "SetRelativeVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel><Adjustment>-3</Adjustment>")
            "mute" -> {
                val cur = queryMute() ?: localMuted
                localMuted = !cur
                postSoap(rcPath, rcService, "SetMute",
                    "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>${if (localMuted) "1" else "0"}</DesiredMute>")
            }
            "play" -> {
                localPlaying = true
                postSoap(avPath, avService, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
            }
            "pause" -> {
                localPlaying = false
                postSoap(avPath, avService, "Pause", "<InstanceID>0</InstanceID>")
            }
            "play_pause" -> {
                val state = queryTransportState()
                val shouldPause = if (state != null) state == "PLAYING" else localPlaying
                localPlaying = !shouldPause
                if (shouldPause) {
                    postSoap(avPath, avService, "Pause", "<InstanceID>0</InstanceID>")
                } else {
                    postSoap(avPath, avService, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
                }
            }
            "stop" -> {
                localPlaying = false
                postSoap(avPath, avService, "Stop", "<InstanceID>0</InstanceID>")
            }
            "skip_forward", "next" -> postSoap(avPath, avService, "Next", "<InstanceID>0</InstanceID>")
            "skip_backward", "previous" -> postSoap(avPath, avService, "Previous", "<InstanceID>0</InstanceID>")
            "tv_input", "hdmi_1", "input_source" -> {
                if (rinconId != null && rinconId.startsWith("RINCON_")) {
                    val uri = "x-sonos-htastream:$rinconId:spdif"
                    postSoap(avPath, avService, "SetAVTransportURI",
                        "<InstanceID>0</InstanceID><CurrentURI>$uri</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>")
                }
            }
        }
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo? = withContext(Dispatchers.IO) {
        val avService = "urn:schemas-upnp-org:service:AVTransport:1"
        val avPath = "/MediaRenderer/AVTransport/Control"
        val state = queryTransportState()
        val xml = runCatching {
            postSoap(avPath, avService, "GetPositionInfo", "<InstanceID>0</InstanceID>")
        }.getOrNull() ?: return@withContext null
        val uri = extractXmlTag("TrackURI", xml).orEmpty()
        val title = if (uri.contains("x-sonos-htastream")) {
            "TV Audio (HDMI-ARC / Optical)"
        } else {
            val meta = extractXmlTag("TrackMetaData", xml).orEmpty()
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            extractXmlTag("dc:title", meta)
        }
        val deviceState = when (state) {
            "PLAYING" -> "playing"
            "PAUSED_PLAYBACK" -> "paused"
            "STOPPED" -> "idle"
            else -> null
        }
        NowPlayingInfo(
            connected = true,
            title = title,
            mediaType = "audio",
            deviceState = deviceState,
            appName = "Sonos",
        )
    }

    private fun queryMute(): Boolean? = runCatching {
        val xml = postSoap(
            "/MediaRenderer/RenderingControl/Control",
            "urn:schemas-upnp-org:service:RenderingControl:1",
            "GetMute",
            "<InstanceID>0</InstanceID><Channel>Master</Channel>",
        )
        extractXmlTag("CurrentMute", xml) == "1"
    }.getOrNull()

    private fun queryTransportState(): String? = runCatching {
        val xml = postSoap(
            "/MediaRenderer/AVTransport/Control",
            "urn:schemas-upnp-org:service:AVTransport:1",
            "GetTransportInfo",
            "<InstanceID>0</InstanceID>",
        )
        extractXmlTag("CurrentTransportState", xml)
    }.getOrNull()

    private fun postSoap(path: String, service: String, action: String, body: String): String {
        val xml = buildSoapEnvelope(service, action, body)
        val req = Request.Builder()
            .url("http://$host:$port$path")
            .header("SOAPACTION", "\"$service#$action\"")
            .post(xml.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        OkHttpLanClient.probeClient(2_500L).newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Sonos SOAP $action HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        fun buildSoapEnvelope(service: String, action: String, body: String): String =
            """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$action xmlns:u="$service">$body</u:$action>
  </s:Body>
</s:Envelope>"""

        fun parseDeviceDescriptionXml(xml: String, host: String, port: Int = 1400): AudioReceiverDeviceInfo? {
            if (!xml.contains("Sonos", ignoreCase = true)) return null
            val room = extractXmlTag("roomName", xml)
            val friendly = extractXmlTag("friendlyName", xml)
            val model = extractXmlTag("modelName", xml) ?: "Sonos"
            val display = room?.let { "$it (Sonos)" } ?: friendly ?: model
            val udn = extractXmlTag("UDN", xml)?.removePrefix("uuid:") ?: "sonos-$host"
            val sw = extractXmlTag("softwareVersion", xml) ?: "Sonos"
            val mac = extractXmlTag("MACAddress", xml)
            return AudioReceiverDeviceInfo(
                id = udn,
                name = display,
                model = model,
                os = "Sonos $sw",
                platform = TVPlatform.SONOS,
                port = port,
                macAddress = mac,
            )
        }

        suspend fun probe(host: String, port: Int = 1400, timeoutMs: Long = 1_400L): AudioReceiverDeviceInfo? =
            withContext(Dispatchers.IO) {
                val xml = httpGetText("http://$host:$port/xml/device_description.xml", timeoutMs)
                    ?: return@withContext null
                parseDeviceDescriptionXml(xml, host, port)
            }
    }
}

// MARK: - 4. Onkyo / Pioneer / Integra eISCP (TCP :60128)

class OnkyoPioneerClient(
    private val host: String,
    private val port: Int = 60128,
) {
    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        val code = mapCommandToEiscp(command) ?: return@withContext
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 2_000)
            sock.soTimeout = 2_000
            sock.getOutputStream().write(buildEiscpPacket(code))
            sock.getOutputStream().flush()
        }
    }

    companion object {
        fun buildEiscpPacket(command: String): ByteArray {
            val payload = "!1$command\r".toByteArray(Charsets.UTF_8)
            val buf = ByteBuffer.allocate(16 + payload.size).order(ByteOrder.BIG_ENDIAN)
            buf.put("ISCP".toByteArray(Charsets.US_ASCII))
            buf.putInt(16)
            buf.putInt(payload.size)
            buf.put(byteArrayOf(0x01, 0x00, 0x00, 0x00))
            buf.put(payload)
            return buf.array()
        }

        fun parseEcnResponse(raw: String, host: String, defaultPort: Int = 60128): AudioReceiverDeviceInfo? {
            val idx = raw.indexOf("ECN")
            if (idx < 0) return null
            val body = raw.substring(idx + 3).trim { it <= ' ' }
            val parts = body.split("/")
            val model = parts.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
            val port = parts.getOrNull(1)?.toIntOrNull() ?: defaultPort
            val mac = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
            val brand = if (model.uppercase().startsWith("VSX") || model.uppercase().startsWith("SC-")) "Pioneer" else "Onkyo"
            return AudioReceiverDeviceInfo(
                id = "eiscp-${mac ?: host}",
                name = "$brand $model",
                model = model,
                os = "eISCP AVR",
                platform = TVPlatform.ONKYO_PIONEER,
                port = port,
                macAddress = mac,
            )
        }

        fun mapCommandToEiscp(command: String): String? = when (command) {
            "turn_on" -> "PWR01"
            "turn_off" -> "PWR00"
            "volume_up" -> "MVLUP"
            "volume_down" -> "MVLDOWN"
            "mute" -> "AMTTG"
            "hdmi_1" -> "SLI10"
            "hdmi_2" -> "SLI01"
            "hdmi_3" -> "SLI02"
            "hdmi_4" -> "SLI03"
            "tv_input" -> "SLI12"
            "input_source" -> "SLIUP"
            "up" -> "OSDUP"
            "down" -> "OSDDOWN"
            "left" -> "OSDLEFT"
            "right" -> "OSDRIGHT"
            "select" -> "OSDENTER"
            "menu", "exit" -> "OSDEXIT"
            "home", "settings_menu" -> "OSDMENU"
            "play", "play_pause" -> "NTCPLAY"
            "pause" -> "NTCPAUSE"
            "stop" -> "NTCSTOP"
            "skip_forward", "next" -> "NTCTRUP"
            "skip_backward", "previous" -> "NTCTRDN"
            else -> null
        }

        suspend fun probe(host: String, port: Int = 60128, timeoutMs: Int = 1_400): AudioReceiverDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(host, port), timeoutMs)
                        sock.soTimeout = 700
                        sock.getOutputStream().write(buildEiscpPacket("ECNQSTN"))
                        sock.getOutputStream().flush()
                        val buf = ByteArray(512)
                        val n = runCatching { sock.getInputStream().read(buf) }.getOrDefault(-1)
                        if (n > 0) {
                            val text = String(buf, 0, n, Charsets.UTF_8)
                            parseEcnResponse(text, host, port)?.let { return@use it }
                        }
                        AudioReceiverDeviceInfo(
                            id = "eiscp-$host",
                            name = "Onkyo / Pioneer AVR ($host)",
                            model = "eISCP Receiver",
                            os = "eISCP AVR",
                            platform = TVPlatform.ONKYO_PIONEER,
                            port = port,
                        )
                    }
                }.getOrNull()
            }
    }
}

// MARK: - 5. Samsung Wi-Fi Soundbar (WAM HTTP XML :55001 / :56001)

class SamsungSoundbarClient(
    private val host: String,
    private val port: Int = 55001,
) {
    private var localVolume = 15
    private var localMuted = false
    private var inputIndex = 0

    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        when (command) {
            "volume_up" -> {
                val cur = queryVolume() ?: localVolume
                localVolume = (cur + 2).coerceAtMost(100)
                sendUic("""<name>SetVolume</name><p type="dec" name="volume" val="$localVolume"/>""")
            }
            "volume_down" -> {
                val cur = queryVolume() ?: localVolume
                localVolume = (cur - 2).coerceAtLeast(0)
                sendUic("""<name>SetVolume</name><p type="dec" name="volume" val="$localVolume"/>""")
            }
            "mute" -> {
                val cur = queryMute() ?: localMuted
                localMuted = !cur
                sendUic("""<name>SetMute</name><p type="str" name="mute" val="${if (localMuted) "on" else "off"}"/>""")
            }
            "play", "play_pause" ->
                sendUic("""<name>SetPlaybackControl</name><p type="str" name="playbackcontrol" val="play"/>""")
            "pause" ->
                sendUic("""<name>SetPlaybackControl</name><p type="str" name="playbackcontrol" val="pause"/>""")
            "hdmi_1" -> sendUic("""<name>SetFunc</name><p type="str" name="function" val="hdmi1"/>""")
            "hdmi_2" -> sendUic("""<name>SetFunc</name><p type="str" name="function" val="hdmi2"/>""")
            "tv_input" -> sendUic("""<name>SetFunc</name><p type="str" name="function" val="optical"/>""")
            "input_source" -> {
                val fn = INPUT_CYCLE[inputIndex % INPUT_CYCLE.size]
                inputIndex++
                sendUic("""<name>SetFunc</name><p type="str" name="function" val="$fn"/>""")
            }
        }
    }

    private fun queryVolume(): Int? = runCatching {
        val xml = sendUic("<name>GetVolume</name>")
        extractXmlTag("volume", xml)?.toIntOrNull()
    }.getOrNull()

    private fun queryMute(): Boolean? = runCatching {
        val xml = sendUic("<name>GetMute</name>")
        val s = extractXmlTag("mute", xml) ?: return null
        s.equals("on", ignoreCase = true) || s == "1"
    }.getOrNull()

    private fun sendUic(rawXml: String): String {
        val encoded = encodeUicCommand(rawXml)
        val req = Request.Builder().url("http://$host:$port/UIC?cmd=$encoded").get().build()
        OkHttpLanClient.probeClient(2_500L).newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Samsung Soundbar HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        private val INPUT_CYCLE = listOf("optical", "hdmi1", "hdmi2", "bt", "wifi")

        fun encodeUicCommand(rawXml: String): String = rawXml
            .replace(" ", "%20")
            .replace("<", "%3C")
            .replace(">", "%3E")
            .replace("\"", "%22")

        fun parseSpkNameXml(xml: String, host: String, port: Int = 55001): AudioReceiverDeviceInfo? {
            if (!xml.contains("<UIC>", ignoreCase = true) && !xml.contains("spkname", ignoreCase = true)) {
                return null
            }
            val raw = extractXmlTag("spkname", xml) ?: "Samsung Soundbar"
            val clean = raw.replace("<![CDATA[", "").replace("]]>", "").trim()
            return AudioReceiverDeviceInfo(
                id = "samsung-sb-$host",
                name = clean.ifEmpty { "Samsung Soundbar" },
                model = "Samsung Wi-Fi Soundbar",
                os = "Samsung WAM",
                platform = TVPlatform.SAMSUNG_SOUNDBAR,
                port = port,
            )
        }

        suspend fun probe(host: String, port: Int = 55001, timeoutMs: Long = 1_400L): AudioReceiverDeviceInfo? =
            withContext(Dispatchers.IO) {
                val ports = if (port == 56001) listOf(56001, 55001) else listOf(port, 56001)
                val cmd = encodeUicCommand("<name>GetSpkName</name>")
                for (p in ports) {
                    val xml = httpGetText("http://$host:$p/UIC?cmd=$cmd", timeoutMs) ?: continue
                    parseSpkNameXml(xml, host, p)?.let { return@withContext it }
                }
                null
            }
    }
}

// MARK: - 6. LG Wi-Fi Soundbar (Temescal AES-256-CBC TCP :9741)

class LgSoundbarClient(
    private val host: String,
    private val port: Int = 9741,
) {
    private var localVolume = 15
    private var localMuted = false
    private var funcIndex = 0

    suspend fun sendCommand(command: String): Unit = withContext(Dispatchers.IO) {
        val payload = when (command) {
            "volume_up" -> {
                val cur = querySpeakerState()?.first ?: localVolume
                localVolume = (cur + 2).coerceAtMost(100)
                """{"cmd":"set","data":{"i_vol":$localVolume},"msg":"SPK_LIST_VIEW_INFO"}"""
            }
            "volume_down" -> {
                val cur = querySpeakerState()?.first ?: localVolume
                localVolume = (cur - 2).coerceAtLeast(0)
                """{"cmd":"set","data":{"i_vol":$localVolume},"msg":"SPK_LIST_VIEW_INFO"}"""
            }
            "mute" -> {
                val cur = querySpeakerState()?.second ?: localMuted
                localMuted = !cur
                """{"cmd":"set","data":{"b_mute":$localMuted},"msg":"SPK_LIST_VIEW_INFO"}"""
            }
            "turn_on" -> """{"cmd":"set","data":{"b_powerstatus":true},"msg":"SPK_LIST_VIEW_INFO"}"""
            "turn_off" -> """{"cmd":"set","data":{"b_powerstatus":false},"msg":"SPK_LIST_VIEW_INFO"}"""
            "tv_input" -> """{"cmd":"set","data":{"i_curr_func":19},"msg":"FUNC_VIEW_INFO"}"""
            "hdmi_1" -> """{"cmd":"set","data":{"i_curr_func":6},"msg":"FUNC_VIEW_INFO"}"""
            "hdmi_2" -> """{"cmd":"set","data":{"i_curr_func":13},"msg":"FUNC_VIEW_INFO"}"""
            "input_source" -> {
                val fn = FUNC_CYCLE[funcIndex % FUNC_CYCLE.size]
                funcIndex++
                """{"cmd":"set","data":{"i_curr_func":$fn},"msg":"FUNC_VIEW_INFO"}"""
            }
            else -> return@withContext
        }
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 2_000)
            sock.soTimeout = 2_000
            sock.getOutputStream().write(encryptPacket(payload))
            sock.getOutputStream().flush()
        }
    }

    private fun querySpeakerState(): Pair<Int, Boolean>? = runCatching {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 1_500)
            sock.soTimeout = 1_000
            sock.getOutputStream().write(encryptPacket("""{"cmd":"get","msg":"SPK_LIST_VIEW_INFO"}"""))
            sock.getOutputStream().flush()
            val inp = sock.getInputStream()
            val hdr = ByteArray(5)
            if (readFully(inp, hdr) < 5 || hdr[0] != 0x10.toByte()) return null
            val len = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.BIG_ENDIAN).int
            if (len <= 0 || len > 65536) return null
            val cipher = ByteArray(len)
            if (readFully(inp, cipher) < len) return null
            val json = decryptPayload(cipher) ?: return null
            val data = Json.parseToJsonElement(json).jsonObject["data"]?.jsonObject ?: return null
            Pair(
                data["i_vol"]?.jsonPrimitive?.intOrNull ?: localVolume,
                data["b_mute"]?.jsonPrimitive?.booleanOrNull ?: localMuted,
            )
        }
    }.getOrNull()

    companion object {
        private val FUNC_CYCLE = listOf(19, 4, 6, 13, 1, 0)
        private val AES_KEY = "T^&*J%^7tr~4^%^&I(o%^!jIJ__+a0 k".toByteArray(Charsets.UTF_8) // 32 bytes
        private val AES_IV = "'%^Ur7gy\$~t+f)%@".toByteArray(Charsets.UTF_8) // 16 bytes

        fun encryptPacket(json: String): ByteArray {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(AES_KEY, "AES"), IvParameterSpec(AES_IV))
            val encrypted = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
            val out = ByteArrayOutputStream(5 + encrypted.size)
            out.write(0x10)
            val lenBuf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(encrypted.size).array()
            out.write(lenBuf)
            out.write(encrypted)
            return out.toByteArray()
        }

        fun decryptPayload(cipherBytes: ByteArray): String? = runCatching {
            if (cipherBytes.isEmpty() || cipherBytes.size % 16 != 0) return null
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(AES_KEY, "AES"), IvParameterSpec(AES_IV))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()

        private fun readFully(inp: java.io.InputStream, dest: ByteArray): Int {
            var offset = 0
            while (offset < dest.size) {
                val n = inp.read(dest, offset, dest.size - offset)
                if (n < 0) break
                offset += n
            }
            return offset
        }

        suspend fun probe(host: String, port: Int = 9741, timeoutMs: Int = 1_400): AudioReceiverDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { sock ->
                        sock.connect(InetSocketAddress(host, port), timeoutMs)
                        sock.soTimeout = 900
                        sock.getOutputStream().write(encryptPacket("""{"cmd":"get","msg":"SPK_LIST_VIEW_INFO"}"""))
                        sock.getOutputStream().flush()
                        val inp = sock.getInputStream()
                        val hdr = ByteArray(5)
                        if (readFully(inp, hdr) == 5 && hdr[0] == 0x10.toByte()) {
                            val len = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.BIG_ENDIAN).int
                            if (len in 1..65536) {
                                val cipher = ByteArray(len)
                                if (readFully(inp, cipher) == len) {
                                    val json = decryptPayload(cipher)
                                    val data = json?.let { Json.parseToJsonElement(it).jsonObject["data"]?.jsonObject }
                                    if (data != null) {
                                        val name = data["s_user_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "LG Soundbar"
                                        val mac = data["s_mac"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                                        return@use AudioReceiverDeviceInfo(
                                            id = "lg-sb-${mac ?: host}",
                                            name = name,
                                            model = "LG Wi-Fi Soundbar",
                                            os = "LG Soundbar",
                                            platform = TVPlatform.LG_SOUNDBAR,
                                            port = port,
                                            macAddress = mac,
                                        )
                                    }
                                }
                            }
                        }
                        AudioReceiverDeviceInfo(
                            id = "lg-sb-$host",
                            name = "LG Soundbar ($host)",
                            model = "LG Wi-Fi Soundbar",
                            os = "LG Soundbar",
                            platform = TVPlatform.LG_SOUNDBAR,
                            port = port,
                        )
                    }
                }.getOrNull()
            }
    }
}

// MARK: - Unified Audio / AVR Dispatcher

object AudioDeviceDispatcher {
    suspend fun sendCommand(command: String, device: TVDevice) {
        when (device.platform) {
            TVPlatform.DENON_MARANTZ ->
                DenonMarantzClient(device.address, if (device.servicePort > 0) device.servicePort else 8080).sendCommand(command)
            TVPlatform.YAMAHA ->
                YamahaMusicCastClient(device.address, if (device.servicePort > 0) device.servicePort else 80).sendCommand(command)
            TVPlatform.SONOS ->
                SonosClient(device.address, if (device.servicePort > 0) device.servicePort else 1400, device.id).sendCommand(command)
            TVPlatform.ONKYO_PIONEER ->
                OnkyoPioneerClient(device.address, if (device.servicePort > 0) device.servicePort else 60128).sendCommand(command)
            TVPlatform.SAMSUNG_SOUNDBAR ->
                SamsungSoundbarClient(device.address, if (device.servicePort > 0) device.servicePort else 55001).sendCommand(command)
            TVPlatform.LG_SOUNDBAR ->
                LgSoundbarClient(device.address, if (device.servicePort > 0) device.servicePort else 9741).sendCommand(command)
            else -> Unit
        }
    }
}
