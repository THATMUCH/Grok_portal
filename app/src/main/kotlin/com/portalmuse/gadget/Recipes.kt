package com.portalmuse.gadget

import android.content.Context
import com.portalmuse.core.Recipe

/** The last recipe and the step reached, kept so that it can be taken up again. */
object Recipes {
    /** True while the recipe is on screen: "next step" then means this one. */
    @Volatile var open = false

    private fun preferences(context: Context) = context.getSharedPreferences("recipe", Context.MODE_PRIVATE)

    fun save(context: Context, recipe: Recipe) =
        preferences(context).edit().putString("recipe", recipe.toJson()).putInt("step", 0).apply()

    fun load(context: Context): Recipe? = preferences(context).getString("recipe", null)?.let(Recipe::fromJson)

    fun step(context: Context) = preferences(context).getInt("step", 0)

    fun reached(context: Context, step: Int) = preferences(context).edit().putInt("step", step).apply()

    fun clear(context: Context) = preferences(context).edit().clear().apply()
}
