// A recipe followed step by step on the screen, sent by the Muse with display.recipe.
package com.portalmuse.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val MAX_STEPS = 30
private const val MAX_INGREDIENTS = 40
private const val MAX_STEP_CHARS = 400

data class Recipe(val title: String, val servings: String?, val ingredients: List<String>, val steps: List<String>) {
    fun toJson(): String = JSONObject().put("title", title).putOpt("servings", servings)
        .put("ingredients", JSONArray(ingredients)).put("steps", JSONArray(steps)).toString()

    companion object {
        private val LENGTH = Regex("(?<![\\p{L}\\p{N}])(\\d{1,3}) ?(heures?|hours?|h|minutes?|min|mn)(?![\\p{L}])")

        /** The first cooking time written in a step, in minutes, for a timer button. */
        fun minutes(step: String): Int? {
            val match = LENGTH.find(step.lowercase()) ?: return null
            val value = match.groupValues[1].toInt()
            return (if (match.groupValues[2].startsWith("h")) value * 60 else value).takeIf { it in 1..1_440 }
        }

        /** `null` if [json] is not a recipe with a title and at least one step. */
        fun read(json: JSONObject): Recipe? {
            fun texts(name: String, most: Int, length: Int): List<String>? {
                val list = json.opt(name) as? JSONArray ?: return if (json.has(name)) null else emptyList()
                if (list.length() > most) return null
                return (0 until list.length()).map { i ->
                    (list.opt(i) as? String)?.trim()?.takeIf { it.isNotEmpty() }?.take(length) ?: return null
                }
            }
            val title = Specs.text(json, "title", 80) ?: return null
            val ingredients = texts("ingredients", MAX_INGREDIENTS, 100) ?: return null
            val steps = texts("steps", MAX_STEPS, MAX_STEP_CHARS)?.takeIf { it.isNotEmpty() } ?: return null
            return Recipe(title, Specs.text(json, "servings", 40), ingredients, steps)
        }

        fun fromJson(text: String): Recipe? = try {
            read(JSONObject(text))
        } catch (e: JSONException) {
            null
        }
    }
}

enum class RecipeMove { NEXT, PREVIOUS, CLOSE }

interface RecipeHost {
    /** False if the kiosk is not on screen. */
    fun showRecipe(recipe: Recipe): Boolean
}

class RecipeCommands(private val host: RecipeHost) : CommandSet {
    override fun specs(): Map<String, JSONObject> = linkedMapOf(
        SHOW to Specs.of(
            "Show a recipe, or any task done step by step, on the device's screen: one step at a time in large " +
                "type, with the ingredients beside it. The person moves with buttons or by voice (\"next step\"). " +
                "Use it when they want to cook or follow instructions here.",
            JSONObject()
                .put("title", Specs.field("string", "Name of the dish or task."))
                .put("steps", Specs.field("array", "1 to $MAX_STEPS short sentences, in order; write cooking times in minutes.")),
            JSONObject()
                .put("ingredients", Specs.field("array", "Up to $MAX_INGREDIENTS lines with their quantities."))
                .put("servings", Specs.field("string", "For how many.")),
        ),
    )

    override fun run(command: String, params: JSONObject): JSONObject? {
        if (command != SHOW) return null
        val recipe = Recipe.read(params) ?: return Specs.error("give a title and 1 to $MAX_STEPS steps, all texts")
        return if (host.showRecipe(recipe)) {
            Specs.ok(JSONObject().put("steps", recipe.steps.size))
        } else {
            Specs.unavailable()
        }
    }

    private companion object {
        const val SHOW = "display.recipe"
    }
}
