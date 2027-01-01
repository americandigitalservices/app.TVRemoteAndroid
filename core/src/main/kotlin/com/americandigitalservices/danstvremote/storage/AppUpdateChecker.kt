package com.americandigitalservices.danstvremote.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val version: String,
    val releaseUrl: String,
    val apkDownloadUrl: String?,
)

sealed class UpdateCheckState {
    data object Idle : UpdateCheckState()
    data object Checking : UpdateCheckState()
    data class UpToDate(val currentVersion: String) : UpdateCheckState()
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckState()
    data class Error(val message: String) : UpdateCheckState()
}

/**
 * Lightweight, privacy-respecting GitHub Releases update checker (Android counterpart to Sparkle 2).
 * Only connects when the user explicitly taps "Check for Updates" in Settings.
 */
object AppUpdateChecker {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/americandigitalservices/app.TVRemoteAndroid/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatestRelease(currentVersion: String): UpdateCheckState = withContext(Dispatchers.IO) {
        runCatching {
            val cleanCurrent = normalizeVersion(currentVersion)
            val req = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "DansTVRemote-Android/$cleanCurrent")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext UpdateCheckState.UpToDate(cleanCurrent)
                }
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckState.Error("Update check failed (HTTP ${resp.code})")
                }
                val raw = resp.body?.string()
                    ?: return@withContext UpdateCheckState.Error("Empty response from GitHub Releases")
                val release = parseLatestReleaseJson(raw)
                    ?: return@withContext UpdateCheckState.Error("Could not parse release metadata")
                if (compareSemver(cleanCurrent, release.version) < 0) {
                    UpdateCheckState.UpdateAvailable(release)
                } else {
                    UpdateCheckState.UpToDate(cleanCurrent)
                }
            }
        }.getOrElse { err ->
            UpdateCheckState.Error(err.message ?: "Could not reach GitHub")
        }
    }

    fun normalizeVersion(version: String): String =
        version.trim().removePrefix("v").removePrefix("V").substringBefore("-")

    fun compareSemver(a: String, b: String): Int {
        val pa = normalizeVersion(a).split(".").map { it.toIntOrNull() ?: 0 }
        val pb = normalizeVersion(b).split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size, 3)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun parseLatestReleaseJson(rawJson: String): ReleaseInfo? = runCatching {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull
            ?: "https://github.com/americandigitalservices/app.TVRemoteAndroid/releases/latest"
        val apkUrl = root["assets"]?.jsonArray
            ?.mapNotNull { it.jsonObject["browser_download_url"]?.jsonPrimitive?.contentOrNull }
            ?.firstOrNull { it.endsWith(".apk", ignoreCase = true) }
        ReleaseInfo(
            version = normalizeVersion(tag),
            releaseUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
        )
    }.getOrNull()
}
