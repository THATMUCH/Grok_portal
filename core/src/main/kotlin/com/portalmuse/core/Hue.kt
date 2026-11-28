// The local API of a Philips Hue bridge: pairing with its button, rooms, on/off and brightness.
package com.portalmuse.core

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

private const val MAX_ANSWER_BYTES = 1024 * 1024L
private const val MAX_ROOMS = 64
private const val MAX_SCENES = 200
private const val BRIGHTEST = 254
private const val LINK_BUTTON_NOT_PRESSED = 101

/** A colour or a shade of white: hue and saturation, or a colour temperature in mireds. */
enum class LightColor(val id: String, val hue: Int?, val temperature: Int?) {
    RED("red", 0, null), ORANGE("orange", 5_500, null), YELLOW("yellow", 10_500, null),
    GREEN("green", 25_500, null), BLUE("blue", 46_920, null), PURPLE("purple", 49_500, null),
    PINK("pink", 57_000, null), WARM("warm", null, 400), WHITE("white", null, 290), COOL("cool", null, 200);

    val label: String
        get() = when (this) {
            RED -> tr("Red", "Rouge")
            ORANGE -> "Orange"
            YELLOW -> tr("Yellow", "Jaune")
            GREEN -> tr("Green", "Vert")
            BLUE -> tr("Blue", "Bleu")
            PURPLE -> tr("Purple", "Violet")
            PINK -> tr("Pink", "Rose")
            WARM -> tr("Warm white", "Blanc chaud")
            WHITE -> tr("White", "Blanc")
            COOL -> tr("Cool white", "Blanc froid")
        }

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** A scene saved on the bridge, for the room [roomId]. */
data class Scene(val id: String, val name: String, val roomId: String)

/** A room or zone of the bridge. [brightness] in percent, `null` if nothing in it can be dimmed. */
data class Room(val id: String, val name: String, val on: Boolean, val brightness: Int?)

/** One exchange with the bridge. */
fun interface HueTransport {
    @Throws(IOException::class)
    fun call(method: String, path: String, body: String?): String
}

/** The bridge answered with an error; [type] is its own error number. */
class HueRefused(val type: Int) : IOException("the bridge refused the request (error $type)")

object Rooms {
    /** Stands for every light of the home. */
    const val ALL = "0"

    private val ARTICLE = Regex("^(?:le |la |les |l |the )")

    private fun fold(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    /** The name in [names] that [said] means, ignoring case, accents, punctuation and a leading article. */
    fun match(names: List<String>, said: String): String? {
        fun bare(text: String) = fold(text).replace(ARTICLE, "")
        val wanted = bare(said)
        if (wanted.isEmpty()) return null
        return names.firstOrNull { bare(it) == wanted }
    }
}

object HueApi {
    /** The key of this device on the bridge, or `null` while the bridge's button has not been pressed. */
    fun pair(transport: HueTransport): String? {
        val answer = transport.call("POST", "/api", JSONObject().put("devicetype", "portalmuse#portal").toString())
        return try {
            val first = JSONArray(answer).getJSONObject(0)
            val key = first.optJSONObject("success")?.opt("username") as? String
            if (key != null) {
                if (!KEY.matches(key)) throw IOException("unexpected key from the bridge")
                key
            } else {
                val type = first.optJSONObject("error")?.optInt("type", -1) ?: -1
                if (type == LINK_BUTTON_NOT_PRESSED) null else throw HueRefused(type)
            }
        } catch (e: JSONException) {
            throw IOException("unreadable answer from the bridge")
        }
    }

    /** Rooms and zones, by name. */
    fun rooms(transport: HueTransport, key: String): List<Room> {
        val answer = transport.call("GET", "/api/$key/groups", null)
        return try {
            if (answer.trimStart().startsWith("[")) throw refusal(JSONArray(answer))
            val groups = JSONObject(answer)
            groups.keys().asSequence().filter(ID::matches).mapNotNull { id ->
                val group = groups.optJSONObject(id) ?: return@mapNotNull null
                if (group.opt("type") != "Room" && group.opt("type") != "Zone") return@mapNotNull null
                val name = (group.opt("name") as? String)?.let(::stripControls)?.trim()?.take(40)
                    ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val level = group.optJSONObject("action")?.opt("bri") as? Number
                Room(
                    id, name, group.optJSONObject("state")?.opt("any_on") == true,
                    level?.let { Math.round(it.toInt() * 100f / BRIGHTEST).coerceIn(1, 100) },
                )
            }.sortedBy { it.name.lowercase() }.take(MAX_ROOMS).toList()
        } catch (e: JSONException) {
            throw IOException("unreadable answer from the bridge")
        }
    }

