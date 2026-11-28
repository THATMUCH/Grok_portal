// Tiles: a few facts shown large beside Muse during a call, sent by the Muse with display.tiles.
package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONObject

private const val MAX_TILES = 6
/** A shorter answer ("one moment", "yes") has nothing to show. */
private const val MIN_ANSWER_CHARS = 25
private const val MAX_QUESTION_CHARS = 300
private const val MAX_ANSWER_CHARS = 1_500

data class Tile(val label: String, val value: String, val detail: String?, val icon: String?)

data class TileSet(val title: String?, val tiles: List<Tile>)

interface TileHost {
    /** False if the kiosk is not on screen. */
    fun showTiles(set: TileSet): Boolean
}

class TileCommands(private val host: TileHost) : CommandSet {
    override fun specs(): Map<String, JSONObject> = linkedMapOf(
        SHOW to Specs.of(
            "Show up to $MAX_TILES large tiles on the device's screen, beside you during a call: a forecast by " +
                "day, departure times, prices, scores, the steps of a short list. Send them when what you say has " +
                "facts worth seeing. A new set replaces the previous one; it goes away by itself.",
            JSONObject().put(
                "tiles",
                Specs.field(
                    "array",
                    "Objects with label (up to 24 characters, e.g. a day), value (up to 14, shown large, e.g. " +
                        "\"8°\" or \"14:05\"), detail (up to 40) and icon (one emoji).",
                ),
            ),
            JSONObject().put("title", Specs.field("string", "Short heading, in the person's language.")),
        ),
    )

    override fun run(command: String, params: JSONObject): JSONObject? {
        if (command != SHOW) return null
        val list = params.opt("tiles") as? JSONArray ?: return Specs.error("tiles must be an array")
        if (list.length() !in 1..MAX_TILES) return Specs.error("give 1 to $MAX_TILES tiles")
        val tiles = (0 until list.length()).map { index ->
            val item = list.optJSONObject(index) ?: return Specs.error("tile ${index + 1} must be an object")
            // A number is as good as a text for what is shown large.
            val value = Specs.text(item, "value", 14) ?: (item.opt("value") as? Number)?.toString()?.take(14)
            val label = Specs.text(item, "label", 24)
            if (label == null || value == null) return Specs.error("tile ${index + 1} needs a label and a value")
            Tile(label, value, Specs.text(item, "detail", 40), Specs.text(item, "icon", 8))
        }
        return if (host.showTiles(TileSet(Specs.text(params, "title", 60), tiles))) {
            Specs.ok(JSONObject().put("tiles", tiles.size))
        } else {
            Specs.unavailable()
        }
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
                "same facts, nothing added and no new search, 2 to 6 short tiles. Otherwise show nothing. Answer " +
                "just “done”.",
            "Tuiles pour l'écran de mon Portal. Pendant un appel, j'ai demandé : « $asked » Tu as répondu à voix " +
                "haute : « $said » Si cette réponse contient des informations utiles à voir (météo, horaires, " +
                "chiffres, liste), affiche-les maintenant avec display.tiles : les mêmes informations, sans rien " +
                "ajouter ni chercher à nouveau, 2 à 6 tuiles courtes. Sinon n'affiche rien. Réponds juste « fait ».",
        )
    }

    private fun quoted(text: String, max: Int) =
        text.replace(Regex("[«»“”\\s]+"), " ").trim().take(max)
}
