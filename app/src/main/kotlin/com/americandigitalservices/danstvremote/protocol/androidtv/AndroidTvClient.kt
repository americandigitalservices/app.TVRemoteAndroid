package com.americandigitalservices.danstvremote.protocol.androidtv

import com.americandigitalservices.danstvremote.model.NowPlayingInfo
import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.AdbClient
import com.americandigitalservices.danstvremote.protocol.common.LocalLanTrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket

data class AndroidTvDeviceInfo(
    val id: String,
    val name: String,
    val model: String,
    val os: String = "Android TV / Google TV",
    val remotePort: Int = 6466,
    val adbAvailable: Boolean = false,
)

/**
 * Android TV / Google TV client.
 * Discovers Android TV Remote v2 (:6466 TLS) and supports ADB (:5555) remote control, apps, and Now Playing.
 */
class AndroidTvClient(
    val host: String,
    val remotePort: Int = 6466,
    val adbPort: Int = 5555,
    private val keyDir: File,
) {
    private var adbClient: AdbClient? = null

    suspend fun connectAdb() {
        val adb = AdbClient(host, adbPort, keyDir)
        adb.connect()
        adbClient = adb
    }

    suspend fun sendCommand(command: String) {
        adbClient?.sendCommand(command)
    }

    suspend fun sendText(text: String) {
        adbClient?.sendText(text)
    }

    suspend fun sendBackspace() {
        adbClient?.sendBackspace()
    }

    suspend fun fetchApps(): List<TVApp> = adbClient?.fetchApps().orEmpty()

    suspend fun launchApp(packageName: String) {
        adbClient?.launchApp(packageName)
    }

    suspend fun fetchNowPlaying(): NowPlayingInfo =
        adbClient?.fetchNowPlaying() ?: NowPlayingInfo(connected = true, deviceState = "Idle")

    fun disconnect() {
        adbClient?.disconnect()
        adbClient = null
    }

    companion object {
        suspend fun probeDeviceInfo(host: String, timeoutMs: Int = 1_200): AndroidTvDeviceInfo? =
            withContext(Dispatchers.IO) {
                val remoteTlsOpen = runCatching {
                    val (sslFactory, _) = LocalLanTrustManager.createLanSocketFactoryAndTrustManager()
                    (sslFactory.createSocket() as SSLSocket).use { sock ->
                        sock.connect(InetSocketAddress(host, 6466), timeoutMs)
                        sock.soTimeout = timeoutMs
                        sock.startHandshake()
                        true
                    }
                }.getOrDefault(false)
                if (!remoteTlsOpen) return@withContext null
                val adbOpen = AdbClient.probePort(host, 5555, timeoutMs.coerceAtMost(800))
                AndroidTvDeviceInfo(
                    id = "androidtv-$host",
                    name = "Google TV ($host)",
                    model = "Android / Google TV",
                    remotePort = 6466,
                    adbAvailable = adbOpen,
                )
            }
    }
}