    /** The scenes of the rooms, by name. */
    fun scenes(transport: HueTransport, key: String): List<Scene> {
        val answer = transport.call("GET", "/api/$key/scenes", null)
        return try {
            if (answer.trimStart().startsWith("[")) throw refusal(JSONArray(answer))
            val scenes = JSONObject(answer)
            scenes.keys().asSequence().filter(SCENE::matches).mapNotNull { id ->
                val scene = scenes.optJSONObject(id) ?: return@mapNotNull null
                val room = (scene.opt("group") as? String)?.takeIf(ID::matches) ?: return@mapNotNull null
                val name = (scene.opt("name") as? String)?.let(::stripControls)?.trim()?.take(40)
                    ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Scene(id, name, room)
            }.sortedBy { it.name.lowercase() }.take(MAX_SCENES).toList()
        } catch (e: JSONException) {
            throw IOException("unreadable answer from the bridge")
        }
    }

    /** Recalls a scene in its room. */
    fun recall(transport: HueTransport, key: String, scene: Scene) {
        require(ID.matches(scene.roomId) && SCENE.matches(scene.id)) { "invalid scene" }
        send(transport, key, scene.roomId, JSONObject().put("scene", scene.id))
    }

    /**
     * [brightness] in percent; giving one, or a colour, switches the lights on, unless [on] says otherwise.
     * Lights that cannot show a colour keep theirs.
     */
    fun set(
        transport: HueTransport, key: String, roomId: String, on: Boolean?, brightness: Int?,
        color: LightColor? = null,
    ) {
        require(ID.matches(roomId)) { "invalid room" }
        require(on != null || brightness != null || color != null) { "nothing to change" }
        val change = JSONObject().put("on", on ?: true)
        if (brightness != null && on != false) {
            change.put("bri", Math.round(brightness.coerceIn(1, 100) * BRIGHTEST / 100f).coerceAtLeast(1))
        }
        if (color != null && on != false) {
            color.hue?.let { change.put("hue", it).put("sat", BRIGHTEST) }
            color.temperature?.let { change.put("ct", it) }
        }
        send(transport, key, roomId, change)
    }

    private fun send(transport: HueTransport, key: String, roomId: String, change: JSONObject) {
        val answer = transport.call("PUT", "/api/$key/groups/$roomId/action", change.toString())
        try {
            val results = JSONArray(answer)
            if ((0 until results.length()).any { results.optJSONObject(it)?.has("error") == true }) {
                throw refusal(results)
            }
        } catch (e: JSONException) {
            throw IOException("unreadable answer from the bridge")
        }
    }

    private fun refusal(results: JSONArray) = HueRefused(
        (0 until results.length()).firstNotNullOfOrNull { results.optJSONObject(it)?.optJSONObject("error") }
            ?.optInt("type", -1) ?: -1,
    )

    private val KEY = Regex("[A-Za-z0-9-]{10,128}")
    private val ID = Regex("[0-9]{1,6}")
    private val SCENE = Regex("[A-Za-z0-9-]{1,40}")
}

/**
 * Accepts one certificate only. A bridge signs its own, so the first one seen while its button is pressed is
 * remembered ([pin], SHA-256) and any other one is refused afterwards.
 */
class PinnedTrust(pin: String?) : X509TrustManager {
    @Volatile var pin: String? = pin
        private set

    @Synchronized
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        val seen = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        if (pin == null) pin = seen
        else if (pin != seen) throw CertificateException("not the bridge's certificate")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("no client certificates")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** HTTPS to a bridge on the home network; nothing else can be reached through it. */
class HueHttps(private val host: String, pin: String?) : HueTransport {
    private val trust = PinnedTrust(pin)

    /** The certificate accepted, to be stored after pairing. */
    val pin: String? get() = trust.pin

    private val client by lazy {
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        OkHttpClient.Builder()
            .sslSocketFactory(tls.socketFactory, trust)
            // The certificate itself is checked; it does not name an address.
            .hostnameVerifier { _, _ -> true }
            .followRedirects(false)
            .followSslRedirects(false)
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(4, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    init {
        require(isHomeAddress(host)) { "not an address of the home network" }
    }

    override fun call(method: String, path: String, body: String?): String {
        val url = HttpUrl.Builder().scheme("https").host(host).encodedPath(path).build()
        val request = Request.Builder().url(url)
            .method(method, body?.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("empty answer")
            if (source.request(MAX_ANSWER_BYTES + 1)) throw IOException("answer too large")
            return source.buffer.readUtf8()
        }
    }

    companion object {
        /** A private or link-local IPv4 address, written as numbers. */
        fun isHomeAddress(host: String): Boolean {
            val match = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})").matchEntire(host) ?: return false
            val parts = match.groupValues.drop(1).map(String::toInt)
            if (parts.any { it > 255 }) return false
            val (a, b) = parts
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
        }
    }
}

interface LightsHost {
    /** Blocking. */
    @Throws(IOException::class)
    fun rooms(): List<Room>

