package com.americandigitalservices.danstvremote.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.americandigitalservices.danstvremote.model.TVPlatform
import com.americandigitalservices.danstvremote.protocol.androidtv.AndroidTvClient
import com.americandigitalservices.danstvremote.protocol.apple.CompanionClient
import com.americandigitalservices.danstvremote.protocol.audio.AudioReceiverDeviceInfo
import com.americandigitalservices.danstvremote.protocol.audio.DenonMarantzClient
import com.americandigitalservices.danstvremote.protocol.audio.LgSoundbarClient
import com.americandigitalservices.danstvremote.protocol.audio.OnkyoPioneerClient
import com.americandigitalservices.danstvremote.protocol.audio.SamsungSoundbarClient
import com.americandigitalservices.danstvremote.protocol.audio.SonosClient
import com.americandigitalservices.danstvremote.protocol.audio.YamahaMusicCastClient
import com.americandigitalservices.danstvremote.protocol.brands.HisenseVidaaClient
import com.americandigitalservices.danstvremote.protocol.brands.PanasonicVieraClient
import com.americandigitalservices.danstvremote.protocol.brands.PhilipsTvClient
import com.americandigitalservices.danstvremote.protocol.brands.SharpAquosClient
import com.americandigitalservices.danstvremote.protocol.brands.SonyBraviaClient
import com.americandigitalservices.danstvremote.protocol.brands.VestelTvClient
import com.americandigitalservices.danstvremote.protocol.brands.VizioTvClient
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import com.americandigitalservices.danstvremote.protocol.firetv.FireTvClient
import com.americandigitalservices.danstvremote.protocol.lg.LgNetCastClient
import com.americandigitalservices.danstvremote.protocol.lg.LgTvClient
import com.americandigitalservices.danstvremote.protocol.roku.RokuTvClient
import com.americandigitalservices.danstvremote.protocol.samsung.SamsungTvClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredEndpoint(
    val name: String,
    val host: String,
    val platform: TVPlatform,
    val model: String,
    val os: String,
    val deviceId: String,
    val companionPort: Int = 0,
    val airplayPort: Int = 0,
    val servicePort: Int = 0,
    val macAddress: String? = null,
    val adbAvailable: Boolean = false,
)

object DeviceDiscovery {
    private val sweepPorts = listOf(
        8060, // Roku ECP
        8001, // Samsung Tizen / H-J info
        7000, // Apple TV AirPlay /info
        3001, 3000, // LG webOS
        8080, 8009, // Fire TV native / DIAL
        6466, // Android / Google TV
        7345, // Vizio SmartCast
        1925, 1926, // Philips JointSpace
        55000, // Panasonic VIERA / Legacy Samsung
        56789, // Vestel Smart Center
        5555, // ADB (verified via CNXN handshake)
        1400, // Sonos UPnP
        60128, // Onkyo / Pioneer eISCP
        55001, // Samsung Soundbar WAM
        9741, // LG Soundbar Temescal
    )
    private val extraExplicitPorts = listOf(49153, 80, 9000, 60000, 10002, 8008, 36669, 23, 56001)

    fun localPrivateSubnetPrefixes(context: Context): Set<String> {
        val localIps = localDeviceIps(context)
        val prefixes = linkedSetOf<String>()
        for (ip in localIps) {
            if (isEmulatorSubnetIp(ip, localIps)) continue
            extractPrivatePrefix(ip)?.let { prefixes.add(it) }
        }
        return prefixes
    }

