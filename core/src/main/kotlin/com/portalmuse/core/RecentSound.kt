package com.portalmuse.core

/** The latest [capacity] samples of a stream, kept in memory only. */
class RecentSound(capacity: Int) {
    private val ring = ShortArray(capacity)
    private var next = 0
    private var held = 0

    fun add(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            ring[next] = samples[i]
            next = (next + 1) % ring.size
        }
        held = minOf(ring.size, held + count)
    }

    /** The last [count] samples, or all those held, as 16 bit little-endian bytes. */
    fun last(count: Int): ByteArray {
        val wanted = count.coerceIn(0, held)
        val out = ByteArray(wanted * 2)
        var at = (next - wanted + ring.size) % ring.size
        for (i in 0 until wanted) {
            val value = ring[at].toInt()
            out[2 * i] = value.toByte()
            out[2 * i + 1] = (value shr 8).toByte()
            at = (at + 1) % ring.size
        }
        return out
    }
}
