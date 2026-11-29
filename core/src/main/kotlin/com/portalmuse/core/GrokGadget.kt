package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.net.ssl.SSLSocketFactory

/**
 * Grok Gadgets device protocol 0.1.0 (https://grokgadgets.org): LF-delimited JSON, one request then one
 * reply, the gateway never speaks first. hello -> poll (long-poll) -> command -> ack with state; state
 * reports in between. The commands are the same [CommandSet]s Muse gets, exposed as at most 16 capabilities.
 */
object GrokProtocol {
    const val VERSION = "0.1.0"
    const val MAX_CAPABILITIES = 16
    const val MAX_HELLO_BYTES = 16_384
    const val MAX_DESCRIPTION = 300
    const val MAX_REPLY_BYTES = 2_048

    /** Capabilities offered, in order of preference, when the device has them (state is added last). */
    val PREFERRED = listOf(
        "display.notify", "display.show_page", "display.show_images", "display.tiles", "display.close",
        "display.recipe", "display.ask", "home.set_cards", "timer.start", "timer.cancel", "audio.volume",
        "lights.set", "radio.play", "radio.stop", "alarm.set", "timer.list", "lights.list",
    )

    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
    fun validId(id: String) = ID.matches(id)

    /** At most [MAX_DESCRIPTION] characters, cut at the end of a sentence when possible. */
    fun shorten(text: String, max: Int = MAX_DESCRIPTION): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= max) return clean
        val cut = clean.take(max)
        val end = cut.lastIndexOf(". ")
        return if (end >= max / 3) cut.take(end + 1) else cut.take(max - 1).trimEnd() + "…"
    }

    /**
     * A Muse spec ({description, required: {name: {type, description}}, optional: {...}}) as an inline
     * JSON Schema Draft 2020-12 object. [fieldDescriptions] false drops the field texts to save bytes.
     */
    fun schemaOf(spec: JSONObject, rewrite: (String) -> String = { it }, fieldDescriptions: Boolean = true): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        fun add(group: JSONObject?, mandatory: Boolean) {
            group ?: return
            for (name in group.keySet().sorted()) {
                val field = group.optJSONObject(name) ?: JSONObject()
                val property = JSONObject()
                when (val type = field.optString("type")) {
                    "string", "integer", "number", "boolean", "array", "object" -> property.put("type", type)
                    else -> {}
                }
                val text = field.optString("description")
                if (fieldDescriptions && text.isNotBlank()) property.put("description", shorten(rewrite(text), 160))
                properties.put(name, property)
                if (mandatory) required.put(name)
            }
        }
        add(spec.optJSONObject("required"), true)
        add(spec.optJSONObject("optional"), false)
        val schema = JSONObject().put("type", "object")
            .put("description", shorten(rewrite(spec.optString("description").ifBlank { "A Portal command." })))
            .put("properties", properties)
        if (required.length() > 0) schema.put("required", required)
        return schema
    }

    /** Names and schemas that fit the protocol limits: 15 commands + `state`, a hello under 16 KiB. */
    fun capabilities(
        specs: JSONObject,
        rewrite: (String) -> String = { it },
        events: Map<String, JSONObject> = emptyMap(),
    ): Pair<List<String>, JSONObject> {
        val names = PREFERRED.filter(specs::has).take(MAX_CAPABILITIES - 1 - events.size)
        fun build(fields: Boolean) = JSONObject().apply {
            names.forEach { put(it, schemaOf(specs.getJSONObject(it), rewrite, fields)) }
            events.forEach { (name, schema) -> put(name, JSONObject(schema.toString()).put("x-grok-gadgets-kind", "event")) }
        }
        var schemas = build(true)
        if (schemas.toString().toByteArray().size > MAX_HELLO_BYTES - 2_500) schemas = build(false)
        return (names + events.keys + "state") to schemas
    }
}

/** One open link to the gateway: one line out, one line back. */
interface GrokLink : Closeable {
    fun exchange(frame: JSONObject): JSONObject
}

