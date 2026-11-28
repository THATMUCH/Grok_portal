package com.portalmuse.gadget

import android.content.Context
import com.portalmuse.core.Countdown

/** The dates being counted. */
object CountdownStore {
    private fun preferences(context: Context) = context.getSharedPreferences("countdowns", Context.MODE_PRIVATE)

    fun load(context: Context): List<Countdown> = Countdown.read(preferences(context).getString("all", null))

    private fun save(context: Context, all: List<Countdown>) =
        preferences(context).edit().putString("all", Countdown.write(all)).apply()

    @Synchronized
    fun set(context: Context, countdown: Countdown): Boolean {
        val next = Countdown.with(load(context), countdown) ?: return false
        save(context, next)
        return true
    }

    @Synchronized
    fun remove(context: Context, name: String): Boolean {
        val all = load(context)
        val kept = all.filterNot { it.name.equals(name, ignoreCase = true) }
        save(context, kept)
        return kept.size < all.size
    }

    fun clear(context: Context) = preferences(context).edit().clear().apply()
}
