package com.portalmuse.gadget

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import com.portalmuse.core.HueHttps
import java.net.Inet4Address
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private const val SERVICE = "_hue._tcp."
private const val SEARCH_MS = 6_000L
/** Once a bridge is known, how long to wait for another one. */
private const val SETTLE_MS = 1_000L

/** Finds the Hue bridges announcing themselves on the home network. */
object HueDiscovery {
    /** Blocking: their IPv4 addresses. */
    fun find(context: Context): List<String> {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = LinkedBlockingQueue<NsdServiceInfo>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
            override fun onServiceFound(service: NsdServiceInfo) {
                found.add(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
        }
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        val addresses = linkedSetOf<String>()
        try {
            val deadline = SystemClock.elapsedRealtime() + SEARCH_MS
            while (true) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) break
                val wait = if (addresses.isEmpty()) left else minOf(left, SETTLE_MS)
                val service = found.poll(wait, TimeUnit.MILLISECONDS) ?: break
                resolve(nsd, service)?.let(addresses::add)
            }
        } finally {
            nsd.stopServiceDiscovery(listener)
        }
        return addresses.toList()
    }

    /** One at a time: Android 10 refuses to resolve two services at once. */
    private fun resolve(nsd: NsdManager, service: NsdServiceInfo): String? {
        val answer = LinkedBlockingQueue<String>()
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                answer.add("")
            }
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host
                answer.add(if (host is Inet4Address) host.hostAddress.orEmpty() else "")
            }
        })
        return answer.poll(SETTLE_MS * 3, TimeUnit.MILLISECONDS)?.takeIf(HueHttps::isHomeAddress)
    }
}
