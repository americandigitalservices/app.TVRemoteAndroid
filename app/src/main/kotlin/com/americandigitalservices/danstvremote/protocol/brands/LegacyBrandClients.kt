package com.americandigitalservices.danstvremote.protocol.brands

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungSmartCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

// MARK: - Philips JointSpace (HTTP :1925 v1–v5 & HTTPS :1926 v6 / Titan OS Digest Auth + PIN Pairing)

data class PhilipsDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String,
    val port: Int,
    val requiresPairing: Boolean = port == 1926,
)

class PhilipsTvClient(val host: String, val port: Int = 1925, val apiVersion: Int = if (port == 1926) 6 else 1) {
    private val client = OkHttpLanClient.sessionClient()
    private val useHttps = port == 1926
    private var digestUsername: String? = null
    private var digestPassword: String? = null
    private var pendingDeviceId: String? = null
    private var pendingAuthKey: String? = null
    private var pendingTimestamp: Long? = null

    fun configureCredentials(username: String?, password: String?) {
        digestUsername = username
        digestPassword = password
    }

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        val devId = "danstv_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val body = """{"scope":["read","write","control"],"device":{"device_name":"Dan's TV Remote","device_os":"Android","app_name":"Dan's TV Remote","type":"native","app_id":"danstvremote","id":"$devId"}}"""
        val (raw, status) = performRequest("POST", "/pair/request", body, authenticated = false)
        if (status !in 200..299) throw Exception("Philips pairing request failed (HTTP $status)")
        val obj = json.parseToJsonElement(raw).jsonObject
        val authKey = obj["auth_key"]?.jsonPrimitive?.contentOrNull
            ?: throw Exception("Philips TV did not return pairing challenge")
        pendingDeviceId = devId
        pendingAuthKey = authKey
        pendingTimestamp = obj["timestamp"]?.jsonPrimitive?.longOrNull ?: 0L
    }

    suspend fun finishPairing(pin: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val devId = pendingDeviceId ?: throw Exception("Pairing session expired")
        val authKey = pendingAuthKey ?: throw Exception("Pairing session expired")
        val ts = pendingTimestamp ?: 0L
        val cleanPin = pin.trim()
        val sig = computePairingSignature(ts, cleanPin) ?: throw Exception("Could not sign Philips PIN")

        digestUsername = devId
        digestPassword = authKey
        val body = """{"auth":{"auth_AppId":"1","pin":"$cleanPin","auth_timestamp":$ts,"auth_signature":"$sig"},"device":{"device_name":"Dan's TV Remote","device_os":"Android","app_name":"Dan's TV Remote","type":"native","app_id":"danstvremote","id":"$devId"}}"""
        val (_, status) = performRequest("POST", "/pair/grant", body, authenticated = true)
        if (status !in 200..299) {
            digestUsername = null
            digestPassword = null
            throw Exception("Philips TV rejected PIN (HTTP $status)")
        }
        devId to authKey
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val key = mapKey(command) ?: return@withContext
        val (_, status) = performRequest("POST", "/input/key", """{"key":"$key"}""", authenticated = useHttps)
        if (status == 401) throw Exception("Philips TV requires pairing")
        if (status !in 200..299) throw Exception("Philips JointSpace returned HTTP $status")
    }

    suspend fun fetchApps(): List<TVApp> = withContext(Dispatchers.IO) {
        runCatching {
            val (raw, status) = performRequest("GET", "/applications", null, authenticated = useHttps)
            if (status != 200) return@runCatching emptyList()
            val arr = json.parseToJsonElement(raw).jsonObject["applications"]?.jsonArray ?: return@runCatching emptyList()
            val seen = mutableSetOf<String>()
            arr.mapNotNull { el ->
                val o = el.jsonObject
                val id = o["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && seen.add(it) } ?: return@mapNotNull null
                TVApp(id = id, name = o["label"]?.jsonPrimitive?.contentOrNull ?: id)
            }.sortedBy { it.name.lowercase() }
        }.getOrDefault(emptyList())
    }

    suspend fun launchApp(appId: String) = withContext(Dispatchers.IO) {
        val body = """{"intent":{"component":{"packageName":"$appId","className":""},"action":"android.intent.action.MAIN"}}"""
        performRequest("POST", "/activities/launch", body, authenticated = useHttps)
    }

    private fun performRequest(method: String, relativePath: String, jsonBody: String?, authenticated: Boolean): Pair<String, Int> {
        val scheme = if (useHttps) "https" else "http"
        val fullUri = "/$apiVersion$relativePath"
        val url = "$scheme://$host:$port$fullUri"
        fun buildReq(authHeader: String?): Request = Request.Builder()
            .url(url)
            .apply {
                if (method == "POST") post((jsonBody ?: "").toRequestBody("application/json".toMediaType())) else get()
                if (authHeader != null) header("Authorization", authHeader)
            }.build()

        client.newCall(buildReq(null)).execute().use { resp ->
            val code = resp.code
            val bodyStr = resp.body?.string().orEmpty()
            if (code == 401 && authenticated && digestUsername != null && digestPassword != null) {
                val challenge = resp.header("WWW-Authenticate")
                val authHeader = challenge?.let {
                    buildDigestAuthorizationHeader(it, digestUsername!!, digestPassword!!, method, fullUri)
                }
                if (authHeader != null) {
                    client.newCall(buildReq(authHeader)).execute().use { resp2 ->
                        return resp2.body?.string().orEmpty() to resp2.code
                    }
                }
            }
            return bodyStr to code
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val PAIRING_SECRET_B64 =
            "ZmVay1EQVFOaZhwQ4Kv81ypLAZNczV9sG4KkseXWn1NEk6cXmPKO/MCa9sryslvLCFMnNe4Z4CPXzToowvhHvA=="

        fun computePairingSignature(timestamp: Long, pin: String): String? = runCatching {
            val secret = Base64.getDecoder().decode(PAIRING_SECRET_B64)
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
            Base64.getEncoder().encodeToString(mac.doFinal("$timestamp$pin".toByteArray(Charsets.UTF_8)))
        }.getOrNull()

        fun buildDigestAuthorizationHeader(
            wwwAuthenticate: String,
            username: String,
            password: String,
            method: String,
            uri: String,
            cnonce: String? = null,
            nc: String = "00000001",
        ): String? {
            val params = parseDigestChallenge(wwwAuthenticate)
            val realm = params["realm"] ?: return null
            val nonce = params["nonce"] ?: return null
            val qop = params["qop"]?.split(",")?.firstOrNull()?.trim()
            val opaque = params["opaque"]
            val clientNonce = cnonce ?: "%08x%08x".format(SecureRandom().nextInt(), SecureRandom().nextInt())

            val ha1 = md5Hex("$username:$realm:$password")
            val ha2 = md5Hex("${method.uppercase()}:$uri")
            val response = if (!qop.isNullOrEmpty()) {
                md5Hex("$ha1:$nonce:$nc:$clientNonce:$qop:$ha2")
            } else {
                md5Hex("$ha1:$nonce:$ha2")
            }
            val parts = mutableListOf(
                """username="$username"""",
                """realm="$realm"""",
                """nonce="$nonce"""",
                """uri="$uri"""",
                """response="$response"""",
            )
            if (!qop.isNullOrEmpty()) {
                parts.add("qop=$qop")
                parts.add("nc=$nc")
                parts.add("""cnonce="$clientNonce"""")
            }
            if (!opaque.isNullOrEmpty()) parts.add("""opaque="$opaque"""")
            return "Digest " + parts.joinToString(", ")
        }

        fun parseDigestChallenge(header: String): Map<String, String> {
            val body = header.removePrefix("Digest ").removePrefix("digest ")
            val out = linkedMapOf<String, String>()
            Regex("""(\w+)=(?:"([^"]*)"|([^,\s]+))""").findAll(body).forEach { m ->
                out[m.groupValues[1].lowercase()] = m.groupValues[2].ifEmpty { m.groupValues[3] }
            }
            return out
        }

        private fun md5Hex(input: String): String =
            MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        fun mapKey(command: String): String? = when (command) {
            "up" -> "CursorUp"
            "down" -> "CursorDown"
            "left" -> "CursorLeft"
            "right" -> "CursorRight"
            "select" -> "Confirm"
            "menu" -> "Back"
            "home" -> "Home"
            "home_hold", "settings_menu", "info" -> "Options"
            "play_pause" -> "PlayPause"
            "play" -> "Play"
            "pause" -> "Pause"
            "stop" -> "Stop"
            "skip_forward" -> "FastForward"
            "skip_backward", "rewind" -> "Rewind"
            "volume_up" -> "VolumeUp"
            "volume_down" -> "VolumeDown"
            "mute" -> "Mute"
            "turn_off", "turn_on" -> "Standby"
            "input_source" -> "Source"
            "channel_up" -> "ChannelStepUp"
            "channel_down" -> "ChannelStepDown"
            "channel_prev" -> "Previous"
            "guide" -> "TVGuide"
            "captions" -> "Subtitle"
            "exit" -> "Exit"
            "color_red" -> "RedColour"
            "color_green" -> "GreenColour"
            "color_yellow" -> "YellowColour"
            "color_blue" -> "BlueColour"
            "num_0" -> "Digit0"
            "num_1" -> "Digit1"
            "num_2" -> "Digit2"
            "num_3" -> "Digit3"
            "num_4" -> "Digit4"
            "num_5" -> "Digit5"
            "num_6" -> "Digit6"
            "num_7" -> "Digit7"
            "num_8" -> "Digit8"
            "num_9" -> "Digit9"
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, timeoutMs: Long = 1_400): PhilipsDeviceInfo? =
            withContext(Dispatchers.IO) {
                val probe = OkHttpLanClient.probeClient(timeoutMs)
                for ((scheme, port, ver) in listOf(Triple("https", 1926, 6), Triple("http", 1925, 6), Triple("http", 1925, 1))) {
                    val hit = runCatching {
                        val req = Request.Builder().url("$scheme://$host:$port/$ver/system").get().build()
                        probe.newCall(req).execute().use { resp ->
                            if (resp.code == 401 && port == 1926 && resp.header("WWW-Authenticate")?.contains("Digest", ignoreCase = true) == true) {
                                return@use PhilipsDeviceInfo("philips-$host", "Philips TV ($host)", "Philips Smart TV", "JointSpace v6", 1926, requiresPairing = true)
                            }
                            if (!resp.isSuccessful) return@use null
                            val obj = json.parseToJsonElement(resp.body?.string() ?: return@use null).jsonObject
                            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "Philips TV"
                            val model = obj["model"]?.jsonPrimitive?.contentOrNull ?: "Philips Smart TV"
                            val id = obj["serialnumber"]?.jsonPrimitive?.contentOrNull
                                ?: obj["serialnumber_encrypted"]?.jsonPrimitive?.contentOrNull
                                ?: "philips-$host"
                            PhilipsDeviceInfo(id, name, model, "JointSpace v$ver", port, requiresPairing = port == 1926)
                        }
                    }.getOrNull()
                    if (hit != null) return@withContext hit
                }
                null
            }
    }
}

