package com.portalmuse.gadget

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.portalmuse.core.Recipe
import com.portalmuse.core.RecipeMove
import com.portalmuse.core.tr

private const val CLOSE_AFTER_MS = 2 * 60 * 60_000L

/** A recipe, one step at a time in large type, with the ingredients beside it. */
class RecipePanel(private val activity: Activity, root: FrameLayout, private val onVisibility: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val idle = Runnable { close() }
    private var recipe: Recipe? = null

    private val title = Ui.label(activity, 30f)
    private val ingredients = Ui.label(activity, 20f, Ui.MUTED).apply { setLineSpacing(0f, 1.4f) }
    private val count = Ui.label(activity, 22f, Ui.MUTED)
    private val step = Ui.label(activity, 36f).apply { setLineSpacing(0f, 1.25f) }
    private val timer = button("", Ui.ACCENT) { startTimer() }
    private val previous = button(tr("Previous", "Précédent"), Ui.SURFACE) { move(RecipeMove.PREVIOUS) }
    private val next = button(tr("Next", "Suivant"), Ui.CALL) { move(RecipeMove.NEXT) }
    private val side = ScrollView(activity).apply { addView(ingredients) }

    private val panel = object : FrameLayout(activity) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            closeLater()
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        setBackgroundColor(Ui.PANEL)
        isClickable = true
        visibility = View.GONE
        // Side by side on a wide screen, one above the other on a tall one.
        val wide = resources.configuration.screenWidthDp >= resources.configuration.screenHeightDp
        val body = LinearLayout(activity).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val main = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(count)
            addView(ScrollView(activity).apply { addView(step) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
                .apply { topMargin = dp(12) })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(previous, LinearLayout.LayoutParams(dp(220), dp(88)))
                addView(next, LinearLayout.LayoutParams(dp(220), dp(88)).apply { marginStart = dp(16) })
                addView(timer, LinearLayout.LayoutParams(dp(260), dp(88)).apply { marginStart = dp(16) })
            }, Ui.spaced(activity, top = 16))
        }
        if (wide) {
            body.addView(side, LinearLayout.LayoutParams(dp(340), MATCH_PARENT).apply { marginEnd = dp(40) })
            body.addView(main, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        } else {
            body.addView(side, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(24) })
            body.addView(main, LinearLayout.LayoutParams(MATCH_PARENT, 0, 2f))
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(56), dp(40), dp(56), dp(40))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(
                    Ui.round(activity, R.drawable.ic_close, Ui.SURFACE, tr("Close", "Fermer"))
                        .apply { setOnClickListener { close() } },
                    LinearLayout.LayoutParams(dp(64), dp(64)),
                )
            })
            addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(24) })
        }
        addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    init {
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    val isOpen get() = panel.visibility == View.VISIBLE

    /** The last recipe, at the step reached; false if there is none. */
    fun open(): Boolean {
        val saved = Recipes.load(activity) ?: return false
        recipe = saved
        title.text = listOfNotNull(saved.title, saved.servings).joinToString("  ·  ")
        ingredients.text = saved.ingredients.joinToString("\n") { "•  $it" }
        side.visibility = if (saved.ingredients.isEmpty()) View.GONE else View.VISIBLE
        panel.visibility = View.VISIBLE
        Recipes.open = true
        draw(Recipes.step(activity))
        closeLater()
        onVisibility()
        return true
    }

    fun move(move: RecipeMove) {
        if (move == RecipeMove.CLOSE) return close()
        val last = (recipe?.steps?.size ?: return) - 1
        val wanted = Recipes.step(activity) + if (move == RecipeMove.NEXT) 1 else -1
        // After the last step, "next" ends the recipe.
        if (wanted > last) {
            Recipes.reached(activity, 0)
            return close()
        }
        draw(maxOf(0, wanted))
    }

    private fun draw(index: Int) {
        val shown = recipe ?: return
        val at = index.coerceIn(0, shown.steps.size - 1)
        Recipes.reached(activity, at)
        count.text = tr("Step ${at + 1} of ${shown.steps.size}", "Étape ${at + 1} sur ${shown.steps.size}")
        step.text = shown.steps[at]
        previous.alpha = if (at == 0) 0.35f else 1f
        next.text = if (at == shown.steps.size - 1) tr("Done", "Terminé") else tr("Next", "Suivant")
        val minutes = Recipe.minutes(shown.steps[at])
        timer.visibility = if (minutes == null) View.GONE else View.VISIBLE
        timer.tag = minutes
        timer.text = tr("Timer $minutes min", "Minuteur $minutes min")
    }

    private fun startTimer() {
        val minutes = timer.tag as? Int ?: return
        val started = TimerCenter.start(minutes * 60_000L, recipe?.title)
        val message = if (started == null) tr("Too many timers already.", "Il y a déjà trop de minuteurs.")
        else tr("Timer started.", "Minuteur lancé.")
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    fun close() {
        if (!isOpen) return
        main.removeCallbacks(idle)
        panel.visibility = View.GONE
        Recipes.open = false
        onVisibility()
    }

    private fun closeLater() {
        main.removeCallbacks(idle)
        main.postDelayed(idle, CLOSE_AFTER_MS)
    }

    private fun button(text: String, fill: Int, run: () -> Unit) =
        Ui.pill(activity, text, fill).apply { setOnClickListener { run() } }

    private fun dp(value: Int) = Ui.dp(activity, value)
}
