package com.portalmuse.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AvatarTest {
    private val executor = Executors.newCachedThreadPool()
    private var session: LinkSession? = null

    @After fun stop() {
        session?.stop()
        executor.shutdownNow()
    }

    private fun file(media: String, appearance: String) =
        "/api/gadget/identity/avatar?variant=base&media=$media&appearance=$appearance"

    private fun pair(media: String) =
        """{"light":"${file(media, "light")}","dark":"${file(media, "dark")}"}"""

    private val identity = """{"ok":true,"result":{"name":"x","updated_ms":1795625000123,"avatar":{
        "image":${pair("image")},"other":1,
        "video_variants":{"idle":${pair("idle")},"working":${pair("working")},"waking":null,"odd":42,"Bad Name":{}}}}}"""

    private fun present(json: String) = (AvatarParser.parse(json) as AvatarIdentity.Present).avatar

    @Test fun identityGivesTheImageAndTheVideos() {
        val avatar = present(identity)
        assertEquals(file("image", "light"), avatar.imagePath)
        assertEquals("1795625000123", avatar.revision)
        assertEquals(mapOf("idle" to file("idle", "light"), "working" to file("working", "light")), avatar.videos)
        assertEquals(file("image", "dark"), avatar.forDarkScreen().imagePath)
        assertEquals(file("idle", "dark"), avatar.forDarkScreen().videos["idle"])
        assertTrue("api" !in avatar.toString())
    }

    @Test fun aDarkScreenGetsTheDarkSetOnlyWhenItIsComplete() {
        fun parse(image: String, videos: String) =
            present("""{"ok":true,"result":{"avatar":{"image":$image,"video_variants":$videos}}}""").forDarkScreen()
        val lightOnly = """{"idle":{"light":"${file("idle", "light")}"}}"""
        assertEquals(file("image", "light"), parse(pair("image"), lightOnly).imagePath)
        assertEquals(file("image", "light"), parse("""{"light":"${file("image", "light")}"}""", lightOnly).imagePath)
        assertEquals(file("image", "dark"), parse("""{"dark":"${file("image", "dark")}"}""", "{}").imagePath)
        assertEquals("", present("""{"ok":true,"result":{"avatar":{"image":${pair("image")}}}}""").revision)
    }

    @Test fun missingOrInvalidAvatarsAreTold() {
        for (absent in listOf("""{"ok":true,"result":{}}""", """{"ok":true,"result":{"avatar":null}}""",
            """{"ok":true,"result":{"avatar":{"video_variants":{}}}}""")) {
            assertEquals(absent, AvatarIdentity.None, AvatarParser.parse(absent))
        }
        for (bad in listOf("{}", "x", """{"ok":false}""", """{"ok":true,"result":{"updated_ms":"soon"}}""",
            """{"ok":true,"result":{"avatar":{"image":{"light":"/fs/raw/x.webp"}}}}""",
            """{"ok":true,"result":{"avatar":{"image":"x"}}}""")) {
            assertEquals(bad, AvatarIdentity.Unknown, AvatarParser.parse(bad))
        }
    }

    /** The description is for diagnosis: field names, no values. */
    @Test fun theShapeNamesFieldsOnly() {
        val shape = AvatarParser.shape(identity)
        assertTrue(shape, "image" in shape && "idle" in shape && "working" in shape)
        assertTrue(shape, "gadget" !in shape && "1795" !in shape && "Bad Name" !in shape)
    }

    @Test fun onlyAvatarUrlsOfTheGadgetApiAreRequested() {
        assertTrue(AvatarParser.isFileUrl(file("image", "light")))
        val prefix = "/api/gadget/identity/avatar?"
        for (bad in listOf(prefix, "/fs/raw/x", "https://example.com$prefix", "${prefix}a b", "${prefix}a#b",
            "${prefix}a\nb", "${prefix}é", prefix + "a".repeat(600))) {
            assertFalse(bad.take(60), AvatarParser.isFileUrl(bad))
        }
    }

    private fun mp4(size: Int) = ByteArray(size) { (it % 249).toByte() }

    /** VM that serves [file] in ranges; [cap] limits the size of an answer, [ranges] ignores them. */
    private fun fileVm(file: ByteArray, cap: Int = Int.MAX_VALUE, ranges: Boolean = true, contentRange: Boolean = true) = FakeVm(
        onRequest = { call ->
            if (call.path == "/api/gadget/identity") {
                sendFrame(ServiceFrame.Response(call.streamId, 200, identity.toByteArray(), endBody = true))
            } else if (!ranges) {
                sendFrame(ServiceFrame.Response(call.streamId, 200, file, endBody = true))
            } else {
                val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(call.headers.getValue("Range"))!!.destructured
                val start = from.toInt()
                if (start >= file.size) {
                    sendFrame(ServiceFrame.Response(call.streamId, 416, endBody = true))
                } else {
                    val end = minOf(to.toInt() + 1, file.size, start + minOf(cap, file.size))
                    val headers = if (contentRange) listOf("content-range" to "bytes $start-${end - 1}/${file.size}") else emptyList()
                    sendFrame(ServiceFrame.Response(call.streamId, 206, file.copyOfRange(start, end), true, headers))
                }
            }
        },
        onMessage = { send(JSONObject().put("id", it.getString("id")).put("ok", true)) },
    )

    private fun connect(vm: FakeVm): AvatarClient {
        val registered = CountDownLatch(1)
        val link = LinkSession(
            vm, DeviceDescription("homelink-abcdef", "p", "1", "m", "M"), DeviceCommands({ JSONObject() }, "x"),
            executor, onRegistered = { registered.countDown() },
        )
        session = link
        executor.execute { link.run() }
        assertTrue(registered.await(5, TimeUnit.SECONDS))
        return AvatarClient(link, chunkBytes = 10_000, timeoutMillis = 2_000)
    }

    private fun download(client: AvatarClient, max: Int = 1_000_000): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (client.download(file("idle", "light"), max, out)) out.toByteArray() else null
    }

    @Test fun identityAndFilesComeFromTheGadgetApi() {
        val vm = fileVm(mp4(10))
        val result = connect(vm).identity()
        assertTrue(result?.first is AvatarIdentity.Present)
        val call = vm.calls.take()
        assertEquals(ServiceType.GADGET, call.service)
        assertEquals("/api/gadget/identity", call.path)
        assertEquals("GET", call.verb)
    }

    @Test fun filesAreReadInRanges() {
        val file = mp4(35_000)
        val vm = fileVm(file)
        assertArrayEquals(file, download(connect(vm)))
        val ranges = vm.calls.map { it.headers.getValue("Range") }
        assertEquals(listOf("bytes=0-9999", "bytes=10000-19999", "bytes=20000-29999", "bytes=30000-34999"), ranges)
        assertEquals(file("idle", "light"), vm.calls.first().path)
        assertEquals(ServiceType.GADGET, vm.calls.first().service)
    }

    @Test fun aServerCappingResponsesStillGivesTheWholeFile() {
        val file = mp4(25_000)
        assertArrayEquals(file, download(connect(fileVm(file, cap = 4_096))))
    }

    @Test fun withoutContentRangeTheEndIsFoundByAsking() {
        val file = mp4(20_000)
        assertArrayEquals(file, download(connect(fileVm(file, contentRange = false))))
    }

    @Test fun aServerIgnoringRangesGivesTheWholeFile() {
        val file = mp4(50_000)
        assertArrayEquals(file, download(connect(fileVm(file, ranges = false))))
    }

    @Test fun oversizedFilesAreRefused() {
        assertNull(download(connect(fileVm(mp4(30_000))), max = 20_000))
    }

    @Test fun aLostSessionFailsTheDownload() {
        val vm = FakeVm(onRequest = { close() }, onMessage = { send(JSONObject().put("id", it.getString("id")).put("ok", true)) })
        assertNull(download(connect(vm)))
    }
}
