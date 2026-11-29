package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GrokGadgetTest {
    private fun spec(description: String, required: JSONObject = JSONObject(), optional: JSONObject = JSONObject()) =
        JSONObject().put("description", description).put("required", required).put("optional", optional)

    private val specs = JSONObject()
        .put("display.notify", spec("Show a banner.", JSONObject().put("text", JSONObject().put("type", "string").put("description", "Text."))))
        .put("audio.volume", spec("x".repeat(400), JSONObject().put("percent", JSONObject().put("type", "integer"))))
        .put("device.secret", spec("Not offered."))

    @Test
    fun convertsMuseSpecsToSchemas() {
        val (names, schemas) = GrokProtocol.capabilities(specs, rewrite = { it.replace("banner", "bannière") })
        assertEquals(listOf("display.notify", "audio.volume", "state"), names)
        val notify = schemas.getJSONObject("display.notify")
        assertEquals("Show a bannière.", notify.getString("description"))
        assertEquals("string", notify.getJSONObject("properties").getJSONObject("text").getString("type"))
        assertEquals(JSONArray().put("text").toString(), notify.getJSONArray("required").toString())
        assertTrue(schemas.getJSONObject("audio.volume").getString("description").length <= 300)
    }

    @Test
    fun eventsAreDeclared() {
        val event = JSONObject().put("type", "object").put("description", "Answer.")
        val (names, schemas) = GrokProtocol.capabilities(specs, events = mapOf("ask.answer" to event))
        assertEquals(listOf("display.notify", "audio.volume", "ask.answer", "state"), names)
        assertEquals("event", schemas.getJSONObject("ask.answer").getString("x-grok-gadgets-kind"))
    }

    @Test
    fun shortensAtSentence() {
        val text = "First sentence here. " + "y".repeat(400)
        assertEquals("First sentence here.", GrokProtocol.shorten(text, 50))
    }

    /** A scripted gateway: checks each request and answers the next reply. */
    private class FakeLink(val replies: MutableList<JSONObject>, val onEmpty: () -> Unit) : GrokLink {
        val sent = mutableListOf<JSONObject>()
        override fun exchange(frame: JSONObject): JSONObject {
            sent += frame
            if (replies.isEmpty()) { onEmpty(); throw java.io.IOException("end") }
            return replies.removeAt(0)
        }
        override fun close() {}
    }

    @Test
    fun runsCommandsAndAcksWithState() {
        val ran = mutableListOf<String>()
        lateinit var client: GrokGadgetClient
        val command = JSONObject().put("command_id", "c1").put("capability", "display.notify")
            .put("arguments", JSONObject().put("text", "Bonjour"))
        val link = FakeLink(mutableListOf(
            JSONObject().put("ok", true),                                                // hello
            JSONObject().put("ok", true).put("commands", JSONArray().put(command)),      // poll
            JSONObject().put("ok", true),                                                // ack
            JSONObject().put("ok", true).put("commands", JSONArray().put(command)),      // duplicate
        )) { client.stop() }
        client = GrokGadgetClient(
            "portal-mini", "t".repeat(32), "Portal Mini", "1.0", listOf("display.notify", "state"), JSONObject(),
            connect = { link },
            run = { name, args -> ran += name + ":" + args.getString("text"); JSONObject().put("ok", true).put("payload", JSONObject().put("shown", true)) },
            baseState = { JSONObject().put("screen", "home") },
            sleep = {},
        )
        client.runForever()
        assertEquals(listOf("display.notify:Bonjour"), ran) // the duplicate is not run twice
        val hello = link.sent[0]
        assertEquals("hello", hello.getString("type"))
        assertEquals("0.1.0", hello.getString("protocol_version"))
        assertEquals(2500, link.sent[1].getInt("wait_ms"))
        val ack = link.sent[2]
        assertEquals("executed", ack.getString("status"))
        assertTrue(ack.getJSONObject("state").getJSONObject("last_result").getBoolean("ok"))
        assertEquals("home", ack.getJSONObject("state").getString("screen"))
    }

    @Test
    fun failedCommandSendsError() {
        lateinit var client: GrokGadgetClient
        val command = JSONObject().put("command_id", "c2").put("capability", "display.notify").put("arguments", JSONObject())
        val link = FakeLink(mutableListOf(
            JSONObject().put("ok", true),
            JSONObject().put("ok", true).put("commands", JSONArray().put(command)),
            JSONObject().put("ok", true),
        )) { client.stop() }
        client = GrokGadgetClient(
            "portal-mini", "t".repeat(32), "Portal Mini", "1.0", listOf("display.notify", "state"), JSONObject(),
            connect = { link }, run = { _, _ -> JSONObject().put("ok", false).put("error", "text is required") }, sleep = {},
        )
        client.runForever()
        val ack = link.sent[2]
        assertEquals("failed", ack.getString("status"))
        assertEquals("text is required", ack.getJSONObject("error").getString("message"))
        assertFalse(ack.getJSONObject("state").getJSONObject("last_result").getBoolean("ok"))
    }

    @Test
    fun rejectedTokenStopsRetryingQuickly() {
        var states = mutableListOf<GrokState>()
        lateinit var client: GrokGadgetClient
        val link = FakeLink(mutableListOf(
            JSONObject().put("ok", false).put("error", JSONObject().put("code", "unauthorized").put("message", "no")),
        )) {}
        client = GrokGadgetClient(
            "portal-mini", "t".repeat(32), "Portal Mini", "1.0", listOf("state"), JSONObject(),
            connect = { link }, run = { _, _ -> JSONObject() }, onState = { s, _ -> states.add(s) },
            sleep = { if (it >= 60_000) client.stop() },
        )
        client.runForever()
        assertTrue(GrokState.Rejected in states)
    }
}
