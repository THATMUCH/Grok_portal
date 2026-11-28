package com.portalmuse.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeTest {
    private val crepes = """{"title":"Crêpes","servings":"4","ingredients":["250 g de farine","4 oeufs"],
        "steps":["Mélanger.","Laisser reposer 30 min.","Cuire."]}"""

    @Test fun recipesAreReadAndKept() {
        val recipe = Recipe.read(JSONObject(crepes))!!
        assertEquals(3, recipe.steps.size)
        assertEquals(recipe, Recipe.fromJson(recipe.toJson()))
        assertNull(Recipe.fromJson("x"))
        for (bad in listOf("{}", """{"title":"a"}""", """{"title":"a","steps":[]}""", """{"title":"a","steps":[1]}""",
            """{"title":"a","steps":["b"],"ingredients":"c"}""", """{"steps":["b"]}""")) {
            assertNull(bad, Recipe.read(JSONObject(bad)))
        }
    }

    @Test fun cookingTimesAreFound() {
        assertEquals(30, Recipe.minutes("Laisser reposer 30 min au frais."))
        assertEquals(60, Recipe.minutes("Cuire 1 heure à 180 degrés."))
        assertEquals(5, Recipe.minutes("Cook for 5 minutes"))
        assertNull(Recipe.minutes("Ajouter 250 g de farine et 2 oeufs"))
        assertNull(Recipe.minutes("Préchauffer le four à 180"))
    }

    @Test fun museShowsThem() {
        var shown: Recipe? = null
        val commands = RecipeCommands(object : RecipeHost {
            override fun showRecipe(recipe: Recipe): Boolean {
                shown = recipe
                return true
            }
        })
        assertTrue(commands.run("display.recipe", JSONObject(crepes))!!.getBoolean("ok"))
        assertEquals("Crêpes", shown?.title)
        assertFalse(commands.run("display.recipe", JSONObject())!!.getBoolean("ok"))
        assertNull(commands.run("display.tiles", JSONObject()))
    }

    private val cooking = Surroundings(cooking = true)

    private fun asked(phrase: String) = (LocalRequest.parse(phrase, null, cooking) as? LocalRequest.Cooking)?.move

    @Test fun stepsAreAskedAloudOnlyWhileCooking() {
        for ((phrase, move) in listOf(
            "Étape suivante." to RecipeMove.NEXT, "suivant" to RecipeMove.NEXT, "passe à la suite" to RecipeMove.NEXT,
            "next step" to RecipeMove.NEXT, "étape précédente" to RecipeMove.PREVIOUS, "reviens en arrière" to RecipeMove.PREVIOUS,
            "ferme la recette" to RecipeMove.CLOSE,
        )) assertEquals(phrase, move, asked(phrase))
        assertNull(asked("quel est le train suivant pour Paris demain"))
        assertNull(LocalRequest.parse("étape suivante"))
    }
}