/** Over a socket: plain TCP (loopback, `adb reverse`) or TLS that pins the gateway's CA. */
class SocketGrokLink(private val socket: Socket) : GrokLink {
    private val output: OutputStream = socket.getOutputStream()
    private val input = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))

    override fun exchange(frame: JSONObject): JSONObject {
        output.write((frame.toString() + "\n").toByteArray(StandardCharsets.UTF_8))
        output.flush()
        val line = input.readLine() ?: throw IOException("gateway closed the connection")
        if (line.length > GrokProtocol.MAX_REPLY_BYTES * 2) throw IOException("reply too long")
        return JSONObject(line)
    }

    override fun close() = socket.close()

    companion object {
        /** [tls] null means plain TCP, for 127.0.0.1 only. The read timeout covers a 2.5 s long-poll. */
        fun open(host: String, port: Int, tls: SSLSocketFactory?, timeoutMs: Int = 15_000): SocketGrokLink {
            val raw = Socket()
            raw.connect(InetSocketAddress(host, port), timeoutMs)
            raw.soTimeout = timeoutMs
            val socket = if (tls == null) raw else (tls.createSocket(raw, host, port, true) as javax.net.ssl.SSLSocket)
                .also { it.startHandshake() }
            return SocketGrokLink(socket)
        }
    }
}

enum class GrokState { Stopped, Connecting, Online, Rejected }

/**
 * Keeps one gadget session open with capped backoff. [run] executes a command and answers like a
 * [CommandSet] ({ok, payload} or {ok: false, error}); the payload is reported in the state as `last_result`,
 * because an ack carries no payload.
 */