// MARK: - Panasonic VIERA (UPnP SOAP :55000 Classic & 2018+ AES-128-CBC / HMAC-SHA256 Encrypted)

object PanasonicVieraCrypto {
    const val HMAC_KEY_MASK_HEX = "15C95AC2B08AA7EB4E228F811E34D04FA54BA7DCAC9879FA8ACDA3FC244F3854"

    data class SessionKeys(val iv: ByteArray, val aesKey: ByteArray, val hmacKey: ByteArray)

    fun deriveSessionKeys(iv: ByteArray): SessionKeys? {
        if (iv.size != 16) return null
        val mask = SamsungSmartCrypto.hexToBytes(HMAC_KEY_MASK_HEX) ?: return null
        val aesKey = ByteArray(16)
        for (i in 0 until 16 step 4) {
            aesKey[i] = (iv[i + 3].toInt().inv() and 0xFF).toByte()
            aesKey[i + 1] = (iv[i + 2].toInt().inv() and 0xFF).toByte()
            aesKey[i + 2] = (iv[i + 1].toInt().inv() and 0xFF).toByte()
            aesKey[i + 3] = (iv[i].toInt().inv() and 0xFF).toByte()
        }
        val hmacKey = ByteArray(32) { i -> ((iv[i % 16].toInt() xor mask[i].toInt()) and 0xFF).toByte() }
        return SessionKeys(iv.copyOf(), aesKey, hmacKey)
    }

