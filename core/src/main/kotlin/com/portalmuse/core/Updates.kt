// Updates of the app itself, from the releases of its GitHub repository.
package com.portalmuse.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

private const val MAX_ANSWER_BYTES = 1024 * 1024L
private const val MAX_APK_BYTES = 200L * 1024 * 1024
private const val MAX_REDIRECTS = 5

/** [build]: the version code. [sha256]: of the file, when the release states it. */
data class Release(val build: Int, val url: String, val size: Long, val sha256: String?)

object Releases {
    /** The file a release must carry. */
    const val ASSET = "portal-muse.apk"
    private val TAG = Regex("build-([1-9][0-9]{0,8})")
    private val DIGEST = Regex("sha256:([0-9a-f]{64})")

    /** The release described by GitHub's answer; `null` if it is not one of the app's. */
    fun parse(answer: String): Release? {
        val release = try {
            JSONObject(answer)
        } catch (e: JSONException) {
            return null
        }
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val build = TAG.matchEntire(release.optString("tag_name"))?.groupValues?.get(1)?.toInt() ?: return null
        val assets = release.optJSONArray("assets") ?: return null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            if (asset.optString("name") != ASSET) continue
            val url = asset.optString("browser_download_url")
            val size = asset.optLong("size")
            if (url.isEmpty() || size !in 1..MAX_APK_BYTES) return null
            return Release(build, url, size, DIGEST.matchEntire(asset.optString("digest"))?.groupValues?.get(1))
        }
        return null
    }

    /** Only GitHub over https: its site, and the hosts it sends downloads to. */
    fun isGitHub(url: HttpUrl): Boolean = url.isHttps && url.port == 443 &&
        (url.host == "api.github.com" || url.host == "github.com" || url.host.endsWith(".githubusercontent.com"))
}

/**
 * [repository]: `owner/name`, fixed when the app is built. What is downloaded is only a file: the caller checks
 * who signed it before installing.
 */
class UpdateClient(
    client: OkHttpClient,
    private val userAgent: String,
    private val repository: String,
    private val api: String = "https://api.github.com",
    private val permitted: (HttpUrl) -> Boolean = Releases::isGitHub,
) {
    // Each hop is checked before it is followed.
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** The latest release; `null` if there is none. Blocking. */
    @Throws(IOException::class)
    fun latest(): Release? = get("$api/repos/$repository/releases/latest").use { response ->
        if (response.code == 404) return null
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        val source = response.body?.source() ?: throw IOException("empty answer")
        if (source.request(MAX_ANSWER_BYTES + 1)) throw IOException("answer too large")
        Releases.parse(source.buffer.readUtf8())
    }

    /** Writes the release's file to [into]; it is removed unless complete and as announced. Blocking. */
    @Throws(IOException::class)
    fun download(release: Release, into: File, progress: (percent: Int) -> Unit = {}) {
        var complete = false
        try {
            get(release.url).use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val source = response.body?.byteStream() ?: throw IOException("empty answer")
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                var shown = -1
                into.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        written += read
                        if (written > release.size) throw IOException("file larger than announced")
                        digest.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                        val percent = (written * 100 / release.size).toInt()
                        if (percent / 10 != shown / 10) progress(percent.also { shown = it })
                    }
                }
                if (written != release.size) throw IOException("file incomplete")
                val sum = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
                if (release.sha256 != null && release.sha256 != sum) throw IOException("file altered")
                complete = true
            }
        } finally {
            if (!complete) into.delete()
        }
    }

    private fun get(address: String): Response {
        var url = address.toHttpUrlOrNull() ?: throw IOException("invalid address")
        repeat(MAX_REDIRECTS) {
            if (!permitted(url)) throw IOException("address not allowed")
            val response = client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute()
            if (response.code !in 300..399) return response
            val next = response.header("Location")?.let(url::resolve)
            response.close()
            url = next ?: throw IOException("redirect without an address")
        }
        throw IOException("too many redirects")
    }
}
