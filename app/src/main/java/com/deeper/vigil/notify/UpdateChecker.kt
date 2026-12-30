package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manual update check against the public GitHub releases of Vigil.
 *
 * No token, no polling, no auto-download: the owner taps the button in
 * Settings and gets an Arabic answer with the release link when a newer
 * version exists. [checkNow] blocks on the network, so callers must run it
 * off the main thread. It never throws.
 */
object UpdateChecker {

    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/Deeper1deep/Vigil/releases/latest"
    private const val RELEASES_PAGE_URL =
        "https://github.com/Deeper1deep/Vigil/releases"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_BODY_CHARS = 512 * 1024

    /** Blocking; call off-main. Returns an Arabic, user-ready result. */
    fun checkNow(context: Context): String {
        val current = currentVersion(context)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Vigil-Android/$current")
            }
            when (val code = connection.responseCode) {
                200 -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                    if (body.length > MAX_BODY_CHARS) return unreachable()
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name").trim()
                    if (tag.isEmpty()) return unreachable()
                    val url = json.optString("html_url").trim()
                        .takeIf { it.startsWith("https://github.com/") }
                        ?: RELEASES_PAGE_URL
                    updateMessage(current, tag, url)
                }
                // GitHub answers 404 for /releases/latest when the repo has
                // no published release yet; that is not a network failure.
                404 -> "مفيش إصدارات منشورة لسه على GitHub. إصدارك الحالي: $current."
                else -> unreachable(code)
            }
        } catch (error: Exception) {
            unreachable()
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun unreachable(code: Int? = null): String =
        "مش قادر أوصل لخدمة التحديثات دلوقتي" +
            (if (code != null) " (HTTP $code)" else "") +
            ". اتأكد من الإنترنت وجرّب تاني بعدين."

    private fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "0"

    /** Arabic result for a known latest [tag]; pure for unit tests. */
    internal fun updateMessage(current: String, tag: String, releaseUrl: String): String =
        if (compareVersions(tag, current) > 0) {
            "فيه تحديث جديد: $tag (إصدارك الحالي $current).\n$releaseUrl"
        } else {
            "إصدارك محدّث ($current). مفيش تحديث أحدث منشور."
        }

    /**
     * Semver-ish compare: optional leading "v", dot-separated numbers,
     * missing parts count as 0, "-beta"/"+build" suffixes are ignored.
     * Returns negative/zero/positive like [Comparable.compareTo].
     */
    internal fun compareVersions(first: String, second: String): Int {
        val a = versionParts(first)
        val b = versionParts(second)
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun versionParts(version: String): List<Int> =
        version.trim()
            .removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
}