    fun encryptPayload(plaintext: String, keys: SessionKeys, randomPrefix12: ByteArray? = null): String? = runCatching {
        val plain = plaintext.toByteArray(Charsets.UTF_8)
        val prefix = if (randomPrefix12 != null && randomPrefix12.size == 12) randomPrefix12
        else ByteArray(12).also { SecureRandom().nextBytes(it) }
        val lenBe = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(plain.size).array()
        val body = prefix + lenBe + plain

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.aesKey, "AES"), IvParameterSpec(keys.iv))
        }
        val ct = cipher.doFinal(body)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(keys.hmacKey, "HmacSHA256")) }.doFinal(ct)
        Base64.getEncoder().encodeToString(ct + mac)
    }.getOrNull()

    fun decryptPayload(base64: String, keys: SessionKeys): String? = runCatching {
        val raw = Base64.getDecoder().decode(base64.trim())
        if (raw.size <= 32) return null
        val ct = raw.copyOfRange(0, raw.size - 32)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.aesKey, "AES"), IvParameterSpec(keys.iv))
        }
        val dec = cipher.doFinal(ct)
        if (dec.size < 16) return null
        val len = ByteBuffer.wrap(dec, 12, 4).order(ByteOrder.BIG_ENDIAN).int.coerceAtLeast(0)
        val end = minOf(dec.size, 16 + len)
        String(dec, 16, end - 16, Charsets.UTF_8)
    }.getOrNull()
}

