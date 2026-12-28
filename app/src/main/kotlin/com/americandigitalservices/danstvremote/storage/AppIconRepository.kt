package com.americandigitalservices.danstvremote.storage

import com.americandigitalservices.danstvremote.model.TVApp
import com.americandigitalservices.danstvremote.protocol.common.OkHttpLanClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Resolves & disk-caches TV app icons:
 * 1. Disk cache (`cacheDir/app_icons_v1`)
 * 2. Direct local-LAN TV endpoint (`TVApp.iconUrl` — Roku `/query/icon/<id>`, LG webOS, Fire TV,
 *    Sony Bravia) using our LAN OkHttp client so self-signed local TV HTTPS endpoints work seamlessly.
 * 3. Public iTunes Lookup API (matching the macOS/iOS app) for TVs whose local protocols only report
 *    bundle IDs / app names (Apple TV Companion Link, Samsung Tizen, Android TV, Demo TV), with
 *    styled offline brand tiles rendered in the UI whenever offline or unavailable.
 */
class AppIconRepository(cacheRootDir: File) {
    private val iconDir = File(cacheRootDir, "app_icons_v2").apply {
        mkdirs()
        // Purge legacy v1 icon cache so icon fetching starts cleanly
        runCatching { File(cacheRootDir, "app_icons_v1").deleteRecursively() }
    }
    private val lanClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 3_000, readTimeoutMs = 5_000)
    private val publicClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun cachedIconPath(appId: String): String? {
        val file = cacheFile(appId)
        return if (file.exists() && file.length() > 64) file.absolutePath else null
    }

    suspend fun resolveIcons(
        apps: List<TVApp>,
        onIconReady: (appId: String, localFilePath: String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val sem = Semaphore(6)
        coroutineScope {
            apps.map { app ->
                async {
                    sem.withPermit {
                        val path = resolveSingleIcon(app)
                        if (path != null) {
                            onIconReady(app.id, path)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private fun resolveSingleIcon(app: TVApp): String? {
        val target = cacheFile(app.id)
        if (target.exists() && target.length() > 64) return target.absolutePath

        // 1. Direct TV-provided local-LAN icon URL (Roku, LG, Fire TV, Sony)
        val directUrl = app.iconUrl?.trim().orEmpty()
        if (isLocalNetworkUrl(directUrl)) {
            val bytes = downloadBytes(directUrl, useLanTrust = true)
            if (bytes != null && isLikelyImage(bytes)) {
                saveAtomic(target, bytes)
                return target.absolutePath
            }
        }

        // 2. Skip network lookup for built-in Apple TV system apps not listed on the App Store
        if (app.id in localOnlyAppleSystemApps) return null

        // 3. Official iTunes Lookup API (by bundle ID, mapped tvOS bundle ID, or app name for non-Apple IDs)
        val mappedBundle = appleStoreBundleIds[app.id]
        val lookupBundle = mappedBundle ?: app.id
        val allowNameSearch = mappedBundle == null && !app.id.startsWith("com.apple.")
        val country = Locale.getDefault().country.lowercase().ifBlank { "us" }

        val candidateUrls = buildList {
            if (lookupBundle.contains(".")) {
                val encBundle = URLEncoder.encode(lookupBundle, "UTF-8")
                add("https://itunes.apple.com/lookup?bundleId=$encBundle&entity=software&country=$country&limit=1")
                add("https://itunes.apple.com/lookup?bundleId=$encBundle&entity=tvSoftware&country=$country&limit=1")
            }
            if (allowNameSearch && app.name.isNotBlank()) {
                val encName = URLEncoder.encode(app.name, "UTF-8")
                add("https://itunes.apple.com/search?term=$encName&entity=software&country=$country&limit=1")
            }
        }

        for (lookupUrl in candidateUrls) {
            val jsonText = runCatching {
                publicClient.newCall(Request.Builder().url(lookupUrl).get().build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull() ?: continue
            val artworkUrl = parseItunesArtworkUrl(jsonText) ?: continue
            val imgBytes = downloadBytes(artworkUrl, useLanTrust = false) ?: continue
            if (isLikelyImage(imgBytes)) {
                saveAtomic(target, imgBytes)
                return target.absolutePath
            }
        }
        return null
    }

    private fun downloadBytes(url: String, useLanTrust: Boolean): ByteArray? = runCatching {
        val client = if (useLanTrust) lanClient else publicClient
        client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.bytes()
        }
    }.getOrNull()

    private fun cacheFile(appId: String): File {
        val safe = appId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(iconDir, "$safe.img")
    }

    private fun saveAtomic(target: File, bytes: ByteArray) {
        runCatching {
            val tmp = File(iconDir, "${target.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Built-in tvOS apps that aren't on the App Store (rendered as stylized system tiles). */
        private val localOnlyAppleSystemApps = setOf(
            "com.apple.TVSettings",
            "com.apple.TVAppStore",
            "com.apple.TVSearch",
            "com.apple.TVHomeSharing",
            "com.apple.Sing",
        )

        /** Maps tvOS built-in bundle IDs to their public iOS/tvOS App Store bundle IDs for official icons. */
        val appleStoreBundleIds: Map<String, String> = mapOf(
            "com.apple.TVWatchList" to "com.apple.tv",
            "com.apple.TVMusic" to "com.apple.Music",
            "com.apple.podcasts" to "com.apple.podcasts",
            "com.apple.Fitness" to "com.apple.Fitness",
            "com.apple.facetime" to "com.apple.facetime",
            "com.apple.TVPhotos" to "com.apple.mobileslideshow",
            "com.apple.Arcade" to "com.apple.games",
            "com.apple.TVMovies" to "com.apple.MobileStore",
            "com.apple.TVShows" to "com.apple.tv",
            "com.apple.Home" to "com.apple.Home",
        )

        /** Returns true strictly for private RFC1918, link-local, or `.local` mDNS LAN URLs. */
        fun isLocalNetworkUrl(rawUrl: String?): Boolean {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
            if (host.endsWith(".local")) return true
            val parts = host.split(".")
            if (parts.size != 4) return false
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            val c = parts[2].toIntOrNull() ?: return false
            val d = parts[3].toIntOrNull() ?: return false
            if (a !in 0..255 || b !in 0..255 || c !in 0..255 || d !in 0..255) return false
            return a == 10 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }

        fun parseItunesArtworkUrl(jsonText: String): String? = runCatching {
            val root = json.parseToJsonElement(jsonText).jsonObject
            val first = root["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
            first["artworkUrl512"]?.jsonPrimitive?.contentOrNull
                ?: first["artworkUrl100"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        fun isLikelyImage(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            // PNG
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return true
            // JPEG
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
            // GIF
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()) return true
            // WEBP (RIFF....WEBP)
            if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
                bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() && bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
            ) return true
            // BMP
            if (bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte()) return true
            return false
        }
    }
}