    /** Blocking; [roomId] may be [Rooms.ALL]. */
    @Throws(IOException::class)
    fun setRoom(roomId: String, on: Boolean?, brightness: Int?, color: LightColor?)

    /** Blocking. */
    @Throws(IOException::class)
    fun scenes(): List<Scene>

    /** Blocking. */
    @Throws(IOException::class)
    fun recall(scene: Scene)
}

class LightsCommands(private val host: LightsHost) : CommandSet {
    override fun specs(): Map<String, JSONObject> = linkedMapOf(
        LIST to Specs.of(
            "List the rooms of the home's Philips Hue lights, their state and their saved scenes.", JSONObject(),
            JSONObject(),
        ),
        SET to Specs.of(
            "Switch, dim or colour the lights of a room, or recall one of its scenes. Give `on`, `brightness`, " +
                "`color` or `scene`.",
            JSONObject().put("room", Specs.field("string", "A room name from $LIST, or \"all\".")),
            JSONObject()
                .put("on", Specs.field("boolean", "Switch on or off."))
                .put("brightness", Specs.field("integer", "1 to 100 percent."))
                .put("color", Specs.field("string", "One of: " + LightColor.entries.joinToString { it.id } + "."))
                .put("scene", Specs.field("string", "A scene name of that room, from $LIST.")),
        ),
    )

    override fun run(command: String, params: JSONObject): JSONObject? = when (command) {
        LIST -> reaching {
            val scenes = host.scenes().groupBy { it.roomId }
            val rooms = host.rooms().map { room ->
                describe(room).put("scenes", JSONArray(scenes[room.id].orEmpty().map { it.name }))
            }
            Specs.ok(JSONObject().put("rooms", JSONArray(rooms)))
        }
        SET -> set(params)
        else -> null
    }

    private fun set(params: JSONObject): JSONObject {
        val said = Specs.text(params, "room", 80) ?: return Specs.error("room is required")
        val on = params.opt("on") as? Boolean
        val brightness = (params.opt("brightness") as? Number)?.toInt()
        val color = LightColor.byId(params.opt("color") as? String)
        val wanted = Specs.text(params, "scene", 80)
        if (params.has("on") && on == null) return Specs.error("on must be a boolean")
        if (params.has("brightness") && (brightness == null || brightness !in 1..100)) {
            return Specs.error("brightness must be 1 to 100")
        }
        if (params.has("color") && color == null) {
            return Specs.error("color must be one of " + LightColor.entries.joinToString { it.id })
        }
        if (on == null && brightness == null && color == null && wanted == null) {
            return Specs.error("give on, brightness, color or scene")
        }
        return reaching {
            val rooms = host.rooms()
            val name = Rooms.match(rooms.map { it.name }, said)
            val room = rooms.firstOrNull { it.name == name }
            if (room == null && !said.equals("all", ignoreCase = true)) {
                return@reaching Specs.error("unknown room; use \"all\" or one of: " + rooms.joinToString { it.name })
            }
            if (wanted != null) {
                val scenes = host.scenes().filter { room == null || it.roomId == room.id }
                val found = Rooms.match(scenes.map { it.name }, wanted)
                val scene = scenes.firstOrNull { it.name == found } ?: return@reaching Specs.error(
                    "unknown scene there; use one of: " + scenes.joinToString { it.name },
                )
                host.recall(scene)
            }
            if (on != null || brightness != null || color != null) {
                host.setRoom(room?.id ?: Rooms.ALL, on, brightness, color)
            }
            Specs.ok(JSONObject().put("room", room?.name ?: "all"))
        }
    }

    private fun reaching(run: () -> JSONObject): JSONObject = try {
        run()
    } catch (e: IOException) {
        Specs.error("the lights bridge does not answer")
    }

    private fun describe(room: Room) = JSONObject()
        .put("name", room.name)
        .put("on", room.on)
        .apply { room.brightness?.let { put("brightness", it) } }

    private companion object {
        const val LIST = "lights.list"
        const val SET = "lights.set"
    }
}
