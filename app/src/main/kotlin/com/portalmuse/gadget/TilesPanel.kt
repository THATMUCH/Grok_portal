package com.portalmuse.gadget

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.portalmuse.core.Tile
import com.portalmuse.core.TileSet
import com.portalmuse.core.tr

private const val TAG = "PortalMuse"
private const val SHOWN_MS = 90_000L
/** Outside a call they cover the home screen: not for long. */
private const val ALONE_MS = 20_000L
private const val COLUMNS = 3
private const val WIDTH_DP = 624
private const val TOP_DP = 128

/** The tiles Muse sends: on the left during a call, so that Muse stays visible; alone on the screen otherwise. */
class TilesPanel(private val activity: Activity, root: FrameLayout, private val onVisibility: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val expire = Runnable { close() }
    private val title = Ui.label(activity, 28f)
    private val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(
                    Ui.round(activity, R.drawable.ic_close, Ui.SURFACE, tr("Close", "Fermer"))
                        .apply { setOnClickListener { close() } },
                    LinearLayout.LayoutParams(dp(52), dp(52)),
                )
            },
        )
        addView(grid)
    }

    private val panel = FrameLayout(activity).apply {
        visibility = View.GONE
        addView(box, FrameLayout.LayoutParams(dp(WIDTH_DP), WRAP_CONTENT, Gravity.CENTER))
    }

    init {
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    val isOpen get() = panel.visibility == View.VISIBLE

    /** During a call the rest of the screen stays visible and touchable. */
    var overCall = false
        set(value) {
            field = value
            panel.setBackgroundColor(if (value) Color.TRANSPARENT else Ui.PANEL)
            // Alone on screen, a touch anywhere puts them away.
            panel.setOnClickListener(if (value) null else View.OnClickListener { close() })
            panel.isClickable = !value
            box.layoutParams = FrameLayout.LayoutParams(
                dp(WIDTH_DP), WRAP_CONTENT,
                if (value) Gravity.TOP or Gravity.START else Gravity.CENTER,
            ).apply { if (value) setMargins(dp(48), dp(TOP_DP), 0, 0) }
        }

    fun show(set: TileSet) {
        title.text = set.title.orEmpty()
        grid.removeAllViews()
        for (row in set.tiles.chunked(COLUMNS)) {
            val line = LinearLayout(activity)
            for (tile in row) {
                line.addView(
                    view(tile),
                    LinearLayout.LayoutParams(dp((WIDTH_DP - (COLUMNS - 1) * 12) / COLUMNS), dp(150))
                        .apply { marginEnd = dp(12) },
                )
            }
            grid.addView(line, Ui.spaced(activity, top = 12))
        }
        panel.visibility = View.VISIBLE
        // Where they ended up, to understand a report of tiles not seen. Never their content.
        panel.post {
            Log.i(TAG, "tiles on screen: ${panel.isShown}, over a call: $overCall, ${box.width}x${box.height} at ${box.left},${box.top}")
        }
        main.removeCallbacks(expire)
        main.postDelayed(expire, if (overCall) SHOWN_MS else ALONE_MS)
        onVisibility()
    }

    fun close() {
        if (!isOpen) return
        Log.i(TAG, "tiles closed")
        main.removeCallbacks(expire)
        panel.visibility = View.GONE
        onVisibility()
    }

    private fun view(tile: Tile) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Ui.SURFACE)
        }
        addView(line(listOfNotNull(tile.icon, tile.label).joinToString(" "), 19f, Ui.MUTED, 1))
        addView(line(tile.value, if (tile.value.length > 8) 28f else 42f, Color.WHITE, 1))
        tile.detail?.let { addView(line(it, 16f, Ui.MUTED, 2)) }
    }

    private fun line(text: String, size: Float, color: Int, lines: Int): TextView =
        Ui.label(activity, size, color).apply {
            this.text = text
            gravity = Gravity.CENTER
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun dp(value: Int) = Ui.dp(activity, value)
}
