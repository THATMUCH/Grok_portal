package com.portalmuse.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class UpdatesTest {
    private val server = MockWebServer()
    private val target = File.createTempFile("update", ".apk")

    @After fun stop() {
        server.shutdown()
        target.delete()
    }

    private val file = ByteArray(200_000) { (it % 251).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }

    private fun answer(tag: String = "build-34", name: String = "portal-muse.apk", url: String = "u", size: Int = 5) =
        JSONObject().put("tag_name", tag).put(
            "assets",
            JSONArray().put(JSONObject().put("name", "licenses.zip")).put(
                JSONObject().put("name", name).put("browser_download_url", url).put("size", size)
                    .put("digest", "sha256:$sum"),
            ),
        )

    @Test fun aReleaseOfTheAppIsRead() {
        assertEquals(Release(34, "u", 5, sum), Releases.parse(answer().toString()))
        assertNull(Releases.parse(answer().put("assets", JSONArray()).toString()))
        for (other in listOf(answer(tag = "v1.0"), answer(tag = "build-0"), answer(tag = "build-34x"),
            answer(name = "other.apk"), answer(url = ""), answer(size = 0), answer(size = 300_000_000),
            answer().put("draft", true), answer().put("prerelease", true))) {
            assertNull(other.toString(), Releases.parse(other.toString()))
        }
        assertNull(Releases.parse("<html>"))
    }

    @Test fun onlyGitHubIsContacted() {
        for (good in listOf("https://api.github.com/x", "https://github.com/a/b",
            "https://release-assets.githubusercontent.com/f")) {
            assertTrue(good, Releases.isGitHub(good.toHttpUrl()))
        }
        for (bad in listOf("http://github.com/a", "https://github.com:8443/a", "https://github.com.evil.example/a",
            "https://evilgithubusercontent.com/a", "https://192.168.1.2/a")) {
            assertFalse(bad, Releases.isGitHub(bad.toHttpUrl()))
        }
    }

    private fun client(permitted: (String) -> Boolean = { true }): UpdateClient {
        server.start()
        return UpdateClient(
            OkHttpClient(), "test", "owner/app", server.url("/").toString().removeSuffix("/"),
            permitted = { permitted(it.encodedPath) },
        )
    }

    private fun release(size: Int = file.size, sha: String? = sum) =
        Release(34, server.url("/download").toString(), size.toLong(), sha)

    @Test fun theLatestReleaseIsAsked() {
        val updates = client()
        server.enqueue(MockResponse().setBody(answer().toString()))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(34, updates.latest()?.build)
        assertEquals("/repos/owner/app/releases/latest", server.takeRequest().path)
        assertNull(updates.latest())
        assertThrows(IOException::class.java) { updates.latest() }
    }

    @Test fun theFileIsDownloadedThroughCheckedRedirects() {
        val updates = client { it != "/elsewhere" }
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/file"))
        server.enqueue(MockResponse().setBody(Buffer().write(file)))
        val seen = mutableListOf<Int>()
        updates.download(release(), target, seen::add)
        assertArrayEquals(file, target.readBytes())
        assertEquals(100, seen.last())
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"))
        assertThrows(IOException::class.java) { updates.download(release(), target) }
        assertEquals(3, server.requestCount)
    }

    @Test fun aWrongFileIsNotKept() {
        val updates = client()
        for (wrong in listOf(release(size = file.size - 1), release(size = file.size + 1),
            release(sha = "0".repeat(64)))) {
            server.enqueue(MockResponse().setBody(Buffer().write(file)))
            assertThrows(IOException::class.java) { updates.download(wrong, target) }
            assertFalse(target.exists())
        }
    }
}
