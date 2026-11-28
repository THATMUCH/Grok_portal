package com.portalmuse.gadget

/** What listens for the wake word. One instance serves a single thread. */
interface WakeDetector : AutoCloseable {
    /** [count] 16 bit PCM samples at 16 kHz; true if the word has just been heard. */
    fun feed(samples: ShortArray, count: Int): Boolean

    /**
     * After [feed] answered true: how many of the last samples came after the word. They belong to what is being
     * asked and go to the call.
     */
    val tailSamples: Int get() = 0

    /** False after an inference failure. */
    val healthy: Boolean

    override fun close()
}
