// What can be asked aloud about the lights, in French and English.
package com.portalmuse.core

/**
 * What the device can act on right now: the names the lights are known by, whether a recipe is on screen, and
 * whether this is the first thing said in the call.
 */
data class Surroundings(
    val rooms: List<String> = emptyList(), val scenes: List<String> = emptyList(), val cooking: Boolean = false,
    val opening: Boolean = false,
)

/** Brightness, colours and scenes; switching on and off is in [LocalRequest]. */
internal object LightRequest {
    private const val STEP = 25
    private const val OF = "(?:de la|de l['’ ]|dans la|dans l['’ ]|dans le|à la|à l['’ ]|du|des|de|au|dans|chez)"
    private const val NAME = "([\\p{L}\\p{N}'’ ]{2,30}?)"
    private const val LAMPS = "(?:(?:la |les |toutes les )?(?:lumières?|lampes?)|l['’ ] ?intensité)"
    private const val IN_ROOM = "(?: (?:partout|(?:de|dans) (?:toute )?la maison)| $OF ?$NAME)?"
    private const val PUT = "(?:mets|met|mettre|mettez|règle[rz]?|passe[rz]?)(?: moi)?"
    /** A room said by its name alone: only understood when it is one. */
    private const val BARE = "(?:le |la |les |l['’ ] ?)?$NAME"
    private val NUMBER = VolumeRequest.NUMBER

    private val COLORS = mapOf(
        "rouge" to LightColor.RED, "red" to LightColor.RED, "orange" to LightColor.ORANGE,
        "jaune" to LightColor.YELLOW, "yellow" to LightColor.YELLOW, "vert" to LightColor.GREEN,
        "verte" to LightColor.GREEN, "green" to LightColor.GREEN, "bleu" to LightColor.BLUE,
        "bleue" to LightColor.BLUE, "blue" to LightColor.BLUE, "violet" to LightColor.PURPLE,
        "violette" to LightColor.PURPLE, "mauve" to LightColor.PURPLE, "purple" to LightColor.PURPLE,
        "rose" to LightColor.PINK, "pink" to LightColor.PINK, "blanc chaud" to LightColor.WARM,
        "blanche chaude" to LightColor.WARM, "chaude" to LightColor.WARM, "warm white" to LightColor.WARM,
        "blanc froid" to LightColor.COOL, "blanche froide" to LightColor.COOL, "froide" to LightColor.COOL,
        "cool white" to LightColor.COOL, "blanc" to LightColor.WHITE, "blanche" to LightColor.WHITE,
        "white" to LightColor.WHITE,
    )
    private val COLOR = "(" + COLORS.keys.sortedByDescending { it.length }.joinToString("|") + ")"

    private val LEVEL = listOf(
        SpokenRequest.ending(
            "(?:$PUT|monte[rz]?|augmente[rz]?|baisse[rz]?|diminue[rz]?|tamise[rz]?) $LAMPS$IN_ROOM " +
                "(?:à|a|au|sur) $NUMBER(?: ?%| pour ?cents?)?",
        ) to false,
        SpokenRequest.ending(
            "(?:$PUT|monte[rz]?|augmente[rz]?|baisse[rz]?|diminue[rz]?|tamise[rz]?) $BARE " +
                "(?:à|a|au|sur) $NUMBER(?: ?%| pour ?cents?)?",
        ) to true,
        SpokenRequest.ending(
            "(?:set|dim|turn) (?:the )?$NAME (?:lights? )?to $NUMBER(?: ?%| percent)",
        ) to true,
    )
    private val UP = SpokenRequest.ending(
        "(?:monte[rz]?|augmente[rz]?) (?:un peu )?$LAMPS$IN_ROOM", "plus de lumière$IN_ROOM",
        "(?:turn up|brighten) (?:the )?(?:$NAME )?lights?",
    )
    private val DOWN = SpokenRequest.ending(
        "(?:baisse[rz]?|diminue[rz]?|tamise[rz]?) (?:un peu )?$LAMPS$IN_ROOM", "moins de lumière$IN_ROOM",
        "(?:turn down|dim) (?:the )?(?:$NAME )?lights?",
    )
    private val COLOR_OF = listOf(
        SpokenRequest.ending("(?:$PUT )?(?:$LAMPS|une lumière)$IN_ROOM (?:en )?$COLOR") to false,
        SpokenRequest.ending("(?:$PUT )?$BARE en $COLOR") to true,
        SpokenRequest.ending("(?:turn|make|set) (?:the )?(?:$NAME )?lights? (?:to )?$COLOR") to false,
    )
    private val COLOR_FIRST = SpokenRequest.ending("(?:$PUT )?(?:une |la )?lumière $COLOR$IN_ROOM")
    /** A scene whose name holds "de", such as "coucher de soleil", is tried whole first. */
    private val WHOLE_SCENE = SpokenRequest.ending(
        "(?:(?:$PUT|active[rz]?|lance[rz]?) )?(?:l['’ ] ?|la |une )?(?:ambiance|scène) $NAME",
    )
    private val SCENE = SpokenRequest.ending(
        "(?:(?:$PUT|active[rz]?|lance[rz]?) )?(?:l['’ ] ?|la |une )?(?:ambiance|scène) $NAME(?: $OF ?$NAME)?",
        "(?:activate|set) (?:the )?$NAME scene(?: in (?:the )?$NAME)?",
        "(?:activate|set) (?:the )?scene $NAME(?: in (?:the )?$NAME)?",
    )

