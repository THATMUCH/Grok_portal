// Timers and alarms asked aloud, in French and English.
package com.portalmuse.core

internal object TimeRequest {
    private val WORDS = mapOf(
        "un" to 1, "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "six" to 6, "sept" to 7,
        "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12, "treize" to 13, "quatorze" to 14,
        "quinze" to 15, "seize" to 16, "vingt" to 20, "trente" to 30, "quarante cinq" to 45, "quarante" to 40,
        "cinquante" to 50, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ten" to 10,
    )
    private val NUM = "(?:\\d{1,3}|" + WORDS.keys.sortedByDescending { it.length }.joinToString("|") + ")"
    private const val HOURS = "(?:heures?|hours?|h)"
    private const val MINUTES = "(?:minutes?|min|mn)"
    private const val SECONDS = "(?:secondes?|seconds?|sec)"
    private const val HALF = "(?:demie?|a half)"

    private val DURATION = "(?:(?:une )?demi heure|(?:un )?quart d['’ ] ?heure|half an hour|an hour(?: and a half)?|" +
        "$NUM ?$HOURS(?: ?(?:et |and )?(?:$HALF|$NUM(?: ?$MINUTES)?))?|" +
        "$NUM ?$MINUTES(?: ?(?:et |and )?(?:$HALF|$NUM ?$SECONDS))?|" +
        "$NUM ?$SECONDS)"
    private val CLOCK = "(?:midi|minuit|noon|midnight|$NUM(?: ?$HOURS)?(?: ?(?:et demie?|et quart|moins le quart|$NUM))?)"

    private const val PUT = "(?:mets|met|mettre|mettez|lance[rz]?|démarre[rz]?|programme[rz]?|crée[rz]?)(?: moi)?"
    private val STATIONS = Stations.ALL.joinToString("|") { it.spoken }

    private val TIMER = listOf(
        SpokenRequest.ending(
            "(?:$PUT )?(?:un )?(?:minuteur|timer|minuterie|compte à rebours) (?:de |d['’ ] ?|pour |sur )?($DURATION)" +
                "(?: pour (.{2,30}))?",
        ),
        SpokenRequest.ending(
            "(?:réveille(?: moi)?|préviens moi|(?:$PUT )(?:un )?(?:réveil|alarme)) dans ($DURATION)" +
                "(?: pour (.{2,30}))?",
        ),
        SpokenRequest.ending(
            "(?:set|start) (?:a )?timer (?:for |of )?($DURATION)(?: for (.{2,30}))?",
        ),
        SpokenRequest.ending("(?:(?:set|start) )?(?:a )?($DURATION) timer(?: for (.{2,30}))?"),
    )
    private val ALARM = SpokenRequest.ending(
        "(?:réveille(?: moi)?|(?:$PUT )?(?:un |le |une |l['’ ] ?)?(?:réveil|alarme)|wake me(?: up)?|" +
            "set (?:an |the |my )?alarm)(?: demain(?: matin)?)?(?: (?:à|a|pour|at|for))? ($CLOCK)" +
            "( du matin| du soir| de l['’ ] ?après midi| am| pm| a m| p m)?(?: demain(?: matin)?| tomorrow)?" +
            "(?: avec (?:la )?(?:radio )?($STATIONS))?",
    )

    private fun number(said: String) = said.toIntOrNull() ?: WORDS[said]

    /** Seconds in a duration as [DURATION] matched it. */
    private fun seconds(said: String): Long? {
        if ("demi heure" in said || said == "half an hour") return 1_800
        if ("quart d" in said) return 900
        if (said.startsWith("an hour")) return if ("half" in said) 5_400 else 3_600
        var total = 0L
        var unit = 0L
        for (match in Regex("($NUM) ?($HOURS|$MINUTES|$SECONDS)?(?![\\p{L}])").findAll(said)) {
            val value = number(match.groupValues[1]) ?: return null
            val name = match.groupValues[2]
            // A number without a unit after hours counts minutes, after minutes seconds.
            unit = when {
                name.matches(Regex(HOURS)) -> 3_600
                name.matches(Regex(MINUTES)) -> 60
                name.isNotEmpty() -> 1
                else -> unit / 60
            }
            total += value * unit
        }
        if (Regex("(?:et|and) $HALF$").containsMatchIn(said)) total += unit / 2
        return total.takeIf { it in 5..86_400 }
    }

    /** Minutes after midnight of a time as [CLOCK] matched it. */
    private fun clock(said: String, part: String): Int? {
        if (said == "midi" || said == "noon") return 12 * 60
        if (said == "minuit" || said == "midnight") return 0
        val match = Regex("($NUM)(?: ?$HOURS)?(?: ?(et demie?|et quart|moins le quart|$NUM))?").matchEntire(said)
            ?: return null
        var hour = number(match.groupValues[1])?.takeIf { it in 0..23 } ?: return null
        var minute = 0
        when (val rest = match.groupValues[2]) {
            "" -> Unit
            "et demi", "et demie" -> minute = 30
            "et quart" -> minute = 15
            "moins le quart" -> {
                hour = (hour + 23) % 24
                minute = 45
            }
            else -> minute = number(rest)?.takeIf { it in 0..59 } ?: return null
        }
        val afternoon = listOf("soir", "midi", "pm", "p m").any { it in part }
        if (afternoon && hour < 12) hour += 12
        if ((part.trim() == "am" || part.trim() == "a m") && hour == 12) hour = 0
        return hour * 60 + minute
    }

    fun parse(text: String): LocalRequest? {
        for (form in TIMER) {
            val match = SpokenRequest.find(text, form) ?: continue
            val length = seconds(match.groupValues[1]) ?: continue
            return LocalRequest.StartTimer(length, match.groupValues[2].trim().takeIf { it.isNotEmpty() })
        }
        val match = SpokenRequest.find(text, ALARM) ?: return null
        val minutes = clock(match.groupValues[1], match.groupValues[2]) ?: return null
        val station = match.groupValues[3].takeIf { it.isNotEmpty() }
            ?.let { heard -> Stations.ALL.first { Regex(it.spoken).matches(heard) } }
        return LocalRequest.SetAlarm(minutes / 60, minutes % 60, station)
    }
}
