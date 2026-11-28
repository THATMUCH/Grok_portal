// Days left before a date: a holiday, a departure, a birthday that comes back every year.
package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

private const val MAX_COUNTDOWNS = 20
private const val MAX_NAME_CHARS = 40

/** [year] `null`: every year, as for a birthday. */
data class Countdown(val name: String, val month: Int, val day: Int, val year: Int?) {
    /** Days from [today] to the date; negative once a single date is past. */
    fun daysLeft(today: LocalDate): Long {
        // A 29th of February falls on the 28th in other years.
        val on = { y: Int -> MonthDay.of(month, day).atYear(y) }
        val date = if (year != null) on(year)
        else on(today.year).let { if (it.isBefore(today)) on(today.year + 1) else it }
        return ChronoUnit.DAYS.between(today, date)
    }

    val date: String
        get() = (year?.let { "%04d-".format(it) } ?: "") + "%02d-%02d".format(month, day)

    companion object {
        private val ISO = Regex("(?:(\\d{4})-)?(\\d{1,2})-(\\d{1,2})")
        private val FRENCH = Regex("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}))?")

        /** [date]: `YYYY-MM-DD`, `MM-DD`, or as written in French `DD/MM` and `DD/MM/YYYY`. */
        fun of(name: String, date: String): Countdown? {
            val said = date.trim()
            val parts = ISO.matchEntire(said)?.let { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
                ?: FRENCH.matchEntire(said)?.let { Triple(it.groupValues[3], it.groupValues[2], it.groupValues[1]) }
                ?: return null
            val title = name.trim().take(MAX_NAME_CHARS).takeIf { it.isNotEmpty() } ?: return null
            val year = parts.first.toIntOrNull()
            val month = parts.second.toInt()
            val day = parts.third.toInt()
            return try {
                if (year == null) MonthDay.of(month, day) else LocalDate.of(year, month, day)
                Countdown(title, month, day, year)
            } catch (e: DateTimeException) {
                null
            }
        }

        /** The soonest first; a single date past for more than a day is dropped. */
        fun upcoming(all: List<Countdown>, today: LocalDate): List<Countdown> =
            all.filter { it.daysLeft(today) >= 0 }.sortedBy { it.daysLeft(today) }

        fun label(days: Long): String = when (days) {
            0L -> tr("today", "aujourd'hui")
            1L -> tr("tomorrow", "demain")
            else -> tr("in $days days", "J-$days")
        }

        fun write(all: List<Countdown>): String =
            JSONArray(all.map { JSONObject().put("name", it.name).put("date", it.date) }).toString()

        fun read(text: String?): List<Countdown> = try {
            val list = JSONArray(text ?: "[]")
            (0 until list.length()).mapNotNull { i ->
                list.optJSONObject(i)?.let { of(it.optString("name"), it.optString("date")) }
            }
        } catch (e: JSONException) {
            emptyList()
        }

        /** [all] with [added], which replaces the one of the same name; `null` if there are already too many. */
        fun with(all: List<Countdown>, added: Countdown): List<Countdown>? {
            val others = all.filterNot { it.name.equals(added.name, ignoreCase = true) }
            return if (others.size >= MAX_COUNTDOWNS) null else others + added
        }
    }
}

interface CountdownHost {
    fun countdowns(): List<Countdown>

    /** False if there are already too many. */
    fun setCountdown(countdown: Countdown): Boolean

    /** False if there is none of that name. */
    fun removeCountdown(name: String): Boolean
}

class CountdownCommands(private val host: CountdownHost, private val today: () -> LocalDate = LocalDate::now) :
    CommandSet {
    override fun specs(): Map<String, JSONObject> = linkedMapOf(
        SET to Specs.of(
            "Count the days to a date on the device's home screen: a holiday, a departure, a birthday. A name " +
                "already there is replaced.",
            JSONObject()
                .put("name", Specs.field("string", "Short, in the person's language."))
                .put("date", Specs.field("string", "YYYY-MM-DD, or MM-DD to come back every year (birthdays).")),
            JSONObject(),
        ),
        LIST to Specs.of("List the dates counted on the device.", JSONObject(), JSONObject()),
        REMOVE to Specs.of(
            "Remove a counted date.", JSONObject().put("name", Specs.field("string", "As listed.")), JSONObject(),
        ),
    )

    override fun run(command: String, params: JSONObject): JSONObject? = when (command) {
        SET -> {
            val countdown = Countdown.of(
                params.opt("name") as? String ?: "", params.opt("date") as? String ?: "",
            )
            when {
                countdown == null -> Specs.error("give a name and a date as YYYY-MM-DD or MM-DD")
                !host.setCountdown(countdown) -> Specs.error("too many dates; remove one first")
                else -> Specs.ok(describe(countdown))
            }
        }
        LIST -> Specs.ok(JSONObject().put("dates", JSONArray(host.countdowns().map(::describe))))
        REMOVE -> {
            val name = Specs.text(params, "name", MAX_NAME_CHARS)
            if (name != null && host.removeCountdown(name)) Specs.ok(JSONObject().put("removed", name))
            else Specs.error("no date of that name")
        }
        else -> null
    }

    private fun describe(countdown: Countdown) = JSONObject().put("name", countdown.name).put("date", countdown.date)
        .put("days_left", countdown.daysLeft(today()))

    private companion object {
        const val SET = "countdown.set"
        const val LIST = "countdown.list"
        const val REMOVE = "countdown.remove"
    }
}
