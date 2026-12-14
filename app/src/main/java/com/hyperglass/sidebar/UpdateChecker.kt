package com.hyperglass.sidebar

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppRelease(
    val version: String,
    val tag: String,
    val releaseUrl: String,
    val downloadUrl: String?,
    val notes: String
)

object UpdateChecker {

    private const val API_URL =
        "https://api.github.com/repos/${BuildConfig.GITHUB_REPOSITORY}/releases/latest"
    private const val USER_AGENT = "HyperGlassSidebar-Android"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000

    fun check(onResult: (AppRelease?) -> Unit) {
        Thread {
            val release = runCatching { fetchLatestRelease() }.getOrNull()
            Handler(Looper.getMainLooper()).post { onResult(release) }
        }.start()
    }

    fun isNewer(latest: String, current: String): Boolean {
        val latestParts = versionParts(latest)
        val currentParts = versionParts(current)
        for (index in 0 until maxOf(latestParts.size, currentParts.size)) {
            val latestPart = latestParts.getOrElse(index) { 0 }
            val currentPart = currentParts.getOrElse(index) { 0 }
            if (latestPart != currentPart) return latestPart > currentPart
        }
        return false
    }

    private fun fetchLatestRelease(): AppRelease? {
        val connection = URL(API_URL).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            if (connection.responseCode !in 200..299) return null
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(payload)
            val tag = json.optString("tag_name").trim()
            if (tag.isEmpty()) return null
            AppRelease(
                version = normalizeVersion(tag),
                tag = tag,
                releaseUrl = json.optString("html_url"),
                downloadUrl = findApkUrl(json.optJSONArray("assets") ?: JSONArray()),
                notes = json.optString("body").trim()
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun findApkUrl(assets: JSONArray): String? {
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                return asset.optString("browser_download_url").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun normalizeVersion(version: String): String =
        version.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')

    private fun versionParts(version: String): List<Int> = normalizeVersion(version)
        .split('.')
        .map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
}