data class PanasonicDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String,
    val port: Int = 55000,
    val requiresEncryption: Boolean = false,
)

class PanasonicVieraClient(val host: String, val port: Int = 55000) {
    private val client = OkHttpLanClient.sessionClient()
    private var appId: String? = null
    private var sessionKeys: PanasonicVieraCrypto.SessionKeys? = null
    private var sessionId: String? = null
    private var seqNum: Int = 1
    private var pendingChallengeKeys: PanasonicVieraCrypto.SessionKeys? = null

    fun configureEncryption(appId: String?, encKeyBase64: String?) {
        this.appId = appId
        this.sessionKeys = encKeyBase64?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
            ?.let { PanasonicVieraCrypto.deriveSessionKeys(it) }
        this.sessionId = null
        this.seqNum = 1
    }

    suspend fun startPairing() = withContext(Dispatchers.IO) {
        val resp = postSoap("X_DisplayPinCode", "<X_DeviceName>Dan's TV Remote</X_DeviceName>")
        val challengeB64 = extractTag("X_ChallengeKey", resp) ?: throw Exception("Panasonic TV did not return challenge key")
        val keys = PanasonicVieraCrypto.deriveSessionKeys(Base64.getDecoder().decode(challengeB64))
            ?: throw Exception("Invalid Panasonic challenge key")
        pendingChallengeKeys = keys
    }

    suspend fun finishPairing(pin: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val keys = pendingChallengeKeys ?: throw Exception("Pairing session expired")
        val encPin = PanasonicVieraCrypto.encryptPayload("<X_PinCode>${pin.trim()}</X_PinCode>", keys)
            ?: throw Exception("Failed to encrypt Panasonic PIN")
        val resp = postSoap("X_RequestAuth", "<X_AuthInfo>$encPin</X_AuthInfo>")
        val authRes = extractTag("X_AuthResult", resp) ?: throw Exception("Panasonic TV rejected PIN")
        val dec = PanasonicVieraCrypto.decryptPayload(authRes, keys) ?: throw Exception("Failed to decrypt Panasonic auth")
        val newAppId = extractTag("X_AppId", dec) ?: throw Exception("Missing Panasonic X_AppId")
        val newEncKey = extractTag("X_EncKey", dec) ?: throw Exception("Missing Panasonic X_EncKey")
        configureEncryption(newAppId, newEncKey)
        pendingChallengeKeys = null
        newAppId to newEncKey
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val code = mapKey(command) ?: return@withContext
        val aid = appId
        val keys = sessionKeys
        if (aid != null && keys != null) {
            sendEncryptedKey(code, aid, keys)
        } else {
            postSoap("X_SendKey", "<X_KeyEvent>$code</X_KeyEvent>")
        }
    }