    fun localDeviceIps(context: Context): Set<String> {
        val ips = linkedSetOf<String>()
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val props = active?.let { cm.getLinkProperties(it) }
            props?.linkAddresses?.forEach { linkAddr ->
                val addr = linkAddr.address
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    addr.hostAddress?.let { ips.add(it) }
                }
            }
        }
        if (ips.isEmpty()) {
            runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    .filter { it.isUp && !it.isLoopback }
                    .forEach { iface ->
                        iface.inetAddresses.toList().forEach { addr ->
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                addr.hostAddress?.let { ips.add(it) }
                            }
                        }
                    }
            }
        }
        return ips
    }

    internal fun isEmulatorSubnetIp(ip: String, localIps: Set<String> = emptySet()): Boolean {
        if (!ip.startsWith("10.0.2.")) return false
        // Standard Android Emulator NAT assigns 10.0.2.15/16 to guest and 10.0.2.2 to host ADB bridge
        return "10.0.2.15" in localIps || "10.0.2.16" in localIps || ip == "10.0.2.2"
    }

    internal fun isExcludedAutoScanHost(host: String, localIps: Set<String> = emptySet()): Boolean {
        val trimmed = host.trim()
        if (trimmed.isBlank()) return true
        if (trimmed in localIps) return true
        if (trimmed.startsWith("127.") || trimmed.startsWith("0.") || trimmed == "localhost") return true
        if (isEmulatorSubnetIp(trimmed, localIps)) return true
        return false
    }

    private fun extractPrivatePrefix(ip: String?): String? {
        if (ip.isNullOrBlank()) return null
        val parts = ip.split(".")
        if (parts.size != 4) return null
        val a = parts[0].toIntOrNull() ?: return null
        val b = parts[1].toIntOrNull() ?: return null
        val isPrivate = a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        return if (isPrivate) "${parts[0]}.${parts[1]}.${parts[2]}" else null
    }

    suspend fun scan(
        context: Context,
        knownHosts: List<String>,
        explicitHosts: List<String> = emptyList(),
        timeoutMs: Long = 2_400,
    ): List<DiscoveredEndpoint> = withContext(Dispatchers.IO) {
        val isExplicit = explicitHosts.isNotEmpty()
        val openPortsByHost = ConcurrentHashMap<String, MutableSet<Int>>()
        val verifiedPortsByHost = ConcurrentHashMap<String, MutableSet<Int>>()
        var ssdpLocations: Map<String, Set<String>> = emptyMap()
        var ssdpMacs: Map<String, String> = emptyMap()

        if (isExplicit) {
            val ports = sweepPorts + extraExplicitPorts
            val open = probeOpenPorts(explicitHosts.toSet(), ports, connectTimeoutMs = 700)
            open.forEach { (h, ps) ->
                openPortsByHost[h] = ps.toMutableSet()
                verifiedPortsByHost[h] = ps.toMutableSet()
            }
            explicitHosts.forEach { h ->
                openPortsByHost.putIfAbsent(h, ports.toMutableSet())
            }
        } else {
            val localIps = localDeviceIps(context)
            val subnets = localPrivateSubnetPrefixes(context)
            val ssdpDeferred = async { browseSsdp(context, timeoutMs.coerceAtMost(2_000)) }
            val mdnsDeferred = async { browseMdns(context, timeoutMs.coerceAtMost(1_800)) }
            val sweepDeferred = async { sweepSubnets(subnets, sweepPorts, connectTimeoutMs = 280, excludedHosts = localIps) }

            val ssdp = ssdpDeferred.await()
            val mdnsHosts = mdnsDeferred.await()
            val swept = sweepDeferred.await()
            ssdpLocations = ssdp.locationsByHost.filterKeys { !isExcludedAutoScanHost(it, localIps) }
            ssdpMacs = ssdp.macByHost.filterKeys { !isExcludedAutoScanHost(it, localIps) }

            swept.forEach { (h, ps) ->
                if (!isExcludedAutoScanHost(h, localIps)) {
                    openPortsByHost.getOrPut(h) { mutableSetOf() }.addAll(ps)
                    verifiedPortsByHost.getOrPut(h) { mutableSetOf() }.addAll(ps)
                }
            }

            val priorityHosts = (knownHosts + ssdp.hosts + mdnsHosts)
                .filterNot { isExcludedAutoScanHost(it, localIps) }
                .toSet()
            if (priorityHosts.isNotEmpty()) {
                val extra = probeOpenPorts(priorityHosts, sweepPorts + extraExplicitPorts, connectTimeoutMs = 600)
                extra.forEach { (h, ps) ->
                    openPortsByHost.getOrPut(h) { mutableSetOf() }.addAll(ps)
                    verifiedPortsByHost.getOrPut(h) { mutableSetOf() }.addAll(ps)
                }
            }
            ssdpLocations.keys.forEach { h ->
                openPortsByHost.putIfAbsent(h, mutableSetOf())
            }
        }

        val seenIds = ConcurrentHashMap.newKeySet<String>()
        val results = coroutineScope {
            openPortsByHost.entries.map { (host, ports) ->
                async {
                    probeHost(
                        host = host,
                        openPorts = ports,
                        verifiedPorts = verifiedPortsByHost[host] ?: emptySet(),
                        ssdpLocations = ssdpLocations[host] ?: emptySet(),
                        ssdpMac = ssdpMacs[host],
                        explicit = isExplicit,
                    )
                }
            }.awaitAll().flatten().filter { seenIds.add(it.deviceId) }
        }
        results.sortedBy { it.name.lowercase() }
    }

    private suspend fun probeHost(
        host: String,
        openPorts: Set<Int>,
        verifiedPorts: Set<Int>,
        ssdpLocations: Set<String>,
        ssdpMac: String?,
        explicit: Boolean,
    ): List<DiscoveredEndpoint> = coroutineScope {
        val timeout = if (explicit) 2_400L else 1_600L

        val appleJob = if (7000 in openPorts || 49153 in openPorts) async { probeAppleTv(host, timeout) } else null
        val rokuJob = if (8060 in openPorts) async { probeRoku(host, timeout) } else null
        val samsungJob = if (8001 in openPorts) async { probeSamsung(host, timeout) } else null
        val lgJob = if (3001 in verifiedPorts || 3000 in verifiedPorts || 8080 in verifiedPorts || ssdpLocations.isNotEmpty()) {
            async { probeLg(host, verifiedPorts, ssdpLocations, timeout) }
        } else null
        val androidJob = if (6466 in openPorts) async { probeAndroidTv(host, timeout.toInt()) } else null
        val vizioJob = if (7345 in openPorts || 9000 in openPorts) async { probeVizio(host, timeout) } else null
        val sonyJob = if (80 in openPorts || ssdpLocations.isNotEmpty()) async { probeSony(host, timeout) } else null
        val philipsJob = if (1925 in openPorts || 1926 in openPorts) async { probePhilips(host, timeout) } else null
        val panasonicJob = if (55000 in openPorts) async { probePanasonic(host, timeout) } else null
        val vestelJob = if (56789 in openPorts) async { probeVestel(host, timeout) } else null
        val sharpJob = if (10002 in openPorts) async { probeSharp(host, timeout.toInt()) } else null
        val hisenseJob = if (ssdpLocations.isNotEmpty() || 36669 in openPorts) {
            async { probeHisense(host, openPorts, ssdpLocations, timeout) }
        } else null
        // AV Receivers & Soundbars
        val denonJob = if (23 in verifiedPorts || 8080 in verifiedPorts || 80 in openPorts || ssdpLocations.isNotEmpty()) {
            async { DenonMarantzClient.probe(host, ssdpLocations, timeout)?.toEndpoint(host, ssdpMac) }
        } else null
        val yamahaJob = if (80 in openPorts) {
            async { YamahaMusicCastClient.probe(host, 80, timeout)?.toEndpoint(host, ssdpMac) }
        } else null
        val sonosJob = if (1400 in openPorts) {
            async { SonosClient.probe(host, 1400, timeout)?.toEndpoint(host, ssdpMac) }
        } else null
        val onkyoJob = if (60128 in verifiedPorts) {
            async { OnkyoPioneerClient.probe(host, 60128, timeout.toInt())?.toEndpoint(host, ssdpMac) }
        } else null
        val samsungSbJob = if (55001 in verifiedPorts || 56001 in verifiedPorts) {
            async { SamsungSoundbarClient.probe(host, if (56001 in verifiedPorts) 56001 else 55001, timeout)?.toEndpoint(host, ssdpMac) }
        } else null
        val lgSbJob = if (9741 in verifiedPorts) {
            async { LgSoundbarClient.probe(host, 9741, timeout.toInt())?.toEndpoint(host, ssdpMac) }
        } else null

        val found = mutableListOf<DiscoveredEndpoint>()
        appleJob?.await()?.let { found.add(it) }
        rokuJob?.await()?.let { found.add(it) }
        samsungJob?.await()?.let { found.add(it) }
        androidJob?.await()?.let { found.add(it) }
        vizioJob?.await()?.let { found.add(it) }
        sonyJob?.await()?.let { found.add(it) }
        philipsJob?.await()?.let { found.add(it) }
        panasonicJob?.await()?.let { found.add(it) }
        if (found.none { it.platform == TVPlatform.PANASONIC || it.platform == TVPlatform.SAMSUNG } && 55000 in verifiedPorts) {
            // 2011–2013 Samsung D/E/F legacy TCP :55000 fallback when :55000 is not Panasonic VIERA
            found.add(
                DiscoveredEndpoint(
                    name = "Samsung Legacy TV ($host)",
                    host = host,
                    platform = TVPlatform.SAMSUNG,
                    model = "Samsung D/E/F Series",
                    os = "Orsay (Legacy)",
                    deviceId = "samsung-legacy-$host",
                    servicePort = 55000,
                    macAddress = ssdpMac,
                )
            )
        }
        vestelJob?.await()?.let { found.add(it) }
        sharpJob?.await()?.let { found.add(it) }
        hisenseJob?.await()?.let { found.add(it) }
        sonosJob?.await()?.let { found.add(it) }
        denonJob?.await()?.let { if (found.isEmpty()) found.add(it) }
        yamahaJob?.await()?.let { if (found.isEmpty()) found.add(it) }
        onkyoJob?.await()?.let { if (found.isEmpty()) found.add(it) }
        samsungSbJob?.await()?.let { if (found.isEmpty()) found.add(it) }
        lgSbJob?.await()?.let { if (found.isEmpty()) found.add(it) }
        lgJob?.await()?.let { lg ->
            if (!lg.deviceId.startsWith("lg-") || found.isEmpty()) {
                found.add(lg)
            }
        }

        val checkFire = found.isEmpty() && (
            8080 in openPorts || 8009 in openPorts || 60000 in openPorts || 5555 in openPorts
        )
        if (checkFire) {
            FireTvClient.probeDeviceInfo(host, ssdpLocations, timeout)?.let { info ->
                found.add(
                    DiscoveredEndpoint(
                        name = info.name,
                        host = host,
                        platform = TVPlatform.FIRE_TV,
                        model = info.model,
                        os = info.os,
                        deviceId = info.id,
                        servicePort = info.nativePort,
                        macAddress = ssdpMac ?: info.macAddress,
                        adbAvailable = info.adbAvailable,
                    )
                )
            }
        }
        found
    }

    private fun AudioReceiverDeviceInfo.toEndpoint(host: String, ssdpMac: String?): DiscoveredEndpoint =
        DiscoveredEndpoint(
            name = name,
            host = host,
            platform = platform,
            model = model,
            os = os,
            deviceId = id,
            servicePort = port,
            macAddress = ssdpMac ?: macAddress,
        )

    private suspend fun probeRoku(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = RokuTvClient.probeDeviceInfo(host, 8060, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.ROKU,
            model = info.modelName,
            os = info.softwareVersion,
            deviceId = info.id,
            servicePort = 8060,
        )
    }

    private suspend fun probeSamsung(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = SamsungTvClient.probeDeviceInfo(host, 8001, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.SAMSUNG,
            model = info.modelName,
            os = info.os,
            deviceId = info.id,
            servicePort = if (info.isLegacyEncrypted) 8000 else if (info.tokenAuthSupport) 8002 else 8001,
            macAddress = info.wifiMac,
        )
    }

    private suspend fun probeLg(
        host: String,
        verifiedPorts: Set<Int>,
        ssdpLocations: Set<String>,
        timeoutMs: Long,
    ): DiscoveredEndpoint? {
        val client = OkHttpLanClient.probeClient(timeoutMs)
        for (loc in ssdpLocations) {
            val xml = runCatching {
                client.newCall(Request.Builder().url(loc).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue
            val info = LgTvClient.parseSsdpDescriptionXml(xml, host)
            if (info != null && (3001 in verifiedPorts || 3000 in verifiedPorts || xml.contains("webOS", ignoreCase = true))) {
                return DiscoveredEndpoint(
                    name = info.name,
                    host = host,
                    platform = TVPlatform.LG,
                    model = info.modelName,
                    os = info.os,
                    deviceId = info.id,
                    servicePort = when {
                        3001 in verifiedPorts -> 3001
                        3000 in verifiedPorts -> 3000
                        else -> info.port
                    },
                    macAddress = info.macAddress,
                )
            }
            val netCast = LgNetCastClient.parseSsdpDescriptionXml(xml, host)
            if (netCast != null) {
                return DiscoveredEndpoint(
                    name = netCast.name,
                    host = host,
                    platform = TVPlatform.LG,
                    model = netCast.modelName,
                    os = netCast.os,
                    deviceId = netCast.id,
                    servicePort = 8080,
                )
            }
        }
        for (port in listOf(3001, 3000).filter { it in verifiedPorts }) {
            if (LgTvClient.probeWebOSHandshake(host, port, timeoutMs.coerceAtMost(1_000))) {
                return DiscoveredEndpoint(
                    name = "LG TV ($host)",
                    host = host,
                    platform = TVPlatform.LG,
                    model = "LG webOS TV",
                    os = "webOS",
                    deviceId = "lg-$host",
                    servicePort = port,
                )
            }
        }
        if (8080 in verifiedPorts) {
            LgNetCastClient.probeHttp(host, 8080, timeoutMs.coerceAtMost(1_000))?.let { nc ->
                return DiscoveredEndpoint(
                    name = nc.name,
                    host = host,
                    platform = TVPlatform.LG,
                    model = nc.modelName,
                    os = nc.os,
                    deviceId = nc.id,
                    servicePort = 8080,
                )
            }
        }
        return null
    }

    private suspend fun probeAndroidTv(host: String, timeoutMs: Int): DiscoveredEndpoint? {
        val info = AndroidTvClient.probeDeviceInfo(host, timeoutMs.coerceAtMost(1_200)) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.ANDROID_TV,
            model = info.model,
            os = info.os,
            deviceId = info.id,
            servicePort = info.remotePort,
            adbAvailable = info.adbAvailable,
        )
    }

    private suspend fun probeAppleTv(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = CompanionClient.probeDeviceInfo(host, 7000, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.APPLE_TV,
            model = info.model,
            os = info.osVersion,
            deviceId = info.deviceId,
            companionPort = 49153,
            airplayPort = 7000,
        )
    }

    private suspend fun probeVizio(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = VizioTvClient.probeDeviceInfo(host, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.VIZIO,
            model = info.modelName,
            os = "SmartCast",
            deviceId = info.id,
            servicePort = info.port,
        )
    }

    private suspend fun probeSony(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = SonyBraviaClient.probeDeviceInfo(host, 80, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.SONY,
            model = info.model,
            os = "Bravia",
            deviceId = info.id,
            servicePort = 80,
            macAddress = info.macAddress,
        )
    }

    private suspend fun probePhilips(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = PhilipsTvClient.probeDeviceInfo(host, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.PHILIPS,
            model = info.model,
            os = info.os,
            deviceId = info.id,
            servicePort = info.port,
        )
    }

    private suspend fun probePanasonic(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = PanasonicVieraClient.probeDeviceInfo(host, 55000, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.PANASONIC,
            model = info.model,
            os = info.os,
            deviceId = info.id,
            servicePort = info.port,
        )
    }

    private suspend fun probeVestel(host: String, timeoutMs: Long): DiscoveredEndpoint? {
        val info = VestelTvClient.probeDeviceInfo(host, 56789, timeoutMs) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.VESTEL,
            model = info.model,
            os = "Smart Center",
            deviceId = info.id,
            servicePort = info.port,
        )
    }

    private suspend fun probeSharp(host: String, timeoutMs: Int): DiscoveredEndpoint? {
        val info = SharpAquosClient.probeDeviceInfo(host, 10002, timeoutMs.coerceAtMost(1_200)) ?: return null
        return DiscoveredEndpoint(
            name = info.name,
            host = host,
            platform = TVPlatform.SHARP,
            model = info.model,
            os = info.os,
            deviceId = info.id,
            servicePort = info.port,
        )
    }

    private suspend fun probeHisense(
        host: String,
        openPorts: Set<Int>,
        ssdpLocations: Set<String>,
        timeoutMs: Long,
    ): DiscoveredEndpoint? {
        val client = OkHttpLanClient.probeClient(timeoutMs)
        for (loc in ssdpLocations) {
            val xml = runCatching {
                client.newCall(Request.Builder().url(loc).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue
            val info = HisenseVidaaClient.parseSsdpDescriptionXml(xml, host) ?: continue
            return DiscoveredEndpoint(
                name = info.name,
                host = host,
                platform = TVPlatform.HISENSE,
                model = info.model,
                os = "VIDAA",
                deviceId = info.id,
                servicePort = info.port,
            )
        }
        if (36669 in openPorts) {
            HisenseVidaaClient.probeMqtt(host, 36669, timeoutMs.toInt().coerceAtMost(1_400))?.let { info ->
                return DiscoveredEndpoint(
                    name = info.name,
                    host = host,
                    platform = TVPlatform.HISENSE,
                    model = info.model,
                    os = "VIDAA",
                    deviceId = info.id,
                    servicePort = info.port,
                )
            }
        }
        return null
    }

    private suspend fun sweepSubnets(
        subnets: Set<String>,
        ports: List<Int>,
        connectTimeoutMs: Int,
        excludedHosts: Set<String> = emptySet(),
    ): Map<String, Set<Int>> {
        if (subnets.isEmpty()) return emptyMap()
        val hosts = buildSet {
            for (prefix in subnets) {
                for (i in 1..254) {
                    val candidate = "$prefix.$i"
                    if (!isExcludedAutoScanHost(candidate, excludedHosts)) {
                        add(candidate)
                    }
                }
            }
        }
        return probeOpenPorts(hosts, ports, connectTimeoutMs)
    }

    private suspend fun probeOpenPorts(
        hosts: Set<String>,
        ports: List<Int>,
        connectTimeoutMs: Int,
    ): Map<String, Set<Int>> = coroutineScope {
        val result = ConcurrentHashMap<String, MutableSet<Int>>()
        val sem = Semaphore(64)
        hosts.flatMap { host ->
            ports.map { port ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val open = runCatching {
                            Socket().use { sock ->
                                sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
                                true
                            }
                        }.getOrDefault(false)
                        if (open) {
                            result.computeIfAbsent(host) { ConcurrentHashMap.newKeySet() }.add(port)
                        }
                    }
                }
            }
        }.awaitAll()
        result
    }

    private data class SsdpScanResult(
        val hosts: Set<String>,
        val locationsByHost: Map<String, Set<String>>,
        val macByHost: Map<String, String>,
    )

    private fun browseSsdp(context: Context, timeoutMs: Long): SsdpScanResult {
        val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifiMgr?.createMulticastLock("danstvremote-ssdp")?.apply {
            setReferenceCounted(true)
            runCatching { acquire() }
        }
        val hosts = linkedSetOf<String>()
        val locs = linkedMapOf<String, MutableSet<String>>()
        val macs = linkedMapOf<String, String>()
        try {
            DatagramSocket().use { socket ->
                socket.reuseAddress = true
                socket.soTimeout = 250
                val group = InetAddress.getByName("239.255.255.250")
                val targets = listOf(
                    "roku:ecp",
                    "urn:samsung.com:device:RemoteControlReceiver:1",
                    "urn:lge-com:service:webos-second-screen:1",
                    "urn:dial-multiscreen-org:service:dial:1",
                    "urn:schemas-upnp-org:device:ZonePlayer:1",
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "ssdp:all",
                )
                for (st in targets) {
                    val req = "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: $st\r\n\r\n"
                    val bytes = req.toByteArray(Charsets.UTF_8)
                    runCatching { socket.send(DatagramPacket(bytes, bytes.size, group, 1900)) }
                }

                val buf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(pkt)
                        val ip = pkt.address?.hostAddress ?: continue
                        if (ip.startsWith("127.")) continue
                        hosts.add(ip)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        if (ip !in macs) {
                            FireTvClient.parseSsdpWakeupMac(text)?.let { macs[ip] = it }
                        }
                        for (line in text.lineSequence()) {
                            if (line.startsWith("location:", ignoreCase = true)) {
                                val url = line.substringAfter(':').trim()
                                val lower = url.lowercase()
                                if (url.isNotEmpty() && !lower.contains("wps_device.xml") && !lower.contains("rootdesc.xml")) {
                                    locs.getOrPut(ip) { linkedSetOf() }.add(url)
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // keep listening until deadline
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        } finally {
            if (lock?.isHeld == true) runCatching { lock.release() }
        }
        return SsdpScanResult(hosts, locs, macs)
    }

    @Suppress("DEPRECATION")
    private suspend fun browseMdns(context: Context, timeoutMs: Long): Set<String> {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptySet()
        val serviceTypes = listOf(
            "_companion-link._tcp.",
            "_airplay._tcp.",
            "_androidtvremote2._tcp.",
            "_googlecast._tcp.",
        )
        val hosts = ConcurrentHashMap.newKeySet<String>()
        val listeners = mutableListOf<NsdManager.DiscoveryListener>()
        try {
            for (type in serviceTypes) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        runCatching {
                            nsd.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) = Unit
                                    override fun onServiceResolved(si: NsdServiceInfo) {
                                        val addr = si.host
                                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                            addr.hostAddress?.let { hosts.add(it) }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                if (runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess) {
                    listeners.add(listener)
                }
            }
            delay(timeoutMs)
        } finally {
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        }
        return hosts
    }
}
