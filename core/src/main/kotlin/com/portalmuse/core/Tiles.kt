// Tiles: a few facts shown large beside Muse during a call, sent by the Muse with display.tiles.
package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONObject

private const val MAX_TILES = 6
private const val MAX_ROWS = 8
private const val MAX_POINTS = 30
private const val MAX_IMAGE_URL = 2_048
/** A shorter answer ("one moment", "yes") has nothing to show. */
private const val MIN_ANSWER_CHARS = 25
private const val MAX_QUESTION_CHARS = 300
private const val MAX_ANSWER_CHARS = 1_500

enum class TileColor(val id: String) { GREEN("green"), ORANGE("orange"), RED("red"), BLUE("blue") }

/**
 * [points]: a series drawn as a small curve. [progress]: 0 to 100, drawn as a bar. [image]: an https address of
 * a picture shown on the tile.
 */
data class Tile(
    val label: String, val value: String, val detail: String?, val icon: String?, val color: TileColor? = null,
    val points: List<Double> = emptyList(), val progress: Int? = null, val image: String? = null,
)

/** [asList]: one row per tile, for a schedule or the steps of a journey; otherwise a grid. */
data class TileSet(val title: String?, val tiles: List<Tile>, val asList: Boolean = false)

interface TileHost {
    /** False if the kiosk is not on screen. */
    fun showTiles(set: TileSet): Boolean
}

class TileCommands(private val host: TileHost) : CommandSet {
    override fun specs(): Map<String, JSONObject> = linkedMapOf(
        SHOW to Specs.of(
            "Show large tiles on the device's screen, beside you during a call, when what you say has facts worth " +
                "seeing. A new set replaces the previous one; it goes away by itself. By kind: weather by day or " +
                "hour in a grid; agenda, departures or a journey as a list (value = time or duration, label = event " +
                "or step); traffic and transport with a color; sport with the score as value; markets with points " +
                "and a green or red color; a delivery with progress; a place or a map with an image address.",
            JSONObject().put(
                "tiles",
                Specs.field(
                    "array",
                    "Up to $MAX_TILES in a grid, $MAX_ROWS in a list. Objects with label (up to 24 characters) and " +
                        "value (up to 14, shown large), and optionally detail (up to 40), icon (one emoji), color " +
                        "(green, orange, red or blue), points (2 to $MAX_POINTS numbers, oldest first), progress " +
                        "(0 to 100), image (https address of a picture; value may then be left out).",
                ),
            ),
            JSONObject()
                .put("title", Specs.field("string", "Short heading, in the person's language."))
                .put("layout", Specs.field("string", "\"grid\" (default) or \"list\".")),
        ),
    )

    override fun run(command: String, params: JSONObject): JSONObject? {
        if (command != SHOW) return null
        val list = params.opt("tiles") as? JSONArray ?: return Specs.error("tiles must be an array")
        val asList = when (params.opt("layout")) {
            null, "grid" -> false
            "list" -> true
            else -> return Specs.error("layout must be grid or list")
        }
        val most = if (asList) MAX_ROWS else MAX_TILES
        if (list.length() !in 1..most) return Specs.error("give 1 to $most tiles")
        val tiles = (0 until list.length()).map { index ->
            val item = list.optJSONObject(index) ?: return Specs.error("tile ${index + 1} must be an object")
            read(item) ?: return Specs.error("tile ${index + 1} needs a label and a value, with valid options")
        }
        return if (host.showTiles(TileSet(Specs.text(params, "title", 60), tiles, asList))) {
            Specs.ok(JSONObject().put("tiles", tiles.size))
        } else {
            Specs.unavailable()
        }
    }

    private fun read(item: JSONObject): Tile? {
        val label = Specs.text(item, "label", 24) ?: return null
        // A number is as good as a text for what is shown large.
        val value = Specs.text(item, "value", 14) ?: (item.opt("value") as? Number)?.toString()?.take(14)
        val color = item.opt("color")?.let { said -> TileColor.entries.firstOrNull { it.id == said } ?: return null }
        val points = when (val raw = item.opt("points")) {
            null -> emptyList()
            is JSONArray -> {
                if (raw.length() !in 2..MAX_POINTS) return null
                (0 until raw.length()).map { i ->
                    (raw.opt(i) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null
                }
            }
            else -> return null
        }
        val progress = item.opt("progress")?.let { (it as? Number)?.toInt()?.takeIf { p -> p in 0..100 } ?: return null }
        val image = item.opt("image")?.let {
            (it as? String)?.takeIf { url -> url.startsWith("https://") && url.length <= MAX_IMAGE_URL } ?: return null
        }
        if (value == null && image == null && progress == null) return null
        return Tile(
            label, value.orEmpty(), Specs.text(item, "detail", 40), Specs.text(item, "icon", 8), color, points,
            progress, image,
        )
    }

    private companion object {
        const val SHOW = "display.tiles"
    }
}

/**
 * Follows what is said in a call and, after each answer of the Muse, writes the message asking it to put that
 * answer on screen: during a call it does not reliably use the screen by itself.
 */
class TileExchange {
    private var item: String? = null
    private var question: String? = null

    /** The message to send, or `null` if this event calls for none. */
    fun accept(event: CallEvent): String? {
        when (event) {
            is CallEvent.Heard -> if (event.final) {
                item = event.item
                question = event.text.trim().takeIf { it.isNotEmpty() }
            }
            is CallEvent.Ignored -> if (event.item == item) question = null
            // The device does it itself and hangs up.
            is CallEvent.Local -> question = null
            is CallEvent.Words -> if (event.final) {
                val asked = question ?: return null
                val answer = event.text.trim()
                if (answer.length >= MIN_ANSWER_CHARS) return request(asked, answer)
            }
            else -> Unit
        }
        return null
    }

    private fun request(question: String, answer: String): String {
        val asked = quoted(question, MAX_QUESTION_CHARS)
        val said = quoted(answer, MAX_ANSWER_CHARS)
        return tr(
            "Tiles for my Portal screen. In a call I asked: “$asked” You answered aloud: “$said” If that answer " +
                "has facts worth seeing (weather, times, figures, a list), show them now with display.tiles: the " +
                "same facts, nothing added and no new search, in short tiles of the fitting kind (list layout, " +
                "color, points, progress, image). Otherwise show nothing. Answer just “done”.",
            "Tuiles pour l'écran de mon Portal. Pendant un appel, j'ai demandé : « $asked » Tu as répondu à voix " +
                "haute : « $said » Si cette réponse contient des informations utiles à voir (météo, horaires, " +
                "chiffres, liste), affiche-les maintenant avec display.tiles : les mêmes informations, sans rien " +
                "ajouter ni chercher à nouveau, en tuiles courtes de la bonne forme (liste, couleur, points, " +
                "progression, image). Sinon n'affiche rien. Réponds juste « fait ».",
        )
    }

    private fun quoted(text: String, max: Int) =
        text.replace(Regex("[«»“”\\s]+"), " ").trim().take(max)
}
