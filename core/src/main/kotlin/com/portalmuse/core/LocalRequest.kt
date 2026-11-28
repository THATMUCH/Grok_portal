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
    data class RunRoutine(val routine: Routine) : LocalRequest()
    data class Cooking(val move: RecipeMove) : LocalRequest()
    data class StartTimer(val seconds: Long, val label: String?) : LocalRequest()
    /** Rings once, at the next [hour]:[minute]; with beeps if [station] is `null`. */
    data class SetAlarm(val hour: Int, val minute: Int, val station: Station?) : LocalRequest()
    /** [room] `null`: every light. */
    data class Lights(val on: Boolean, val room: String?) : LocalRequest()
    /** [percent] to reach, or else [step] points up or down. */
    data class LightLevel(val room: RoomChoice, val percent: Int?, val step: Int?) : LocalRequest()
    data class LightColored(val room: RoomChoice, val color: LightColor) : LocalRequest()
    data class LightScene(val scene: String, val room: String?) : LocalRequest()

    companion object {
        /** Transcriptions often write "éteint" for "éteins", which sounds the same. */
        private const val SWITCH_OFF = "éteins|éteint|éteints|éteindre|éteignez"
        private const val STOP = "(?:arrête[rz]?|stoppe[rz]?|stop|coupe[rz]?|$SWITCH_OFF|annule[rz]?)"
        private const val PLAY = "(?:mets|met|mettre|lance[rz]?|allume[rz]?|joue[rz]?|écoute[rz]?)(?: moi)?"
        private val STATIONS = Stations.ALL.joinToString("|") { it.spoken }
        private val MENTION = Regex("(?<![\\p{L}])(recette|étape|routine|radio|réveil|alarme?|minuteurs?|timers?|écran|nuit|screen|night|lumières?|lampes?|lights?)(?![\\p{L}])")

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

        /** A greeting to the Muse is not a routine: these name the home, or the routine. */
        private val ROUTINES = mapOf(
            Routine.MORNING to SpokenRequest.ending(
                "bonjour (?:à )?la maison", "(?:$PLAY )?(?:la )?routine (?:du matin|bonjour)",
                "good morning (?:house|home)", "(?:run |start )?(?:the )?morning routine",
            ),
            Routine.NIGHT to SpokenRequest.ending(
                "bonne nuit (?:à )?la maison", "(?:$PLAY )?(?:la )?routine (?:du soir|de nuit|bonne nuit)",
                "good ?night (?:house|home)", "(?:run |start )?(?:the )?(?:good ?night|night|evening) routine",
            ),
            Routine.LEAVING to SpokenRequest.ending(
                "je pars", "je m['’ ] ?en vais", "(?:$PLAY )?(?:la )?routine (?:je pars|départ|du départ)",
                "i['’ ]?m leaving", "i am leaving", "(?:run |start )?(?:the )?leaving routine",
            ),
        )

        /**
         * "Good night" alone opens the routine when it is the first thing said; later in a conversation it only
         * says goodbye.
         */
        private val NIGHT_ALONE = SpokenRequest.ending("bonne nuit", "good ?night")

        private val RECIPE = mapOf(
            RecipeMove.CLOSE to SpokenRequest.ending(
                "(?:ferme|termine|arrête|quitte) la recette", "recette terminée", "close the recipe",
            ),
            RecipeMove.NEXT to SpokenRequest.ending(
                "(?:passe(?:r)? à )?(?:l['’ ] ?)?(?:étape )?suivante?", "(?:passe(?:r)? à )?la suite",
                "(?:passe(?:r)? à )?la (?:prochaine étape|étape d['’ ] ?après)", "next(?: step)?",
            ),
            RecipeMove.PREVIOUS to SpokenRequest.ending(
                "(?:l['’ ] ?)?(?:étape )?(?:précédente?|d['’ ] ?avant)", "(?:reviens|retourne) en arrière",
                "previous(?: step)?", "go back",
            ),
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
            VolumeRequest.mentions(phrase) || LightRequest.mentions(phrase) ||
                MENTION.containsMatchIn(phrase.lowercase())

        /** [lights]: the names of the rooms and scenes the device can drive. */
        fun parse(phrase: String, museName: String? = null, lights: Surroundings = Surroundings()): LocalRequest? {
            VolumeRequest.parse(phrase, museName)?.let { return Volume(it) }
            val text = SpokenRequest.normalize(phrase, museName) ?: return null
            fun said(request: Regex) = SpokenRequest.find(text, request)
            if (lights.cooking) for ((move, form) in RECIPE) if (said(form) != null) return Cooking(move)
            for ((routine, form) in ROUTINES) if (said(form) != null) return RunRoutine(routine)
            if (lights.opening && said(NIGHT_ALONE) != null) return RunRoutine(Routine.NIGHT)
            // "Turn off night mode" and "arrête le mode nuit" before the forms that switch it on.
            if (said(NIGHT_OFF) != null) return Night(false)
            if (said(STOP_TIMER) != null) return StopTimer
            if (said(STOP_ALARM) != null) return StopAlarm
            if (said(STOP_RADIO) != null) return StopRadio
            TimeRequest.parse(text)?.let { return it }
            said(PLAY_RADIO)?.let { match ->
                val name = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                return PlayRadio(name?.let { heard -> Stations.ALL.first { Regex(it.spoken).matches(heard) } })
            }
            if (said(NIGHT_ON) != null) return Night(true)
            return LightRequest.parse(text, lights) ?: lights(text, lights.rooms)
        }
    }
}
