package com.portalmuse.gadget

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.portalmuse.core.Tile
import com.portalmuse.core.TileColor
import com.portalmuse.core.TileSet
import com.portalmuse.core.tr

private const val TAG = "PortalMuse"
private const val SHOWN_MS = 90_000L
/** Outside a call they cover the home screen: not for long. */
private const val ALONE_MS = 20_000L
private const val COLUMNS = 3
private const val WIDTH_DP = 624
private const val TOP_DP = 128
private const val HEADER_DP = 52
private const val GAP_DP = 12
private const val TILE_DP = 150
private const val TALL_TILE_DP = 190
private const val ROW_DP = 64
private const val ROW_GAP_DP = 8

/** The tiles Muse sends: on the left during a call, so that Muse stays visible; alone on the screen otherwise. */
class TilesPanel(private val activity: Activity, root: FrameLayout, private val onVisibility: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val expire = Runnable { close() }
    private val title = Ui.label(activity, 28f)
    private val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    /** The width of the tiles: the screen's if it is narrower than usual. */
    private val widthDp
        get() = minOf(WIDTH_DP, activity.resources.configuration.screenWidthDp - 64)

    /** How far down they reach during a call, in dp. */
    var bottomDp = 0
        private set

    private val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(
                    Ui.round(activity, R.drawable.ic_close, Ui.SURFACE, tr("Close", "Fermer"))
                        .apply { setOnClickListener { close() } },
                    LinearLayout.LayoutParams(dp(HEADER_DP), dp(HEADER_DP)),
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
                dp(widthDp), WRAP_CONTENT,
                if (value) Gravity.TOP or Gravity.START else Gravity.CENTER,
            ).apply { if (value) setMargins(dp(48), dp(TOP_DP), 0, 0) }
        }

    fun show(set: TileSet, pictures: Map<Int, Bitmap> = emptyMap()) {
        title.text = set.title.orEmpty()
        grid.removeAllViews()
        if (set.asList) {
            set.tiles.forEachIndexed { index, tile ->
                grid.addView(
                    row(tile, pictures[index]),
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(ROW_DP)).apply { topMargin = dp(ROW_GAP_DP) },
                )
            }
            bottomDp = TOP_DP + HEADER_DP + set.tiles.size * (ROW_DP + ROW_GAP_DP)
        } else {
            val tall = pictures.isNotEmpty() || set.tiles.any { it.points.isNotEmpty() }
            val height = if (tall) TALL_TILE_DP else TILE_DP
            val rows = set.tiles.withIndex().chunked(COLUMNS)
            for (group in rows) {
                val line = LinearLayout(activity)
                for ((index, tile) in group) {
                    line.addView(
                        view(tile, pictures[index]),
                        LinearLayout.LayoutParams(dp((widthDp - (COLUMNS - 1) * GAP_DP) / COLUMNS), dp(height))
                            .apply { marginEnd = dp(GAP_DP) },
                    )
                }
                grid.addView(line, Ui.spaced(activity, top = GAP_DP))
            }
            bottomDp = TOP_DP + HEADER_DP + rows.size * (height + GAP_DP)
        }
        panel.visibility = View.VISIBLE
        // Where they ended up, to understand a report of tiles not seen. Never their content.
        panel.post {
            Log.i(TAG, "tiles on screen: ${panel.isShown}, over a call: $overCall, ${box.width}x${box.height}")
        }
        main.removeCallbacks(expire)
        main.postDelayed(expire, if (overCall || Routines.takesBrief()) SHOWN_MS else ALONE_MS)
        onVisibility()
    }

    fun close() {
        if (!isOpen) return
        Log.i(TAG, "tiles closed")
        main.removeCallbacks(expire)
        panel.visibility = View.GONE
        onVisibility()
    }

    private fun tint(color: TileColor?) = when (color) {
        TileColor.GREEN -> Color.rgb(52, 199, 89)
        TileColor.ORANGE -> Color.rgb(255, 159, 10)
        TileColor.RED -> Color.rgb(255, 69, 58)
        TileColor.BLUE -> Color.rgb(100, 160, 255)
        null -> Color.WHITE
    }

    private fun surface(tile: Tile, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(Ui.SURFACE)
        tile.color?.let { setStroke(dp(2), tint(it)) }
    }

    private fun view(tile: Tile, picture: Bitmap?) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = surface(tile, 24)
        picture?.let {
            addView(image(it, 16), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(4) })
        }
        addView(line(listOfNotNull(tile.icon, tile.label).joinToString(" "), 19f, Ui.MUTED, 1))
        if (tile.value.isNotEmpty()) {
            val size = if (tile.value.length > 8 || picture != null) 28f else 42f
            addView(line(tile.value, size, tint(tile.color), 1))
        }
        if (tile.points.isNotEmpty()) {
            addView(Curve(activity, tile.points, tint(tile.color)), LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))
        }
        tile.progress?.let { addView(bar(it, tint(tile.color)), barSize()) }
        tile.detail?.let { addView(line(it, 16f, Ui.MUTED, if (picture == null) 2 else 1)) }
    }

    /** One step of a list: the value (a time, a duration) on the left, what it is beside it. */
    private fun row(tile: Tile, picture: Bitmap?) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(4), dp(18), dp(4))
        background = surface(tile, 18)
        picture?.let { addView(image(it, 10), LinearLayout.LayoutParams(dp(56), dp(52)).apply { marginEnd = dp(12) }) }
        addView(line(tile.value, 24f, tint(tile.color), 1), LinearLayout.LayoutParams(dp(150), WRAP_CONTENT))
        addView(
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val head = listOfNotNull(tile.icon, tile.label).joinToString(" ")
                addView(line(head, 20f, Color.WHITE, 1).apply { gravity = Gravity.START })
                tile.detail?.let { addView(line(it, 15f, Ui.MUTED, 1).apply { gravity = Gravity.START }) }
                tile.progress?.let { addView(bar(it, tint(tile.color)), barSize()) }
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
    }

    private fun image(picture: Bitmap, radius: Int) = ImageView(activity).apply {
        setImageBitmap(picture)
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { cornerRadius = dp(radius).toFloat() }
        clipToOutline = true
    }

    private fun barSize() = LinearLayout.LayoutParams(MATCH_PARENT, dp(8)).apply { setMargins(0, dp(4), 0, dp(2)) }

    private fun bar(percent: Int, color: Int) = LinearLayout(activity).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(Color.rgb(58, 58, 60))
        }
        val done = View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(color)
            }
        }
        weightSum = 100f
        addView(done, LinearLayout.LayoutParams(0, MATCH_PARENT, percent.toFloat()))
    }

    /** A series, from its lowest to its highest value. */
    private class Curve(context: Context, private val points: List<Double>, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3 * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }

        override fun onDraw(canvas: Canvas) {
            val low = points.min()
            val spread = (points.max() - low).takeIf { it > 0 } ?: 1.0
            val edge = paint.strokeWidth
            val path = Path()
            points.forEachIndexed { index, point ->
                val x = edge + (width - 2 * edge) * index / (points.size - 1)
                val y = height - edge - ((height - 2 * edge) * ((point - low) / spread)).toFloat()
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
        }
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