    fun mentions(phrase: String) = Regex("(?<![\\p{L}])(ambiance|scène|scene|intensité)(?![\\p{L}])")
        .containsMatchIn(phrase.lowercase())

    fun parse(text: String, names: Surroundings): LocalRequest? {
        // Without a bridge, the Muse is left to answer.
        if (names.rooms.isEmpty()) return null
        scene(text, names)?.let { return it }
        for ((form, bare) in COLOR_OF) {
            val match = SpokenRequest.find(text, form) ?: continue
            val (room, color) = match.groupValues[1] to match.groupValues[2]
            return LocalRequest.LightColored(roomOf(room, names, bare) ?: continue, COLORS.getValue(color))
        }
        SpokenRequest.find(text, COLOR_FIRST)?.let { match ->
            val room = roomOf(match.groupValues[2], names, false) ?: return null
            return LocalRequest.LightColored(room, COLORS.getValue(match.groupValues[1]))
        }
        for ((form, bare) in LEVEL) {
            val match = SpokenRequest.find(text, form) ?: continue
            val percent = VolumeRequest.number(match.groupValues[2])?.takeIf { it in 0..100 } ?: continue
            val room = roomOf(match.groupValues[1], names, bare) ?: continue
            return LocalRequest.LightLevel(room, percent, null)
        }
        for ((form, step) in listOf(UP to STEP, DOWN to -STEP)) {
            val match = SpokenRequest.find(text, form) ?: continue
            val room = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
            return LocalRequest.LightLevel(roomOf(room, names, false) ?: return null, null, step)
        }
        return null
    }

    private fun scene(text: String, names: Surroundings): LocalRequest? {
        SpokenRequest.find(text, WHOLE_SCENE)?.let { match ->
            Rooms.match(names.scenes, match.groupValues[1])?.let { return LocalRequest.LightScene(it, null) }
        }
        val match = SpokenRequest.find(text, SCENE) ?: return null
        val groups = match.groupValues.drop(1)
        // Each of the three forms has its own pair of groups.
        val (said, where) = groups.chunked(2).firstOrNull { it[0].isNotEmpty() }?.let { it[0] to it[1] } ?: return null
        val scene = Rooms.match(names.scenes, said) ?: return null
        val room = roomOf(where, names, false) ?: return null
        return LocalRequest.LightScene(scene, room.name)
    }

    /** `null`: [said] is not a room, nor the whole home. */
    private fun roomOf(said: String, names: Surroundings, mustBeNamed: Boolean): RoomChoice? {
        if (said.isEmpty() || said == "all" || said == "the") return RoomChoice(null).takeUnless { mustBeNamed }
        return Rooms.match(names.rooms, said)?.let(::RoomChoice)
    }
}

/** A room, or every light when [name] is `null`. */
data class RoomChoice(val name: String?)
