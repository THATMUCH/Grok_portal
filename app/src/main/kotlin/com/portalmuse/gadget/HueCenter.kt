package com.portalmuse.gadget

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.portalmuse.core.HueApi
import com.portalmuse.core.HueHttps
import com.portalmuse.core.HueRefused
import com.portalmuse.core.LightsHost
import com.portalmuse.core.Room
import com.portalmuse.core.Rooms
import com.portalmuse.core.tr
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val TAG = "PortalMuse"
private const val BUTTON_WAIT_MS = 45_000L
private const val BUTTON_POLL_MS = 2_000L

/** The paired Hue bridge. Its key is stored encrypted and never logged. */
object HueCenter {
    private class Bridge(val host: String, val pin: String, val key: String) {
        fun toJson() = JSONObject().put("host", host).put("pin", pin).put("key", key).toString()
    }

    private val main = Handler(Looper.getMainLooper())
    /** Orders given on the screen or aloud, one after the other. */
    private val orders = Executors.newSingleThreadExecutor()
    private val pairing = AtomicBoolean()
    @Volatile private var names: List<String> = emptyList()
    @Volatile private var transport: HueHttps? = null
    @Volatile private var transportFor: String? = null

    /** The rooms last seen: those a spoken request may name. */
    fun roomNames(): List<String> = names

    fun paired(context: Context) = load(context) != null

    fun warm(context: Context) {
        val app = context.applicationContext
        if (!paired(app)) return
        orders.execute {
            try {
                rooms(app)
            } catch (e: IOException) {
                Log.i(TAG, "lights: bridge unreachable (${e.javaClass.simpleName})")
            }
        }
    }

    fun host(context: Context): LightsHost {
        val app = context.applicationContext
        return object : LightsHost {
            override fun rooms() = HueCenter.rooms(app)
            override fun setRoom(roomId: String, on: Boolean?, brightness: Int?) = set(app, roomId, on, brightness)
        }
    }

    /** Blocking. */
    @Throws(IOException::class)
    fun rooms(context: Context): List<Room> =
        reaching(context) { link, key -> HueApi.rooms(link, key) }.also { found -> names = found.map { it.name } }

    /** Blocking. */
    @Throws(IOException::class)
    fun set(context: Context, roomId: String, on: Boolean?, brightness: Int?) =
        reaching(context) { link, key -> HueApi.set(link, key, roomId, on, brightness) }

    /** Off the calling thread; [room] `null` means every light. [done] runs on the main thread. */
    fun change(context: Context, room: String?, on: Boolean?, brightness: Int?, done: (ok: Boolean) -> Unit) {
        val app = context.applicationContext
        orders.execute {
            val ok = try {
                val id = if (room == null) Rooms.ALL else rooms(app).firstOrNull { it.name == room }?.id
                if (id != null) set(app, id, on, brightness)
                id != null
            } catch (e: IOException) {
                Log.i(TAG, "lights: order failed (${e.javaClass.simpleName})")
                false
            }
            main.post { done(ok) }
        }
    }

    /** What was asked aloud: a message only if it could not be done. */
    fun switch(context: Context, room: String?, on: Boolean) {
        val app = context.applicationContext
        change(app, room, on, null) { ok ->
            if (!ok) Toast.makeText(app, unreachable(), Toast.LENGTH_LONG).show()
        }
    }

    fun unreachable() = tr("The lights do not answer.", "Les lumières ne répondent pas.")

    /**
     * Looks for the bridge, then waits for its button to be pressed. [done] gets, on the main thread, whether it
     * worked and a sentence saying so.
     */
    fun pair(context: Context, done: (ok: Boolean, message: String) -> Unit) {
        val app = context.applicationContext
        if (!pairing.compareAndSet(false, true)) return
        thread(name = "hue-pairing") {
            val (ok, message) = try {
                pairNow(app)
            } catch (e: RuntimeException) {
                Log.w(TAG, "lights: pairing failed (${e.javaClass.simpleName})")
                false to tr("Pairing failed.", "L'association a échoué.")
            } finally {
                pairing.set(false)
            }
            main.post { done(ok, message) }
        }
    }

    private fun pairNow(context: Context): Pair<Boolean, String> {
        val hosts = HueDiscovery.find(context)
        Log.i(TAG, "lights: ${hosts.size} bridge(s) found")
        if (hosts.isEmpty()) {
            return false to tr("No Hue bridge found on this network.", "Aucun pont Hue trouvé sur ce réseau.")
        }
        // One connection per bridge: the certificate first seen must stay the same until the button is pressed.
        val links = hosts.associateWith { HueHttps(it, null) }
        val deadline = SystemClock.elapsedRealtime() + BUTTON_WAIT_MS
        var failure: String? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            for ((host, link) in links) {
                try {
                    val key = HueApi.pair(link) ?: continue
                    val pin = link.pin ?: continue
                    if (!save(context, Bridge(host, pin, key))) {
                        return false to tr("The key could not be stored.", "La clé n'a pas pu être enregistrée.")
                    }
                    Log.i(TAG, "lights: bridge paired")
                    warm(context)
                    return true to tr("Hue bridge paired.", "Pont Hue associé.")
                } catch (e: IOException) {
                    failure = e.javaClass.simpleName
                }
            }
            Thread.sleep(BUTTON_POLL_MS)
        }
        failure?.let { Log.i(TAG, "lights: pairing gave up, last failure $it") }
        return false to tr(
            "The bridge button was not pressed in time.",
            "Le bouton du pont n'a pas été pressé à temps.",
        )
    }

    fun forget(context: Context) {
        SecretStore(context).hueBridge = null
        transport = null
        transportFor = null
        names = emptyList()
    }

    private fun <T> reaching(context: Context, run: (HueHttps, String) -> T): T {
        val bridge = load(context) ?: throw IOException("no bridge paired")
        return try {
            run(link(bridge.host, bridge.pin), bridge.key)
        } catch (e: HueRefused) {
            throw e
        } catch (e: IOException) {
            // The router may have given the bridge another address: only its own certificate is accepted there.
            for (host in HueDiscovery.find(context).filter { it != bridge.host }) {
                val result = try {
                    run(link(host, bridge.pin), bridge.key)
                } catch (other: IOException) {
                    continue
                }
                save(context, Bridge(host, bridge.pin, bridge.key))
                Log.i(TAG, "lights: bridge found at a new address")
                return result
            }
            throw e
        }
    }

    @Synchronized
    private fun link(host: String, pin: String): HueHttps {
        transport?.takeIf { transportFor == "$host $pin" }?.let { return it }
        return HueHttps(host, pin).also {
            transport = it
            transportFor = "$host $pin"
        }
    }

    private fun load(context: Context): Bridge? = try {
        SecretStore(context).hueBridge?.let(::JSONObject)?.let {
            Bridge(it.getString("host"), it.getString("pin"), it.getString("key"))
        }?.takeIf { HueHttps.isHomeAddress(it.host) }
    } catch (e: JSONException) {
        null
    }

    private fun save(context: Context, bridge: Bridge): Boolean {
        val store = SecretStore(context)
        store.hueBridge = bridge.toJson()
        return store.hueBridge != null
    }
}
