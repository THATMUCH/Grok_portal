package com.portalmuse.gadget

import android.content.Context
import android.util.Log
import com.portalmuse.core.AlarmCommands
import com.portalmuse.core.AssistantCommands
import com.portalmuse.core.CardCommands
import com.portalmuse.core.CommandSet
import com.portalmuse.core.DeviceCommands
import com.portalmuse.core.DisplayCommands
import com.portalmuse.core.GrokGadgetClient
import com.portalmuse.core.GrokProtocol
import com.portalmuse.core.GrokState
import com.portalmuse.core.HomeCommands
import com.portalmuse.core.LightsCommands
import com.portalmuse.core.RadioCommands
import com.portalmuse.core.RecipeCommands
import com.portalmuse.core.SocketGrokLink
import com.portalmuse.core.TileCommands
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val TAG = "GrokPortal"

/**
 * The Portal as a Grok Gadgets gadget: the same screen commands Muse gets, offered to a Grok Gadgets
 * gateway (protocol 0.1.0). Configured by a one-time file `grok.json` pushed with adb into the app's
 * external files folder; it is moved into the encrypted [SecretStore] and deleted.
 *
 * {"host": "127.0.0.1", "port": 8765, "device_id": "portal-mini", "token": "...", "ca_pem": null}
 * Without `ca_pem` the link is plain TCP and only allowed to 127.0.0.1 (USB `adb reverse`).
 */
class GrokBridge(private val context: Context) {
    @Volatile private var client: GrokGadgetClient? = null

    fun start() {
        importConfigFile()
        val config = SecretStore(context).grokConfig?.let(::JSONObject) ?: run { Log.i(TAG, "grok not configured"); return }
        val host = config.optString("host", "127.0.0.1")
        val port = config.optInt("port", 8765)
        val ca = config.optString("ca_pem").takeIf { it.isNotBlank() && it != "null" }
        if (ca == null && host != "127.0.0.1") { Log.e(TAG, "plain TCP is only allowed to 127.0.0.1"); return }
        val tls = ca?.let(::pinned)
        val screen = ScreenBridge(context)
        val settings = Settings(context)
        val sets = mutableListOf<CommandSet>()
        if (settings.screenAllowed) {
            sets += listOf(
                DisplayCommands(screen),
                AssistantCommands(screen) { Clock.minuteOfDay() to System.currentTimeMillis() },
                CardCommands(screen), TileCommands(screen), RecipeCommands(screen),
            )
        }
        sets += listOf(HomeCommands(screen), AlarmCommands(screen), RadioCommands(screen))
        if (settings.lightsForMuse && HueCenter.paired(context)) sets += LightsCommands(HueCenter.host(context))
        val guide = context.assets.open("guide.md").bufferedReader().use { it.readText() }
        val commands = DeviceCommands({ JSONObject() }, guide, *sets.toTypedArray())
        val answer = JSONObject().put("type", "object")
            .put("description", "The person tapped approve or reject on a display.ask question.")
        val (names, schemas) = GrokProtocol.capabilities(commands.specs(), ::rewrite, mapOf("ask.answer" to answer))
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
        lateinit var created: GrokGadgetClient
        created = GrokGadgetClient(
            deviceId = config.getString("device_id"),
            token = config.getString("token"),
            model = "Meta Portal (${android.os.Build.MODEL})",
            firmware = "grok-portal-$version",
            capabilities = names,
            schemas = schemas,
            connect = { SocketGrokLink.open(host, port, tls) },
            run = { name, args ->
                GrokStatus.active()
                if (name == "display.ask") {
                    // The gateway waits 10 s for an ack; the answer comes later as an ask.answer event.
                    thread(name = "grok-ask") {
                        val result = commands.run(name, args)
                        created.emit("ask.answer", (result.optJSONObject("payload") ?: JSONObject())
                            .put("ok", result.optBoolean("ok")).put("question", args.optString("question").take(300)))
                    }
                    JSONObject().put("ok", true).put("payload", JSONObject().put("asked", true).put("answer_event", "ask.answer"))
                } else {
                    commands.run(name, args)
                }
            },
            baseState = { JSONObject().put("screen_available", screen.isAvailable()).put("app", "grok-portal") },
            onState = { state, detail ->
                GrokStatus.text = state.name + (detail?.let { ": $it" } ?: "")
                GrokStatus.changed(state == GrokState.Online)
                Log.i(TAG, "grok ${GrokStatus.text}")
            },
            log = { Log.i(TAG, it) },
        )
        client = created
        Log.i(TAG, "grok capabilities: $names")
        thread(name = "grok-link") { created.runForever() }
    }

    fun stop() {
        client?.stop()
        client = null
    }

    private fun importConfigFile() {
        val file = File(context.getExternalFilesDir(null), "grok.json")
        if (!file.isFile) return
        try {
            val config = JSONObject(file.readText())
            require(config.getString("token").length >= 16 && config.getString("device_id").isNotBlank())
            SecretStore(context).grokConfig = config.toString()
            Log.i(TAG, "grok configuration imported")
        } catch (e: Exception) {
            Log.e(TAG, "grok.json ignored: ${e.javaClass.simpleName}")
        } finally {
            file.delete()
        }
    }

    /** Trusts only the gateway's own CA (the `lan/ca.pem` that `init` created). */
    private fun pinned(pem: String): SSLSocketFactory {
        val ca = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(pem.toByteArray()))
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("gateway", ca) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory
    }

    /** Muse's texts describe a 10" landscape Portal: describe this screen, and name Grok. */
    private fun rewrite(text: String): String {
        val metrics = context.resources.displayMetrics
        val w = metrics.widthPixels
        val h = metrics.heightPixels
        val inches = (hypot(w / metrics.xdpi.toDouble(), h / metrics.ydpi.toDouble())).roundToInt()
        val shape = if (w >= h) "landscape" else "portrait"
        return text
            .replace("10 inch landscape touchscreen (1280x800)", "$inches inch $shape touchscreen (${w}x$h)")
            .replace("within 1280x700", "within ${w}x${h - 100}")
            .replace("1280 x 800", "$w x $h")
            .replace("Grok", "Grok")
    }
}

/** The Grok link state, for logs and the maintenance screen. */
object GrokStatus {
    @Volatile var text: String = "not configured"
    @Volatile var online: Boolean = false

    /** The home page: (online, active) where active means Grok just ran a command. */
    @Volatile var listener: ((Boolean, Boolean) -> Unit)? = null

    fun changed(online: Boolean) {
        this.online = online
        listener?.invoke(online, false)
    }

    fun active() = listener?.invoke(online, true)
}