    private fun sendEncryptedKey(code: String, aid: String, keys: PanasonicVieraCrypto.SessionKeys) {
        if (sessionId == null) refreshEncryptedSession(aid, keys)
        val sid = sessionId ?: throw Exception("Could not open Panasonic encrypted session")
        val inner = """<X_OriginalCommand><u:X_SendKey xmlns:u="$NRC_URN"><X_KeyEvent>$code</X_KeyEvent></u:X_SendKey></X_OriginalCommand><X_SessionId>$sid</X_SessionId><X_SessionSeqNum>${seqNum++}</X_SessionSeqNum>"""
        val enc = PanasonicVieraCrypto.encryptPayload(inner, keys) ?: throw Exception("Encryption failed")
        val ok = runCatching {
            postSoap("X_EncryptedCommand", "<X_ApplicationId>$aid</X_ApplicationId><X_EncInfo>$enc</X_EncInfo>")
            true
        }.getOrDefault(false)
        if (!ok) {
            sessionId = null
            refreshEncryptedSession(aid, keys)
            val freshSid = sessionId ?: throw Exception("Session refresh failed")
            val retryInner = """<X_OriginalCommand><u:X_SendKey xmlns:u="$NRC_URN"><X_KeyEvent>$code</X_KeyEvent></u:X_SendKey></X_OriginalCommand><X_SessionId>$freshSid</X_SessionId><X_SessionSeqNum>${seqNum++}</X_SessionSeqNum>"""
            val retryEnc = PanasonicVieraCrypto.encryptPayload(retryInner, keys) ?: throw Exception("Encryption failed")
            postSoap("X_EncryptedCommand", "<X_ApplicationId>$aid</X_ApplicationId><X_EncInfo>$retryEnc</X_EncInfo>")
        }
    }

    private fun refreshEncryptedSession(aid: String, keys: PanasonicVieraCrypto.SessionKeys) {
        val encAid = PanasonicVieraCrypto.encryptPayload("<X_ApplicationId>$aid</X_ApplicationId>", keys)
            ?: throw Exception("Failed to encrypt session request")
        val resp = postSoap("X_GetEncryptSessionId", "<X_ApplicationId>$aid</X_ApplicationId><X_EncInfo>$encAid</X_EncInfo>")
        val decSid = extractTag("X_EncResult", resp)?.let { PanasonicVieraCrypto.decryptPayload(it, keys) }
            ?.let { extractTag("X_SessionId", it) }
        sessionId = decSid ?: extractTag("X_SessionId", resp) ?: throw Exception("Missing Panasonic session ID")
        seqNum = 1
    }

    private fun postSoap(action: String, innerXml: String): String {
        val req = Request.Builder()
            .url("http://$host:$port/nrc/control_0")
            .header("SOAPACTION", "\"$NRC_URN#$action\"")
            .post(buildSoapEnvelope(action, innerXml).toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw Exception("Panasonic VIERA returned HTTP ${resp.code}")
            return body
        }
    }

