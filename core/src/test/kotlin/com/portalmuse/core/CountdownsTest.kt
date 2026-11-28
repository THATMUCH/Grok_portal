package com.portalmuse.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CountdownsTest {
    private val today = LocalDate.of(2026, 11, 28)

    private fun of(name: String, date: String) = Countdown.of(name, date)!!

    @Test fun daysAreCountedAndBirthdaysComeBack() {
        assertEquals(27, of("Noël", "2026-12-25").daysLeft(today))
        assertEquals(0, of("a", "11-28").daysLeft(today))
        assertEquals(364, of("a", "11-27").daysLeft(today))
        assertEquals(-1, of("a", "2026-11-27").daysLeft(today))
        // A 29th of February in a common year.
        assertEquals(92, of("a", "02-29").daysLeft(today))
        assertEquals("04-03", of("a", "3/4").date)
        assertEquals("2027-04-03", of("a", "03/04/2027").date)
        for (bad in listOf("", "demain", "13-01", "02-30", "2027-02-29", "1/2/27")) assertNull(bad, Countdown.of("a", bad))
        assertNull(Countdown.of("  ", "01-01"))
    }

    @Test fun theyAreKeptSoonestFirst() {
        val all = listOf(of("b", "2027-01-10"), of("past", "2026-01-01"), of("a", "12-01"))
        assertEquals(listOf("a", "b"), Countdown.upcoming(all, today).map { it.name })
        assertEquals(all, Countdown.read(Countdown.write(all)))
        assertTrue(Countdown.read("x").isEmpty())
        assertEquals(listOf("past", "a", "B"), Countdown.with(all, of("B", "01-01"))!!.map { it.name })
        val full = (1..20).map { of("n$it", "01-01") }
        assertNull(Countdown.with(full, of("new", "01-01")))
        assertNotNull(Countdown.with(full, of("n1", "02-02")))
        assertEquals(listOf("aujourd'hui", "demain", "J-5"), listOf(0L, 1L, 5L).map(Countdown::label))
    }

    @Test fun museManagesThem() {
        var all = emptyList<Countdown>()
        val commands = CountdownCommands(object : CountdownHost {
            override fun countdowns() = all
            override fun setCountdown(countdown: Countdown): Boolean {
                all = Countdown.with(all, countdown) ?: return false
                return true
            }
            override fun removeCountdown(name: String): Boolean {
                val before = all.size
                all = all.filterNot { it.name.equals(name, ignoreCase = true) }
                return all.size < before
            }
        }) { today }
        fun run(command: String, params: String = "{}") = commands.run(command, JSONObject(params))!!
        val set = run("countdown.set", """{"name":"Noël","date":"2026-12-25"}""")
        assertEquals(27, set.getJSONObject("payload").getInt("days_left"))
        assertFalse(run("countdown.set", """{"name":"x","date":"y"}""").getBoolean("ok"))
        assertEquals(1, run("countdown.list").getJSONObject("payload").getJSONArray("dates").length())
        assertTrue(run("countdown.remove", """{"name":"noël"}""").getBoolean("ok"))
        assertFalse(run("countdown.remove", """{"name":"noël"}""").getBoolean("ok"))
        assertNull(commands.run("timer.list", JSONObject()))
    }
}
