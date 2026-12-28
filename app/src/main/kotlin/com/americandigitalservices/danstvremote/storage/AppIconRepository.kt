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
import okhttp3.Request
import java.io.File
import java.net.URI

/**
 * Resolves & disk-caches TV app icons strictly over the local network:
 * 1. Disk cache (`cacheDir/app_icons_v1`)
 * 2. Direct local-LAN TV endpoint (`TVApp.iconUrl` — Roku `/query/icon/<id>`, LG webOS, Fire TV,
 *    Sony Bravia) using our LAN OkHttp client so self-signed local TV HTTPS endpoints work seamlessly.
 *
 * Strictly zero off-device/public-internet lookups are ever made for installed app IDs or names;
 * TVs that don't serve icons directly over LAN render local offline brand tiles in the UI.
 */
class AppIconRepository(cacheRootDir: File) {
    private val iconDir = File(cacheRootDir, "app_icons_v1").apply { mkdirs() }
    private val lanClient = OkHttpLanClient.sessionClient(connectTimeoutMs = 3_000, readTimeoutMs = 5_000)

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

        // Direct TV-provided local-LAN icon URL only (Roku, LG, Fire TV, Sony)
        val directUrl = app.iconUrl?.trim().orEmpty()
        if (isLocalNetworkUrl(directUrl)) {
            val bytes = downloadLanBytes(directUrl)
            if (bytes != null && isLikelyImage(bytes)) {
                saveAtomic(target, bytes)
                return target.absolutePath
            }
        }
        return null
    }

    private fun downloadLanBytes(url: String): ByteArray? = runCatching {
        lanClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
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