    companion object {
        private const val NRC_URN = "urn:panasonic-com:service:p00NetworkControl:1"

        fun buildSoapEnvelope(action: String, innerXml: String): String =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$NRC_URN">$innerXml</u:$action></s:Body></s:Envelope>"""

        fun buildSoapCommand(key: String): String = buildSoapEnvelope("X_SendKey", "<X_KeyEvent>$key</X_KeyEvent>")

        private fun extractTag(tag: String, xml: String): String? =
            Regex("<$tag>([^<]+)</$tag>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.trim()

        fun mapKey(command: String): String? = when (command) {
            "up" -> "NRC_UP-ONOFF"
            "down" -> "NRC_DOWN-ONOFF"
            "left" -> "NRC_LEFT-ONOFF"
            "right" -> "NRC_RIGHT-ONOFF"
            "select" -> "NRC_ENTER-ONOFF"
            "menu" -> "NRC_RETURN-ONOFF"
            "home" -> "NRC_HOME-ONOFF"
            "home_hold", "settings_menu" -> "NRC_MENU-ONOFF"
            "play_pause", "play" -> "NRC_PLAY-ONOFF"
            "pause" -> "NRC_PAUSE-ONOFF"
            "stop" -> "NRC_STOP-ONOFF"
            "skip_forward" -> "NRC_FF-ONOFF"
            "skip_backward", "rewind" -> "NRC_REW-ONOFF"
            "volume_up" -> "NRC_VOLUP-ONOFF"
            "volume_down" -> "NRC_VOLDOWN-ONOFF"
            "mute" -> "NRC_MUTE-ONOFF"
            "turn_off", "turn_on" -> "NRC_POWER-ONOFF"
            "input_source" -> "NRC_CHG_INPUT-ONOFF"
            "channel_up" -> "NRC_CH_UP-ONOFF"
            "channel_down" -> "NRC_CH_DOWN-ONOFF"
            "channel_prev" -> "NRC_R_TUNE-ONOFF"
            "guide" -> "NRC_EPG-ONOFF"
            "info" -> "NRC_INFO-ONOFF"
            "captions" -> "NRC_STTL-ONOFF"
            "exit" -> "NRC_CANCEL-ONOFF"
            "color_red" -> "NRC_RED-ONOFF"
            "color_green" -> "NRC_GREEN-ONOFF"
            "color_yellow" -> "NRC_YELLOW-ONOFF"
            "color_blue" -> "NRC_BLUE-ONOFF"
            "num_0" -> "NRC_D0-ONOFF"
            "num_1" -> "NRC_D1-ONOFF"
            "num_2" -> "NRC_D2-ONOFF"
            "num_3" -> "NRC_D3-ONOFF"
            "num_4" -> "NRC_D4-ONOFF"
            "num_5" -> "NRC_D5-ONOFF"
            "num_6" -> "NRC_D6-ONOFF"
            "num_7" -> "NRC_D7-ONOFF"
            "num_8" -> "NRC_D8-ONOFF"
            "num_9" -> "NRC_D9-ONOFF"
            else -> null
        }

        suspend fun probeDeviceInfo(host: String, port: Int = 55000, timeoutMs: Long = 1_400): PanasonicDeviceInfo? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val probe = OkHttpLanClient.probeClient(timeoutMs)
                    val req = Request.Builder().url("http://$host:$port/nrc/ddd.xml").get().build()
                    val xml = probe.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.string() else null
                    } ?: return@withContext null
                    if (!xml.contains("p00NetworkControl", ignoreCase = true) && !xml.contains("Panasonic", ignoreCase = true)) {
                        return@withContext null
                    }
                    // Probe whether 2018+ encrypted pairing is required
                    val encReq = Request.Builder()
                        .url("http://$host:$port/nrc/control_0")
                        .header("SOAPACTION", "\"$NRC_URN#X_GetEncryptSessionId\"")
                        .post(buildSoapEnvelope("X_GetEncryptSessionId", "<X_ApplicationId></X_ApplicationId>").toRequestBody("text/xml; charset=utf-8".toMediaType()))
                        .build()
                    val needsEnc = runCatching {
                        probe.newCall(encReq).execute().use { r ->
                            val t = r.body?.string().orEmpty()
                            r.isSuccessful || t.contains("X_SessionId") || t.contains("<errorCode>600</errorCode>")
                        }
                    }.getOrDefault(false)
                    PanasonicDeviceInfo(
                        id = extractTag("UDN", xml) ?: "panasonic-$host",
                        name = extractTag("friendlyName", xml) ?: "Panasonic VIERA",
                        model = extractTag("modelName", xml) ?: "Panasonic VIERA",
                        os = if (needsEnc) "My Home Screen (PIN)" else "My Home Screen",
                        port = port,
                        requiresEncryption = needsEnc,
                    )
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
            "home_hold", "settings_menu" -> 1048
            "exit" -> 1037
            "play_pause", "play" -> 1025
            "pause" -> 1049
            "stop" -> 1024
            "skip_forward" -> 1028
            "skip_backward", "rewind" -> 1027
            "volume_up" -> 1016
            "volume_down" -> 1017
            "mute" -> 1013
            "turn_off", "turn_on" -> 1012
            "input_source" -> 1056
            "channel_up" -> 1032
            "channel_down" -> 1033
            "channel_prev" -> 1034
            "guide" -> 1047
            "info" -> 1018
            "captions" -> 1031
            "color_red" -> 1055
            "color_green" -> 1054
            "color_yellow" -> 1050
            "color_blue" -> 1052
            "num_0" -> 1000
            "num_1" -> 1001
            "num_2" -> 1002
            "num_3" -> 1003
            "num_4" -> 1004
            "num_5" -> 1005
            "num_6" -> 1006
            "num_7" -> 1007
            "num_8" -> 1008
            "num_9" -> 1009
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

// MARK: - Sharp Aquos (ASCII TCP :10002 with Optional Login/Password Auth)

data class SharpDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String = "Aquos IP",
    val port: Int = 10002,
    val requiresAuth: Boolean = false,
)

class SharpAquosClient(val host: String, val port: Int = 10002) {
    private var username: String? = null
    private var password: String? = null

    fun configureAuth(username: String?, password: String?) {
        this.username = username
        this.password = password
    }

