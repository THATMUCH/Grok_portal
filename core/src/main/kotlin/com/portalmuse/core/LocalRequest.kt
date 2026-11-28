package com.portalmuse.core

/** What the device does itself when it hears it during a call, before hanging up. */
sealed class LocalRequest {
    data class Volume(val request: VolumeRequest) : LocalRequest()
    data class Night(val on: Boolean) : LocalRequest()
    /** [station] `null`: the last one listened to. */
    data class PlayRadio(val station: Station?) : LocalRequest()
    data object StopRadio : LocalRequest()
    data object StopTimer : LocalRequest()
    data object StopAlarm : LocalRequest()
    /** [room] `null`: every light. */
    data class Lights(val on: Boolean, val room: String?) : LocalRequest()

    companion object {
        /** Transcriptions often write "éteint" for "éteins", which sounds the same. */
        private const val SWITCH_OFF = "éteins|éteint|éteints|éteindre|éteignez"
        private const val STOP = "(?:arrête[rz]?|stoppe[rz]?|stop|coupe[rz]?|$SWITCH_OFF|annule[rz]?)"
        private const val PLAY = "(?:mets|met|mettre|lance[rz]?|allume[rz]?|joue[rz]?|écoute[rz]?)(?: moi)?"
        private val STATIONS = Stations.ALL.joinToString("|") { it.spoken }
        private val MENTION = Regex("(?<![\\p{L}])(radio|réveil|alarme?|minuteurs?|timers?|écran|nuit|screen|night|lumières?|lampes?|lights?)(?![\\p{L}])")

        private val STOP_TIMER = SpokenRequest.ending(
            "$STOP (?:le |les |mon |mes )?(?:minuteurs?|timers?|minuterie)",
            "(?:stop|cancel) (?:the |my )?timers?",
        )
        private val STOP_ALARM = SpokenRequest.ending(
            "$STOP (?:le |mon )?réveil", "$STOP (?:l['’ ]|mon )alarme", "(?:stop|turn off) (?:the |my )?alarm",
        )
        private val STOP_RADIO = SpokenRequest.ending(
            "$STOP (?:la |ma )?radio", "(?:stop|turn off) (?:the )?radio",
        )
        private val PLAY_RADIO = SpokenRequest.ending(
            "$PLAY (?:la |une )?(?:radio )?($STATIONS)", "$PLAY (?:la |une )?radio",
            "play (?:the )?(?:radio )?($STATIONS)", "(?:play|turn on) (?:the )?radio",
        )
        private val NIGHT_ON = SpokenRequest.ending(
            "(?:$PLAY |active[rz]? |passe[rz]? en )(?:le )?mode nuit", "$STOP l['’ ]écran", "mode nuit",
            "turn off the screen", "(?:turn on )?night mode(?: on)?",
        )
        private val NIGHT_OFF = SpokenRequest.ending(
            "(?:désactive[rz]?|quitte[rz]?|enlève|arrête[rz]?) (?:le )?mode nuit", "(?:rallume[rz]?|allume[rz]?) l['’ ]écran",
            "turn on the screen", "(?:turn off night mode|night mode off)",
        )

        private const val LAMPS = "(?:la |les |toutes les |l['’ ] ?)?(?:lumières?|lampes?)"
        private const val OF = "(?:de la|de l['’ ]|dans la|dans l['’ ]|dans le|à la|à l['’ ]|du|des|de|au|dans|chez)"
        private const val NAME = "([\\p{L}\\p{N}'’ ]{2,30}?)"
        private const val VERB = "(allume[srz]?|rallume[srz]?|mets|met|mettre|mettez|coupe[srz]?|$SWITCH_OFF)(?: moi)?"
        /** Words for the whole home, which are not the name of a room. */
        private const val EVERYWHERE =
            "partout|(?:de|dans) (?:toute? )?(?:la maison|l['’ ] ?appart(?:ement)?)|(?:à la |de la )?maison|chez (?:moi|nous)"
        private val LIGHTS_FR = SpokenRequest.ending(
            "$VERB $LAMPS(?: (?:$EVERYWHERE)| $OF ?$NAME)?",
        )
        /** "Allume le salon": only understood when what follows is the name of a room. */
        private val ROOM_FR = SpokenRequest.ending(
            "(allume[srz]?|rallume[srz]?|$SWITCH_OFF)(?: moi)? (?:le |la |les |l['’ ] ?|dans (?:le |la |l['’ ] ?))?$NAME",
        )
        private const val HOME = "everywhere|(?:in|at) (?:the )?(?:whole )?(?:house|home|flat|apartment)"
        private val LIGHTS_EN = SpokenRequest.ending(
            "(?:turn|switch) (on|off) (?:all )?(?:of )?(?:the )?(?:$NAME )?lights?(?: (?:$HOME))?",
        )
        private val LIGHTS_EN_IN = SpokenRequest.ending(
            "(?:turn|switch) (on|off) (?:all )?(?:of )?(?:the )?lights? in (?:the )?$NAME",
        )
        private val LIGHTS_EN_AFTER = SpokenRequest.ending(
            "(?:turn|switch) (?:all )?(?:the )?(?:$NAME )?lights? (on|off)",
        )

        private fun lights(text: String, rooms: List<String>): Lights? {
            // Without a bridge, the Muse is left to answer.
            if (rooms.isEmpty()) return null
            fun isOn(verb: String) = verb == "on" || verb.startsWith("allum") || verb.startsWith("rallum") ||
                verb.startsWith("met")
            val (verb, room) = SpokenRequest.find(text, LIGHTS_FR)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: SpokenRequest.find(text, LIGHTS_EN)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: SpokenRequest.find(text, LIGHTS_EN_IN)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: SpokenRequest.find(text, LIGHTS_EN_AFTER)?.let { it.groupValues[2] to it.groupValues[1] }
                ?: return SpokenRequest.find(text, ROOM_FR)?.let { match ->
                    Rooms.match(rooms, match.groupValues[2])?.let { Lights(isOn(match.groupValues[1]), it) }
                }
            val on = isOn(verb)
            if (room.isEmpty() || room == "all") return Lights(on, null)
            return Lights(on, Rooms.match(rooms, room) ?: return null)
        }

        /** True if the sentence is about something the device handles: said in the logs when nothing matched. */
        fun mentions(phrase: String) =
            VolumeRequest.mentions(phrase) || MENTION.containsMatchIn(phrase.lowercase())

        /** [rooms]: the names of the rooms whose lights the device can drive. */
        fun parse(phrase: String, museName: String? = null, rooms: List<String> = emptyList()): LocalRequest? {
            VolumeRequest.parse(phrase, museName)?.let { return Volume(it) }
            val text = SpokenRequest.normalize(phrase, museName) ?: return null
            fun said(request: Regex) = SpokenRequest.find(text, request)
            // "Turn off night mode" and "arrête le mode nuit" before the forms that switch it on.
            if (said(NIGHT_OFF) != null) return Night(false)
            if (said(STOP_TIMER) != null) return StopTimer
            if (said(STOP_ALARM) != null) return StopAlarm
            if (said(STOP_RADIO) != null) return StopRadio
            said(PLAY_RADIO)?.let { match ->
                val name = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                return PlayRadio(name?.let { heard -> Stations.ALL.first { Regex(it.spoken).matches(heard) } })
            }
            if (said(NIGHT_ON) != null) return Night(true)
            return lights(text, rooms)
        }
    }
}