class GrokGadgetClient(
    private val deviceId: String,
    private val token: String,
    private val model: String,
    private val firmware: String,
    private val capabilities: List<String>,
    private val schemas: JSONObject,
    private val connect: () -> GrokLink,
    private val run: (String, JSONObject) -> JSONObject,
    private val baseState: () -> JSONObject = { JSONObject() },
    private val onState: (GrokState, String?) -> Unit = { _, _ -> },
    private val log: (String) -> Unit = {},
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var running = true
    @Volatile private var link: GrokLink? = null
    private val bootId = "boot-" + UUID.randomUUID().toString().replace("-", "").take(12)
    private val seen = LinkedHashSet<String>()
    private var lastResult: JSONObject? = null
    private var longPoll = true
    private val events = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, JSONObject>>()
    private var eventSeq = 0

    /** Queues an event (for example the answer to a question); sent on the session thread. */
    fun emit(name: String, data: JSONObject) { events.add(name to data) }

    init {
        require(GrokProtocol.validId(deviceId)) { "invalid device id" }
        require(token.length in 16..256) { "token must be 16 to 256 characters" }
        require(capabilities.size in 1..GrokProtocol.MAX_CAPABILITIES)
    }

    fun stop() {
        running = false
        try { link?.close() } catch (_: IOException) {}
        onState(GrokState.Stopped, null)
    }

    /** Blocks until [stop]. */
    fun runForever() {
        var backoff = 1_000L
        while (running) {
            onState(GrokState.Connecting, null)
            val outcome = try {
                session()
            } catch (e: Exception) {
                log("grok session ended: ${e.javaClass.simpleName}: ${e.message}")
                Outcome.Retry
            } finally {
                try { link?.close() } catch (_: IOException) {}
                link = null
            }
            if (!running) break
            when (outcome) {
                Outcome.Rejected -> { onState(GrokState.Rejected, "token rejected"); sleep(60_000) }
                Outcome.Online -> backoff = 1_000L
                Outcome.Retry -> {}
            }
            sleep(backoff)
            backoff = (backoff * 2).coerceAtMost(30_000L)
        }
    }

    fun state(): JSONObject {
        val state = JSONObject(baseState().toString())
        lastResult?.let { state.put("last_result", it) }
        return state
    }

    fun helloFrame(): JSONObject = JSONObject()
        .put("type", "hello").put("protocol_version", GrokProtocol.VERSION).put("token", token)
        .put("device", JSONObject()
            .put("device_id", deviceId).put("model", model.take(80)).put("firmware_version", firmware.take(32))
            .put("boot_id", bootId).put("simulated", false)
            .put("capabilities", JSONArray(capabilities))
            .put("capability_schemas", schemas)
            .put("state", state()))

    private enum class Outcome { Online, Retry, Rejected }

    private fun session(): Outcome {
        val opened = connect().also { link = it }
        val hello = opened.exchange(helloFrame())
        if (!hello.optBoolean("ok")) {
            val code = hello.optJSONObject("error")?.optString("code")
            log("grok hello refused: $code")
            return if (code == "unauthorized" || code == "revoked") Outcome.Rejected else Outcome.Retry
        }
        log("grok online as $deviceId")
        onState(GrokState.Online, null)
        var lastState = now()
        while (running) {
            val poll = JSONObject().put("type", "poll")
            if (longPoll) poll.put("wait_ms", 2_500)
            val reply = opened.exchange(poll)
            if (!reply.optBoolean("ok")) {
                when (reply.optJSONObject("error")?.optString("code")) {
                    "invalid_request" -> if (longPoll) { longPoll = false; continue } else return Outcome.Retry
                    "busy", "unavailable" -> { sleep(1_000); continue }
                    "unauthorized", "revoked" -> return Outcome.Rejected
                    else -> return Outcome.Online
                }
            }
            val commands = reply.optJSONArray("commands") ?: JSONArray()
            for (i in 0 until commands.length()) {
                val command = commands.optJSONObject(i) ?: continue
                if (!handle(opened, command)) return Outcome.Online
            }
            while (true) {
                val (name, data) = events.peek() ?: break
                eventSeq += 1
                val r = opened.exchange(JSONObject().put("type", "event").put("event_id", "$bootId-$eventSeq")
                    .put("name", name).put("data", data))
                val code = r.optJSONObject("error")?.optString("code")
                if (r.optBoolean("ok") || code == "unsupported_capability" || code == "invalid_event") events.poll()
                else return Outcome.Online
            }
            if (!longPoll) sleep(300)
            if (now() - lastState >= 3_000) {
                val r = opened.exchange(JSONObject().put("type", "state").put("state", state()))
                if (!r.optBoolean("ok") && r.optJSONObject("error")?.optString("code") == "stale_session") return Outcome.Online
                lastState = now()
            }
        }
        return Outcome.Online
    }

    /** false when the session must be reopened. */
    private fun handle(opened: GrokLink, command: JSONObject): Boolean {
        val id = command.optString("command_id")
        val capability = command.optString("capability")
        if (id.isEmpty() || !seen.add(id)) return true // Deduplicated within this boot.
        if (seen.size > 256) seen.remove(seen.first())
        val result = if (capability == "state" || capability !in capabilities) {
            JSONObject().put("ok", false).put("error", "unsupported capability")
        } else try {
            run(capability, command.optJSONObject("arguments") ?: JSONObject())
        } catch (e: RuntimeException) {
            JSONObject().put("ok", false).put("error", "command failed")
        }
        val ok = result.optBoolean("ok")
        lastResult = JSONObject().put("command_id", id).put("capability", capability).put("ok", ok).apply {
            val payload = result.opt("payload")
            if (payload != null) {
                val text = payload.toString()
                put("payload", if (text.length <= 1_500) payload else text.take(1_500) + "…")
            }
            if (!ok) put("error", result.optString("error", "failed").take(200))
        }
        val ack = JSONObject().put("type", "ack").put("command_id", id)
            .put("status", if (ok) "executed" else "failed").put("state", state())
        if (!ok) ack.put("error", JSONObject().put("code", "device_error")
            .put("message", result.optString("error", "failed").take(256)))
        val reply = opened.exchange(ack)
        if (!reply.optBoolean("ok")) {
            return when (reply.optJSONObject("error")?.optString("code")) {
                "late_ack", "unknown_command" -> true
                else -> false
            }
        }
        return true
    }
}