    suspend fun verifyCredentials(username: String, password: String) = withContext(Dispatchers.IO) {
        this@SharpAquosClient.username = username
        this@SharpAquosClient.password = password
        val reply = executeRaw(formatCommand("POWR", "?"))
        if (reply.contains("login", ignoreCase = true)) {
            throw Exception("Sharp Aquos rejected username/password")
        }
    }

    suspend fun sendCommand(command: String) = withContext(Dispatchers.IO) {
        val raw = mapCommand(command) ?: return@withContext
        executeRaw("$raw\r")
    }

    private fun executeRaw(wireCmd: String): String {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 2_500)
            sock.soTimeout = 2_500
            val out = sock.getOutputStream()
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            out.write(wireCmd.toByteArray(Charsets.US_ASCII))
            out.flush()
            val first = runCatching { reader.readLine() }.getOrNull().orEmpty()
            if (first.contains("login", ignoreCase = true)) {
                val user = username ?: throw Exception("Sharp Aquos requires Login credentials")
                out.write("$user\r\n".toByteArray(Charsets.US_ASCII)); out.flush()
                runCatching { reader.readLine() } // Password:
                out.write("${password.orEmpty()}\r\n".toByteArray(Charsets.US_ASCII)); out.flush()
                runCatching { reader.readLine() }
                out.write(wireCmd.toByteArray(Charsets.US_ASCII)); out.flush()
                return runCatching { reader.readLine() }.getOrNull().orEmpty()
            }
            return first
        }
    }

    companion object {
        fun formatCommand(cmd: String, param: String = ""): String =
            cmd.take(4).padEnd(4, ' ') + param.take(4).padEnd(4, ' ') + "\r"

        fun parseCredentialInput(input: String): Pair<String, String> {
            val trimmed = input.trim()
            val idx = trimmed.indexOf(':')
            return if (idx >= 0) trimmed.substring(0, idx) to trimmed.substring(idx + 1) else trimmed to ""
        }

        fun mapCommand(command: String): String? = when (command) {
            "turn_on" -> "POWR1   "
            "turn_off" -> "POWR0   "
            "mute" -> "MUTE0   "
            "hdmi1" -> "IAVD1   "
            "hdmi2" -> "IAVD2   "
            "hdmi3" -> "IAVD3   "
            "hdmi4" -> "IAVD4   "
            "channel_up" -> "CHUP1   "
            "channel_down" -> "CHDW1   "
            "channel_prev" -> "RCKY11  "
            "stop" -> "RCKY15  "
            "play", "play_pause" -> "RCKY16  "
            "pause" -> "RCKY17  "
            "skip_backward", "rewind" -> "RCKY19  "
            "skip_forward" -> "RCKY20  "
            "volume_down" -> "RCKY32  "
            "volume_up" -> "RCKY33  "
            "input_source" -> "RCKY36  "
            "home", "home_hold", "settings_menu" -> "RCKY38  "
            "select" -> "RCKY40  "
            "up" -> "RCKY41  "
            "down" -> "RCKY42  "
            "left" -> "RCKY43  "
            "right" -> "RCKY44  "
            "menu" -> "RCKY45  "
            "exit" -> "RCKY46  "
            "info" -> "RCKY47  "
            "guide" -> "RCKY48  "
            "color_red" -> "RCKY50  "
            "color_green" -> "RCKY51  "
            "color_yellow" -> "RCKY52  "
            "color_blue" -> "RCKY53  "
            "captions" -> "RCKY55  "
            "num_0" -> "RCKY0   "
            "num_1" -> "RCKY1   "
            "num_2" -> "RCKY2   "
            "num_3" -> "RCKY3   "
            "num_4" -> "RCKY4   "
            "num_5" -> "RCKY5   "
            "num_6" -> "RCKY6   "
            "num_7" -> "RCKY7   "
            "num_8" -> "RCKY8   "
            "num_9" -> "RCKY9   "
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
                            val needsAuth = line.contains("Login", ignoreCase = true)
                            SharpDeviceInfo(
                                id = "sharp-$host",
                                name = "Sharp Aquos ($host)",
                                model = "Sharp Aquos TV",
                                os = if (needsAuth) "Aquos IP (Login)" else "Aquos IP",
                                port = port,
                                requiresAuth = needsAuth,
                            )
                        } else null
                    }
                }.getOrNull()
            }
    }
}
